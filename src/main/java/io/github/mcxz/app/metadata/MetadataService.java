package io.github.mcxz.app.metadata;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.ResourceKind;
import io.github.mcxz.app.download.HttpFetcher;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.source.SourceResolver;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Fetches and parses the JSON documents that describe a Minecraft version.
 *
 * <p>This class exists so that the rest of the application never deals with
 * "which URL serves the manifest today". It tries the resolver's sources in
 * order and returns the first document that parses <em>and</em> survives basic
 * sanity checks; a mirror that returns HTML or an error page is rejected rather
 * than propagated.
 *
 * <p>Documents are cached per instance. A single install session looks up the
 * manifest, the version JSON and the asset index once each; without a cache a
 * retry would refetch them, and the manifests are large.
 */
public final class MetadataService {

    private final SourceResolver resolver;
    private final HttpFetcher fetcher;
    private final AppLogger logger;
    private final java.util.Map<String, Object> cache = new java.util.concurrent.ConcurrentHashMap<>();

    public MetadataService(SourceResolver resolver, HttpFetcher fetcher, AppLogger logger) {
        this.resolver = java.util.Objects.requireNonNull(resolver, "resolver");
        this.fetcher = java.util.Objects.requireNonNull(fetcher, "fetcher");
        this.logger = java.util.Objects.requireNonNull(logger, "logger");
    }

    /** A server-side or parse failure, carrying the typed error. */
    public static final class MetadataFetchException extends Exception {
        private final AppError error;

        MetadataFetchException(AppError error) {
            super(error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH));
            this.error = error;
        }

        public AppError error() {
            return error;
        }
    }

    private String cachedText(String key) {
        Object value = cache.get(key);
        return value instanceof String text ? text : null;
    }

    /** Drops cached metadata; used when the user retries after a failure. */
    public void invalidate() {
        cache.clear();
    }

    /**
     * Loads the Mojang version manifest.
     *
     * @param preferMirror whether to try the mirror before the official host
     */
    public VersionManifest loadManifest(boolean preferMirror) throws MetadataFetchException {
        String key = "manifest";
        String cached = cachedText(key);
        if (cached != null) {
            try {
                return VersionManifest.parse(cached);
            } catch (MetadataMapper.MetadataException e) {
                // A cached document that no longer parses cannot happen unless the
                // code changed under us; refetch rather than fail forever.
                cache.remove(key);
            }
        }
        String json = fetchFirst("version manifest", ResourceKind.VERSION_MANIFEST, "minecraft/manifest", "");
        try {
            VersionManifest manifest = VersionManifest.parse(json);
            cache.put(key, json);
            logger.info("Version manifest loaded: " + manifest.versions().size() + " versions, latest release "
                    + manifest.latestRelease());
            return manifest;
        } catch (MetadataMapper.MetadataException e) {
            throw new MetadataFetchException(e.error());
        }
    }

    /**
     * Loads the version JSON for one Minecraft version.
     *
     * <p>The URL comes from the manifest: Mojang now hands out
     * {@code /v1/packages/<hash>/<version>.json}, so a synthesised URL does not
     * work and must not be attempted.
     */
    public VersionJson loadVersionJson(
            io.github.mcxz.app.domain.MinecraftVersion version, boolean preferMirror)
            throws MetadataFetchException {
        String key = "version:" + version.id();
        String cached = cachedText(key);
        if (cached != null) {
            try {
                return VersionJson.parse(cached);
            } catch (MetadataMapper.MetadataException e) {
                cache.remove(key);
            }
        }
        String json = fetchFromManifestUrl(version, preferMirror, "version json " + version.id());
        try {
            VersionJson parsed = VersionJson.parse(json);
            if (!parsed.id().equals(version.id())) {
                // A mirror that serves the wrong document must not be trusted: the
                // id mismatch would otherwise install a different game version.
                throw new MetadataFetchException(new AppError(
                        ErrorType.METADATA_INVALID,
                        "err.metadata.versionMismatch",
                        io.github.mcxz.app.i18n.Messages.english("err.metadata.versionMismatchDetail", version.id(), parsed.id())));
            }
            cache.put(key, json);
            return parsed;
        } catch (MetadataMapper.MetadataException e) {
            throw new MetadataFetchException(e.error());
        }
    }

    /** Loads and parses an asset index from its metadata URL. */
    public AssetIndexFile loadAssetIndex(
            VersionJson.AssetIndex descriptor, boolean preferMirror)
            throws MetadataFetchException {
        if (descriptor == null || !descriptor.hasUrl()) {
            throw new MetadataFetchException(new AppError(
                    ErrorType.METADATA_INVALID,
                    "err.metadata.noAssetIndex",
                    "asset index missing for version json"));
        }
        String key = "assets:" + descriptor.id();
        String cached = cachedText(key);
        if (cached != null) {
            try {
                return AssetIndexFile.parse(cached, descriptor.id());
            } catch (MetadataMapper.MetadataException e) {
                cache.remove(key);
            }
        }
        String json = fetchAbsolute(URI.create(descriptor.url()), preferMirror, "asset index " + descriptor.id());
        try {
            AssetIndexFile index = AssetIndexFile.parse(json, descriptor.id());
            cache.put(key, json);
            logger.info("Asset index " + index.id() + " has " + index.size() + " entries and "
                    + index.distinctObjects().size() + " distinct objects");
            return index;
        } catch (MetadataMapper.MetadataException e) {
            throw new MetadataFetchException(e.error());
        }
    }

    /**
     * Fetches a document from the URL the vendor metadata gave us.
     *
     * <p>When a mirror is enabled we first try to re-target the URL onto a
     * verified mirror route. If the mirror does not know that prefix we use the
     * original URL instead of inventing one.
     */
    private String fetchFromManifestUrl(
            io.github.mcxz.app.domain.MinecraftVersion version, boolean preferMirror, String what)
            throws MetadataFetchException {
        URI official;
        try {
            official = URI.create(version.url());
        } catch (IllegalArgumentException e) {
            throw new MetadataFetchException(new AppError(
                    ErrorType.METADATA_INVALID, "err.metadata.manifestUrl", version.url(), e));
        }
        return fetchAbsolute(official, preferMirror, what);
    }

    private String fetchAbsolute(URI official, boolean preferMirror, String what)
            throws MetadataFetchException {
        List<URI> candidates = new ArrayList<>();
        if (preferMirror) {
            for (DownloadSource source : resolver.allSources()) {
                if (source.isOfficial()) {
                    continue;
                }
                Optional<URI> retargeted = resolver.retarget(official, source);
                if (retargeted.isPresent() && !candidates.contains(retargeted.get())) {
                    candidates.add(retargeted.get());
                }
            }
        }
        if (!candidates.contains(official)) {
            candidates.add(official);
        }
        return fetchCandidates(candidates, what);
    }

    private String fetchFirst(String what, ResourceKind kind, String group, String path)
            throws MetadataFetchException {
        List<URI> candidates = new ArrayList<>();
        for (DownloadSource source : resolver.sourcesFor(kind)) {
            Optional<URI> resolved = resolver.resolve(
                    kind, source, SourceResolver.ResourceRequest.of(group, path));
            resolved.ifPresent(uri -> {
                if (!candidates.contains(uri)) {
                    candidates.add(uri);
                }
            });
        }
        if (candidates.isEmpty()) {
            throw new MetadataFetchException(new AppError(
                    ErrorType.NOT_FOUND, "err.metadata.noSource", group + "/" + path));
        }
        return fetchCandidates(candidates, what);
    }

    private String fetchCandidates(List<URI> candidates, String what)
            throws MetadataFetchException {
        AppError last = null;
        for (URI candidate : candidates) {
            logger.debug("Fetching " + what + ": " + candidate.getHost() + candidate.getPath());
            HttpFetcher.FetchResult result = fetcher.fetchText(candidate);
            if (result.ok()) {
                return result.text();
            }
            AppError error = result.error();
            logger.warn("Failed to fetch " + what + " from " + candidate.getHost() + ": "
                    + (error == null ? "unknown error" : error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH)));
            last = error;
        }
        throw new MetadataFetchException(last == null
                ? new AppError(ErrorType.NETWORK_UNREACHABLE, "err.metadata.fetchFailed",
                        java.util.List.<Object>of(what), "no candidate succeeded", null)
                : last);
    }

    /** The sources that will be tried for a metadata kind, for diagnostics. */
    public List<String> describeSources(ResourceKind kind) {
        return resolver.sourcesFor(kind).stream().map(DownloadSource::displayName).toList();
    }

    /**
     * The exact JSON text of a version document that has already been loaded.
     *
     * <p>Installers write the version JSON verbatim, so a launcher cannot tell a
     * locally installed version from a downloaded one. Re-serialising the parsed
     * form would change key order and numbers and is therefore not an option.
     *
     * @param json a document previously returned by this service
     * @return the original text, or a re-serialisation when the cache was cleared
     */
    public String cachedVersionJsonText(
            io.github.mcxz.app.metadata.VersionJson json) {
        String cached = cachedText("version:" + json.id());
        if (cached != null) {
            return cached;
        }
        // The cache is per-install and only cleared by invalidate(); reaching here
        // means something cleared it mid-plan, which is recoverable by writing a
        // semantically identical document.
        try {
            return MetadataMapper.mapper().writeValueAsString(json.raw());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(
                    "cannot re-serialise version JSON for " + json.id(), e);
        }
    }
}
