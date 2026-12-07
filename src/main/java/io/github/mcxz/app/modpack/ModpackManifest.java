package io.github.mcxz.app.modpack;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.filesystem.GameDirectory;
import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * Normalized metadata parsed from a Modrinth {@code .mrpack} or CurseForge {@code .zip}
 * modpack archive.
 */
public record ModpackManifest(
        ModpackFormat format,
        String name,
        String packVersion,
        String summary,
        String minecraftVersion,
        LoaderId loader,
        String loaderVersion,
        List<FileEntry> files,
        List<ManualEntry> manualFiles,
        List<String> overridePrefixes,
        int overrideFileCount) {

    public ModpackManifest {
        Objects.requireNonNull(format, "format");
        name = name == null ? "" : name.trim();
        packVersion = packVersion == null ? "" : packVersion.trim();
        summary = summary == null ? "" : summary.trim();
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        loader = loader == null ? LoaderId.VANILLA : loader;
        loaderVersion = loaderVersion == null ? "" : loaderVersion.trim();
        files = files == null ? List.of() : List.copyOf(files);
        manualFiles = manualFiles == null ? List.of() : List.copyOf(manualFiles);
        overridePrefixes = overridePrefixes == null ? List.of() : List.copyOf(overridePrefixes);
        overrideFileCount = Math.max(0, overrideFileCount);
    }

    /** One downloadable file inside a modpack manifest, relative to the version directory. */
    public record FileEntry(
            String relativePath,
            FileIntegrity integrity,
            List<URI> downloadUrls) {

        public FileEntry {
            Objects.requireNonNull(relativePath, "relativePath");
            integrity = integrity == null ? FileIntegrity.UNKNOWN : integrity;
            downloadUrls = downloadUrls == null ? List.of() : List.copyOf(downloadUrls);
        }
    }

    /** A modpack file that cannot be downloaded automatically without a platform API key or browser consent. */
    public record ManualEntry(
            String displayName,
            String relativeFolder,
            String webUrl) {

        public ManualEntry {
            displayName = displayName == null ? "" : displayName;
            relativeFolder = relativeFolder == null || relativeFolder.isBlank() ? "mods" : relativeFolder;
            webUrl = webUrl == null ? "" : webUrl;
        }
    }

    /**
     * Generates a clean, cross-platform safe default version ID from the pack name
     * and version (for example {@code "Fabulously Optimized 6.2.1"}).
     */
    public String suggestedVersionId() {
        String raw;
        if (name.isEmpty()) {
            raw = minecraftVersion;
        } else if (packVersion.isEmpty() || name.contains(packVersion)) {
            raw = name;
        } else {
            raw = name + " " + packVersion;
        }
        String sanitized = sanitizeVersionId(raw);
        if (GameDirectory.isValidVersionId(sanitized)) {
            return sanitized;
        }
        String fallback = sanitizeVersionId(minecraftVersion + "-modpack");
        return GameDirectory.isValidVersionId(fallback) ? fallback : "modpack";
    }

    static String sanitizeVersionId(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch < 0x20 || ch == '<' || ch == '>' || ch == ':' || ch == '"'
                    || ch == '/' || ch == '\\' || ch == '|' || ch == '?' || ch == '*') {
                sb.append('-');
            } else {
                sb.append(ch);
            }
        }
        String cleaned = sb.toString()
                .replace("..", "-")
                .replaceAll("\\s+", " ")
                .trim();
        while (cleaned.endsWith(".") || cleaned.endsWith(" ")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        if (cleaned.length() > 96) {
            cleaned = cleaned.substring(0, 96).trim();
            while (cleaned.endsWith(".")) {
                cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
            }
        }
        return cleaned;
    }
}
