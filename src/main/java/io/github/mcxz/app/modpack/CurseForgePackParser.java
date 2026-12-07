package io.github.mcxz.app.modpack;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Parses CurseForge modpack {@code .zip} archives ({@code manifest.json}).
 *
 * <p>CurseForge manifests list mods solely by {@code (projectID, fileID)} without
 * direct download URLs. When no CurseForge API key is configured, these entries
 * are surfaced honestly as {@link ModpackManifest.ManualEntry} items while base
 * Minecraft, mod loader, and {@code overrides/} still install automatically.
 */
public final class CurseForgePackParser {

    static final String MANIFEST_ENTRY = "manifest.json";
    private static final int MAX_MANIFEST_BYTES = 16 * 1024 * 1024;

    private CurseForgePackParser() {
    }

    static ModpackManifest parse(ZipFile zip) throws IOException, ModpackParser.ModpackException {
        ZipEntry manifestEntry = zip.getEntry(MANIFEST_ENTRY);
        if (manifestEntry == null) {
            throw invalid("missing " + MANIFEST_ENTRY);
        }
        String raw = readBoundedUtf8(zip, manifestEntry);
        JsonNode root;
        try {
            root = MetadataMapper.mapper().readTree(raw);
        } catch (IOException e) {
            throw invalid("invalid JSON in " + MANIFEST_ENTRY + ": " + e.getMessage());
        }
        if (!root.isObject()) {
            throw invalid(MANIFEST_ENTRY + " root must be a JSON object");
        }

        String name = text(root, "name");
        String version = text(root, "version");
        String author = text(root, "author");
        String summary = author.isEmpty() ? "" : "Author: " + author;

        JsonNode mcNode = root.path("minecraft");
        if (!mcNode.isObject()) {
            throw invalid("missing minecraft object in " + MANIFEST_ENTRY);
        }
        String mcVersion = text(mcNode, "version");
        if (mcVersion.isEmpty()) {
            throw invalid("missing minecraft.version in " + MANIFEST_ENTRY);
        }

        LoaderId loader = LoaderId.VANILLA;
        String loaderVersion = "";
        JsonNode loadersNode = mcNode.path("modLoaders");
        if (loadersNode.isArray() && !loadersNode.isEmpty()) {
            JsonNode chosen = loadersNode.get(0);
            for (JsonNode candidate : loadersNode) {
                if (candidate.path("primary").asBoolean(false)) {
                    chosen = candidate;
                    break;
                }
            }
            String loaderIdRaw = text(chosen, "id");
            ParsedLoader parsed = parseLoaderId(loaderIdRaw);
            loader = parsed.loader();
            loaderVersion = parsed.version();
        }

        List<ModpackManifest.ManualEntry> manualFiles = new ArrayList<>();
        JsonNode filesNode = root.path("files");
        if (filesNode.isArray()) {
            for (JsonNode entry : filesNode) {
                long projectId = entry.path("projectID").asLong(-1L);
                long fileId = entry.path("fileID").asLong(-1L);
                if (projectId <= 0 || fileId <= 0) {
                    continue;
                }
                String url = "https://www.curseforge.com/projects/" + projectId + "/files/" + fileId;
                manualFiles.add(new ModpackManifest.ManualEntry(
                        "CurseForge Mod #" + projectId + " (file " + fileId + ")",
                        "mods",
                        url));
            }
        }

        String overridesDir = text(root, "overrides");
        if (overridesDir.isEmpty()) {
            overridesDir = "overrides";
        }
        String overridePrefix = overridesDir.replace('\\', '/');
        if (!overridePrefix.endsWith("/")) {
            overridePrefix = overridePrefix + "/";
        }
        int overrideCount = countEntries(zip, overridePrefix);
        List<String> prefixes = overrideCount > 0 ? List.of(overridePrefix) : List.of();

        return new ModpackManifest(
                ModpackFormat.CURSEFORGE_ZIP,
                name,
                version,
                summary,
                mcVersion,
                loader,
                loaderVersion,
                List.of(),
                manualFiles,
                prefixes,
                overrideCount);
    }

    private record ParsedLoader(LoaderId loader, String version) {
    }

    static ParsedLoader parseLoaderId(String raw) {
        if (raw == null || raw.isBlank()) {
            return new ParsedLoader(LoaderId.VANILLA, "");
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("neoforge-")) {
            return new ParsedLoader(LoaderId.NEOFORGE, trimmed.substring("neoforge-".length()));
        }
        if (lower.startsWith("forge-")) {
            return new ParsedLoader(LoaderId.FORGE, trimmed.substring("forge-".length()));
        }
        if (lower.startsWith("fabric-")) {
            return new ParsedLoader(LoaderId.FABRIC, trimmed.substring("fabric-".length()));
        }
        if (lower.startsWith("quilt-")) {
            return new ParsedLoader(LoaderId.QUILT, trimmed.substring("quilt-".length()));
        }
        return new ParsedLoader(LoaderId.VANILLA, "");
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
            byte[] bytes = in.readNBytes(MAX_MANIFEST_BYTES + 1);
            if (bytes.length > MAX_MANIFEST_BYTES) {
                throw invalid(entry.getName() + " exceeds size cap");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static String text(JsonNode obj, String field) {
        if (obj == null) {
            return "";
        }
        JsonNode n = obj.get(field);
        return n != null && n.isTextual() ? n.asText().trim() : "";
    }

    private static ModpackParser.ModpackException invalid(String detail) {
        return new ModpackParser.ModpackException(new AppError(
                ErrorType.METADATA_INVALID,
                "err.modpack.invalidManifest",
                detail));
    }
}
