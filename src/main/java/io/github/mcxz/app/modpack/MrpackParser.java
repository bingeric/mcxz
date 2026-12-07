package io.github.mcxz.app.modpack;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.download.HttpClients;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Parses Modrinth {@code .mrpack} archives ({@code modrinth.index.json}, format v1).
 */
public final class MrpackParser {

    static final String INDEX_ENTRY = "modrinth.index.json";
    private static final int MAX_INDEX_BYTES = 16 * 1024 * 1024;

    private MrpackParser() {
    }

    static ModpackManifest parse(ZipFile zip) throws IOException, ModpackParser.ModpackException {
        ZipEntry indexEntry = zip.getEntry(INDEX_ENTRY);
        if (indexEntry == null) {
            throw invalid("missing " + INDEX_ENTRY);
        }
        String raw = readBoundedUtf8(zip, indexEntry);
        JsonNode root;
        try {
            root = MetadataMapper.mapper().readTree(raw);
        } catch (IOException e) {
            throw invalid("invalid JSON in " + INDEX_ENTRY + ": " + e.getMessage());
        }
        if (!root.isObject()) {
            throw invalid(INDEX_ENTRY + " root must be a JSON object");
        }
        int formatVersion = root.path("formatVersion").asInt(-1);
        if (formatVersion != 1) {
            throw invalid("unsupported mrpack formatVersion: " + formatVersion);
        }
        String game = text(root, "game");
        if (!game.isEmpty() && !"minecraft".equalsIgnoreCase(game)) {
            throw invalid("unsupported game in mrpack: " + game);
        }

        String name = text(root, "name");
        String versionId = text(root, "versionId");
        String summary = text(root, "summary");

        JsonNode deps = root.path("dependencies");
        if (!deps.isObject()) {
            throw invalid("missing dependencies object in " + INDEX_ENTRY);
        }
        String mcVersion = text(deps, "minecraft");
        if (mcVersion.isEmpty()) {
            throw invalid("missing dependencies.minecraft in " + INDEX_ENTRY);
        }

        LoaderId loader = LoaderId.VANILLA;
        String loaderVersion = "";
        if (hasNonBlank(deps, "neoforge")) {
            loader = LoaderId.NEOFORGE;
            loaderVersion = text(deps, "neoforge");
        } else if (hasNonBlank(deps, "forge")) {
            loader = LoaderId.FORGE;
            loaderVersion = text(deps, "forge");
        } else if (hasNonBlank(deps, "fabric-loader")) {
            loader = LoaderId.FABRIC;
            loaderVersion = text(deps, "fabric-loader");
        } else if (hasNonBlank(deps, "quilt-loader")) {
            loader = LoaderId.QUILT;
            loaderVersion = text(deps, "quilt-loader");
        }

        List<ModpackManifest.FileEntry> files = new ArrayList<>();
        JsonNode filesNode = root.path("files");
        if (filesNode.isArray()) {
            for (JsonNode entry : filesNode) {
                if (!entry.isObject()) {
                    continue;
                }
                JsonNode env = entry.path("env");
                if (env.isObject() && "unsupported".equalsIgnoreCase(text(env, "client"))) {
                    // Server-only mod or config; must not be installed on the client.
                    continue;
                }
                String path = normalizeRelativePath(text(entry, "path"));
                if (path == null) {
                    throw invalid("unsafe or empty file path in mrpack: " + text(entry, "path"));
                }

                List<URI> urls = new ArrayList<>();
                JsonNode downloads = entry.path("downloads");
                if (downloads.isArray()) {
                    for (JsonNode u : downloads) {
                        if (u.isTextual() && !u.asText().isBlank()) {
                            try {
                                URI uri = URI.create(u.asText().trim());
                                if (HttpClients.isSecure(uri)) {
                                    urls.add(uri);
                                }
                            } catch (IllegalArgumentException ignored) {
                                // Ignore malformed mirror entry if another valid URL exists.
                            }
                        }
                    }
                }
                if (urls.isEmpty()) {
                    throw invalid("file has no valid https download URL: " + path);
                }

                long fileSize = entry.path("fileSize").asLong(-1L);
                JsonNode hashes = entry.path("hashes");
                String sha1 = validHex(text(hashes, "sha1"), 40);
                String sha512 = validHex(text(hashes, "sha512"), 128);
                FileIntegrity integrity = (fileSize < 0 && sha1.isEmpty() && sha512.isEmpty())
                        ? FileIntegrity.UNKNOWN
                        : FileIntegrity.ofSha1AndSha512(fileSize >= 0 ? fileSize : -1L, sha1, sha512);
                files.add(new ModpackManifest.FileEntry(path, integrity, urls));
            }
        }

        List<String> prefixes = new ArrayList<>();
        int overrideCount = countEntries(zip, "overrides/");
        if (overrideCount > 0) {
            prefixes.add("overrides/");
        }
        int clientOverrideCount = countEntries(zip, "client-overrides/");
        if (clientOverrideCount > 0) {
            prefixes.add("client-overrides/");
        }

        return new ModpackManifest(
                ModpackFormat.MODRINTH_MRPACK,
                name,
                versionId,
                summary,
                mcVersion,
                loader,
                loaderVersion,
                files,
                List.of(),
                prefixes,
                overrideCount + clientOverrideCount);
    }

    static String normalizeRelativePath(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().replace('\\', '/');
        if (s.isEmpty() || s.startsWith("/") || s.matches("^[A-Za-z]:.*")) {
            return null;
        }
        for (String segment : s.split("/")) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return null;
            }
        }
        return s;
    }

    private static int countEntries(ZipFile zip, String prefix) {
        int count = 0;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (!entry.isDirectory() && entry.getName().replace('\\', '/').startsWith(prefix)) {
                count++;
            }
        }
        return count;
    }

    private static String readBoundedUtf8(ZipFile zip, ZipEntry entry)
            throws IOException, ModpackParser.ModpackException {
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] bytes = in.readNBytes(MAX_INDEX_BYTES + 1);
            if (bytes.length > MAX_INDEX_BYTES) {
                throw invalid(entry.getName() + " exceeds size cap");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static boolean hasNonBlank(JsonNode obj, String field) {
        return !text(obj, field).isEmpty();
    }

    private static String text(JsonNode obj, String field) {
        if (obj == null) {
            return "";
        }
        JsonNode n = obj.get(field);
        return n != null && n.isTextual() ? n.asText().trim() : "";
    }

    private static String validHex(String raw, int length) {
        if (raw == null || raw.length() != length) {
            return "";
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return "";
            }
        }
        return lower;
    }

    private static ModpackParser.ModpackException invalid(String detail) {
        return new ModpackParser.ModpackException(new AppError(
                ErrorType.METADATA_INVALID,
                "err.modpack.invalidManifest",
                detail));
    }
}
