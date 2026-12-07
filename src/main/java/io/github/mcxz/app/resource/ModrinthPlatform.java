package io.github.mcxz.app.resource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.download.HttpClients;
import io.github.mcxz.app.download.HttpFetcher;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Modrinth REST API v2 client ({@code https://api.modrinth.com/v2/}).
 *
 * <p>Modrinth requires no API key for public search, project, and version reads.
 * Results are cached briefly in memory per session (bounded LRU) so paging and
 * switching tabs do not hammer the API.
 */
public final class ModrinthPlatform implements ResourcePlatform {

    public static final String DEFAULT_API_BASE = "https://api.modrinth.com/v2";
    private static final String WEB_BASE = "https://modrinth.com/";
    private static final int MAX_CACHE_ENTRIES = 64;
    private static final long SEARCH_CACHE_TTL_NANOS = 120_000_000_000L; // 2 minutes

    /** Minimal text-fetch seam so tests can inject canned responses without sockets. */
    @FunctionalInterface
    public interface TextEndpoint {
        HttpFetcher.FetchResult fetch(URI uri);
    }

    private record CacheEntry<T>(T value, long storedAtNanos) {
        boolean fresh(long ttlNanos) {
            return System.nanoTime() - storedAtNanos <= ttlNanos;
        }
    }

    private final TextEndpoint endpoint;
    private final String apiBase;
    private final AppLogger logger;
    private final ObjectMapper mapper = MetadataMapper.mapper();
    private final Map<String, CacheEntry<SearchResult>> searchCache =
            Collections.synchronizedMap(lruMap(MAX_CACHE_ENTRIES));
    private final Map<String, ResourceProject> projectCache =
            Collections.synchronizedMap(lruMap(MAX_CACHE_ENTRIES * 2));

    public ModrinthPlatform(HttpFetcher fetcher, AppLogger logger) {
        this(Objects.requireNonNull(fetcher, "fetcher")::fetchText, DEFAULT_API_BASE, logger);
    }

    public ModrinthPlatform(TextEndpoint endpoint, String apiBase, AppLogger logger) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.apiBase = stripTrailingSlash(Objects.requireNonNull(apiBase, "apiBase"));
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    @Override
    public PlatformId id() {
        return PlatformId.MODRINTH;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String unavailableReasonKey() {
        return "";
    }

    @Override
    public SearchResult search(SearchQuery query) throws PlatformException {
        Objects.requireNonNull(query, "query");
        URI uri = buildSearchUri(query);
        String key = uri.toString();
        CacheEntry<SearchResult> cached = searchCache.get(key);
        if (cached != null && cached.fresh(SEARCH_CACHE_TTL_NANOS)) {
            return cached.value();
        }

        JsonNode root = fetchJson(uri, "search");
        int offset = root.path("offset").asInt(query.offset());
        int limit = root.path("limit").asInt(query.limit());
        int total = root.path("total_hits").asInt(0);
        List<ResourceProject> hits = new ArrayList<>();
        JsonNode hitsNode = root.path("hits");
        if (hitsNode.isArray()) {
            for (JsonNode hit : hitsNode) {
                ResourceProject project = parseSearchHit(hit, query.resourceType());
                if (project != null) {
                    hits.add(project);
                    projectCache.put(project.id(), project);
                }
            }
        }
        SearchResult result = new SearchResult(hits, offset, limit, total);
        searchCache.put(key, new CacheEntry<>(result, System.nanoTime()));
        return result;
    }

    @Override
    public ResourceProject getProject(String projectId) throws PlatformException {
        Objects.requireNonNull(projectId, "projectId");
        ResourceProject cached = projectCache.get(projectId);
        if (cached != null) {
            return cached;
        }
        URI uri = URI.create(apiBase + "/project/" + encodeSegment(projectId));
        JsonNode root = fetchJson(uri, "project " + projectId);
        ResourceProject project = parseProjectObject(root);
        if (project == null) {
            throw new PlatformException(new AppError(
                    ErrorType.METADATA_INVALID,
                    "err.resource.invalidResponse",
                    List.of(id().englishName()),
                    "Modrinth project response missing id for " + projectId));
        }
        projectCache.put(project.id(), project);
        return project;
    }

    @Override
    public Map<String, ResourceProject> getProjects(List<String> projectIds) throws PlatformException {
        if (projectIds == null || projectIds.isEmpty()) {
            return Map.of();
        }
        Map<String, ResourceProject> result = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String pid : projectIds) {
            if (pid == null || pid.isBlank()) {
                continue;
            }
            ResourceProject cached = projectCache.get(pid);
            if (cached != null) {
                result.put(pid, cached);
            } else if (!missing.contains(pid)) {
                missing.add(pid);
            }
        }
        if (!missing.isEmpty()) {
            try {
                String idsJson = mapper.writeValueAsString(missing);
                URI uri = URI.create(apiBase + "/projects?ids=" + encodeParam(idsJson));
                JsonNode root = fetchJson(uri, "projects batch");
                if (root.isArray()) {
                    for (JsonNode node : root) {
                        ResourceProject project = parseProjectObject(node);
                        if (project != null) {
                            projectCache.put(project.id(), project);
                            result.put(project.id(), project);
                        }
                    }
                }
            } catch (IOException e) {
                throw new PlatformException(new AppError(
                        ErrorType.INTERNAL_ERROR,
                        "err.resource.invalidResponse",
                        List.of(id().englishName()),
                        e.getMessage(), e));
            }
        }
        return Map.copyOf(result);
    }

    @Override
    public List<ResourceVersion> listVersions(
            String projectId, String minecraftVersion, LoaderId loader) throws PlatformException {
        Objects.requireNonNull(projectId, "projectId");
        StringBuilder url = new StringBuilder(apiBase)
                .append("/project/")
                .append(encodeSegment(projectId))
                .append("/version");
        List<String> params = new ArrayList<>();
        if (minecraftVersion != null && !minecraftVersion.isBlank()) {
            params.add("game_versions=" + encodeParam("[\"" + escapeJson(minecraftVersion.trim()) + "\"]"));
        }
        if (loader != null && loader.isModLoader()) {
            params.add("loaders=" + encodeParam("[\"" + loader.id() + "\"]"));
        }
        if (!params.isEmpty()) {
            url.append('?').append(String.join("&", params));
        }

        JsonNode root = fetchJson(URI.create(url.toString()), "versions for " + projectId);
        if (!root.isArray()) {
            throw new PlatformException(new AppError(
                    ErrorType.METADATA_INVALID,
                    "err.resource.invalidResponse",
                    List.of(id().englishName()),
                    "Modrinth versions response is not an array"));
        }
        List<ResourceVersion> versions = new ArrayList<>();
        for (JsonNode node : root) {
            ResourceVersion version = parseVersion(node);
            if (version != null) {
                versions.add(version);
            }
        }
        return List.copyOf(versions);
    }

    @Override
    public ResourceVersion getVersion(String versionId) throws PlatformException {
        Objects.requireNonNull(versionId, "versionId");
        URI uri = URI.create(apiBase + "/version/" + encodeSegment(versionId));
        JsonNode root = fetchJson(uri, "version " + versionId);
        ResourceVersion version = parseVersion(root);
        if (version == null) {
            throw new PlatformException(new AppError(
                    ErrorType.METADATA_INVALID,
                    "err.resource.invalidResponse",
                    List.of(id().englishName()),
                    "Modrinth version response missing id for " + versionId));
        }
        return version;
    }

    @Override
    public void invalidateCache() {
        searchCache.clear();
        projectCache.clear();
    }

    URI buildSearchUri(SearchQuery query) {
        List<String> facets = new ArrayList<>();
        facets.add("[\"project_type:" + query.resourceType().modrinthType() + "\"]");
        if (!query.minecraftVersion().isEmpty()) {
            facets.add("[\"versions:" + escapeJson(query.minecraftVersion()) + "\"]");
        }
        if (query.resourceType().usesLoaderFilter()
                && query.loader() != null
                && query.loader().isModLoader()) {
            facets.add("[\"categories:" + query.loader().id() + "\"]");
        }
        String facetsJson = "[" + String.join(",", facets) + "]";

        StringBuilder url = new StringBuilder(apiBase).append("/search?");
        if (!query.query().isEmpty()) {
            url.append("query=").append(encodeParam(query.query())).append('&');
        }
        url.append("facets=").append(encodeParam(facetsJson))
                .append("&index=").append(encodeParam(query.sort().modrinthIndex()))
                .append("&offset=").append(query.offset())
                .append("&limit=").append(query.limit());
        return URI.create(url.toString());
    }

    private JsonNode fetchJson(URI uri, String label) throws PlatformException {
        logger.debug("Modrinth API GET " + label + ": " + uri.getPath());
        HttpFetcher.FetchResult response = endpoint.fetch(uri);
        if (!response.ok()) {
            throw new PlatformException(response.error());
        }
        try {
            return mapper.readTree(response.text());
        } catch (IOException e) {
            throw new PlatformException(new AppError(
                    ErrorType.METADATA_INVALID,
                    "err.resource.invalidResponse",
                    List.of(id().englishName()),
                    "invalid JSON for " + label + ": " + e.getMessage(), e));
        }
    }

    private ResourceProject parseSearchHit(JsonNode hit, ResourceType fallbackType) {
        String projectId = text(hit, "project_id");
        if (projectId.isEmpty()) {
            return null;
        }
        String slug = text(hit, "slug");
        ResourceType type = hit.hasNonNull("project_type")
                ? ResourceType.fromModrinthType(text(hit, "project_type"))
                : fallbackType;
        String webUrl = WEB_BASE + type.modrinthType() + "/" + (slug.isEmpty() ? projectId : slug);
        return new ResourceProject(
                PlatformId.MODRINTH,
                projectId,
                slug.isEmpty() ? projectId : slug,
                text(hit, "title"),
                text(hit, "description"),
                text(hit, "author"),
                safeHttpsUrl(text(hit, "icon_url")),
                hit.path("downloads").asLong(0L),
                type,
                stringList(hit.path("categories")),
                stringList(hit.path("versions")),
                webUrl);
    }

    private ResourceProject parseProjectObject(JsonNode obj) {
        String projectId = text(obj, "id");
        if (projectId.isEmpty()) {
            return null;
        }
        String slug = text(obj, "slug");
        ResourceType type = ResourceType.fromModrinthType(text(obj, "project_type"));
        String webUrl = WEB_BASE + type.modrinthType() + "/" + (slug.isEmpty() ? projectId : slug);
        return new ResourceProject(
                PlatformId.MODRINTH,
                projectId,
                slug.isEmpty() ? projectId : slug,
                text(obj, "title"),
                text(obj, "description"),
                "",
                safeHttpsUrl(text(obj, "icon_url")),
                obj.path("downloads").asLong(0L),
                type,
                stringList(obj.path("categories")),
                stringList(obj.path("game_versions")),
                webUrl);
    }

    private ResourceVersion parseVersion(JsonNode node) {
        String versionId = text(node, "id");
        String projectId = text(node, "project_id");
        if (versionId.isEmpty() || projectId.isEmpty()) {
            return null;
        }
        List<ResourceVersion.FileEntry> files = new ArrayList<>();
        JsonNode filesNode = node.path("files");
        if (filesNode.isArray()) {
            for (JsonNode f : filesNode) {
                String filename = text(f, "filename");
                String rawUrl = text(f, "url");
                if (filename.isEmpty()) {
                    continue;
                }
                URI uri = parseSecureUri(rawUrl);
                long size = f.path("size").asLong(-1L);
                JsonNode hashes = f.path("hashes");
                String sha1 = text(hashes, "sha1");
                String sha512 = text(hashes, "sha512");
                FileIntegrity integrity = buildIntegrity(size, sha1, sha512);
                boolean primary = f.path("primary").asBoolean(false);
                String fallbackUrl = WEB_BASE + "project/" + projectId + "/version/" + versionId;
                files.add(new ResourceVersion.FileEntry(filename, uri, integrity, primary, fallbackUrl));
            }
        }

        List<ResourceVersion.Dependency> deps = new ArrayList<>();
        JsonNode depsNode = node.path("dependencies");
        if (depsNode.isArray()) {
            for (JsonNode d : depsNode) {
                String depProject = text(d, "project_id");
                String depVersion = text(d, "version_id");
                if (depProject.isEmpty() && depVersion.isEmpty()) {
                    continue;
                }
                ResourceVersion.DependencyKind kind = parseDependencyKind(text(d, "dependency_type"));
                deps.add(new ResourceVersion.Dependency(depProject, depVersion, kind));
            }
        }

        Instant published = null;
        String dateRaw = text(node, "date_published");
        if (!dateRaw.isEmpty()) {
            try {
                published = Instant.parse(dateRaw);
            } catch (DateTimeParseException ignored) {
                published = null;
            }
        }

        return new ResourceVersion(
                PlatformId.MODRINTH,
                projectId,
                versionId,
                text(node, "name"),
                text(node, "version_number"),
                text(node, "version_type"),
                stringList(node.path("game_versions")),
                stringList(node.path("loaders")),
                files,
                deps,
                published);
    }

    private static FileIntegrity buildIntegrity(long size, String sha1, String sha512) {
        String validSha1 = sha1 != null && sha1.trim().matches("(?i)[0-9a-f]{40}") ? sha1.trim() : "";
        String validSha512 = sha512 != null && sha512.trim().matches("(?i)[0-9a-f]{128}") ? sha512.trim() : "";
        long normalizedSize = size >= 0 ? size : -1L;
        if (normalizedSize < 0 && validSha1.isEmpty() && validSha512.isEmpty()) {
            return FileIntegrity.UNKNOWN;
        }
        return FileIntegrity.ofSha1AndSha512(normalizedSize, validSha1, validSha512);
    }

    private static ResourceVersion.DependencyKind parseDependencyKind(String raw) {
        return switch (raw == null ? "" : raw.toLowerCase(Locale.ROOT)) {
            case "required" -> ResourceVersion.DependencyKind.REQUIRED;
            case "incompatible" -> ResourceVersion.DependencyKind.INCOMPATIBLE;
            case "embedded" -> ResourceVersion.DependencyKind.EMBEDDED;
            default -> ResourceVersion.DependencyKind.OPTIONAL;
        };
    }

    private static URI parseSecureUri(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(raw.trim());
            return HttpClients.isSecure(uri) ? uri : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String safeHttpsUrl(String raw) {
        URI uri = parseSecureUri(raw);
        return uri == null ? "" : uri.toString();
    }

    private static List<String> stringList(JsonNode arrayNode) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (JsonNode n : arrayNode) {
            if (n.isTextual() && !n.asText().isBlank()) {
                items.add(n.asText());
            }
        }
        return List.copyOf(items);
    }

    private static String text(JsonNode obj, String field) {
        if (obj == null) {
            return "";
        }
        JsonNode node = obj.get(field);
        return node != null && node.isTextual() ? node.asText().trim() : "";
    }

    private static String encodeParam(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String encodeSegment(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String escapeJson(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static <K, V> Map<K, V> lruMap(int maxEntries) {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > maxEntries;
            }
        };
    }
}
