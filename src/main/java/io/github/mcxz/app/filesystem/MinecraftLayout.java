package io.github.mcxz.app.filesystem;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Initializes and maintains a standard {@code .minecraft} directory layout
 * compatible with the Official Minecraft Launcher, HMCL, PCL2, and BakaXL.
 *
 * <p>All updates to {@code launcher_profiles.json} are non-destructive: existing
 * profiles, authentication fields, and launcher settings are preserved intact.
 */
public final class MinecraftLayout {

    private static final ObjectMapper PRETTY_MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private MinecraftLayout() {
    }

    /**
     * Ensures the standard {@code .minecraft} directories exist, including
     * isolated per-version subdirectories under {@code versions/<versionId>/}
     * when {@code isolated} is enabled.
     */
    public static void ensureBaseStructure(
            Path gameDir, String versionId, boolean isolated) throws IOException {
        Objects.requireNonNull(gameDir, "gameDir");
        Objects.requireNonNull(versionId, "versionId");

        Files.createDirectories(gameDir.resolve("assets").resolve("indexes"));
        Files.createDirectories(gameDir.resolve("assets").resolve("objects"));
        Files.createDirectories(gameDir.resolve("libraries"));
        Path versionDir = gameDir.resolve("versions").resolve(versionId);
        Files.createDirectories(versionDir);

        if (isolated) {
            Files.createDirectories(versionDir.resolve("mods"));
            Files.createDirectories(versionDir.resolve("saves"));
            Files.createDirectories(versionDir.resolve("config"));
            Files.createDirectories(versionDir.resolve("resourcepacks"));
            Files.createDirectories(versionDir.resolve("shaderpacks"));
        } else {
            Files.createDirectories(gameDir.resolve("mods"));
        }
    }

    /**
     * Ensures {@code launcher_profiles.json} exists and registers (or updates) an
     * entry for {@code versionId} without overwriting existing profiles or user data.
     */
    public static void ensureLauncherProfiles(
            Path gameDir, String versionId, boolean isolated, StagingArea staging)
            throws IOException {
        Objects.requireNonNull(gameDir, "gameDir");
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(staging, "staging");

        Path profilesFile = gameDir.resolve("launcher_profiles.json");
        ObjectNode root = loadOrCreateRoot(profilesFile);

        ObjectNode profiles = ensureObject(root, "profiles");
        String profileKey = profileKey(versionId);
        ObjectNode entry = profiles.get(profileKey) instanceof ObjectNode existing
                ? existing
                : PRETTY_MAPPER.createObjectNode();

        String now = Instant.now().toString();
        if (!entry.hasNonNull("created")) {
            entry.put("created", now);
        }
        entry.put("lastUsed", now);
        entry.put("name", versionId);
        entry.put("type", "custom");
        entry.put("lastVersionId", versionId);
        if (isolated) {
            Path isolatedDir = gameDir.resolve("versions").resolve(versionId)
                    .toAbsolutePath().normalize();
            entry.put("gameDir", isolatedDir.toString());
        } else {
            entry.remove("gameDir");
        }
        profiles.set(profileKey, entry);

        if (!root.hasNonNull("selectedProfile") && profiles.size() == 1) {
            root.put("selectedProfile", profileKey);
        }
        ensureDefaultSettings(root);
        if (!root.has("version")) {
            root.put("version", 3);
        }

        String json = PRETTY_MAPPER.writeValueAsString(root) + System.lineSeparator();
        Path temp = staging.tempFileFor("launcher_profiles.json");
        Files.writeString(temp, json, StandardCharsets.UTF_8);
        StagingArea.commit(temp, profilesFile);
    }

    /**
     * Checks whether {@code versions/<versionId>/<versionId>.json} already exists
     * on disk.
     */
    public static boolean hasExistingVersion(Path gameDir, String versionId) {
        if (gameDir == null || versionId == null || !GameDirectory.isValidVersionId(versionId)) {
            return false;
        }
        Path json = gameDir.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        return Files.isRegularFile(json);
    }

    /**
     * Scans {@code versions/<id>/<id>.json} under {@code gameDir} and returns rich
     * metadata for each installed version, sorted alphabetically by version ID.
     */
    public static List<InstalledVersion> listInstalledVersionDetails(Path gameDir) {
        if (gameDir == null) {
            return List.of();
        }
        Path normalizedRoot = gameDir.toAbsolutePath().normalize();
        Path versionsDir = normalizedRoot.resolve("versions");
        if (!Files.isDirectory(versionsDir)) {
            return List.of();
        }
        List<InstalledVersion> results = new ArrayList<>();
        try (var entries = Files.list(versionsDir)) {
            entries.filter(Files::isDirectory).forEach(dir -> {
                Path name = dir.getFileName();
                if (name == null) {
                    return;
                }
                String id = name.toString();
                Path jsonFile = dir.resolve(id + ".json");
                if (!Files.isRegularFile(jsonFile)) {
                    return;
                }
                results.add(inspectInstalledVersion(normalizedRoot, dir, id, jsonFile));
            });
        } catch (IOException ignored) {
            return List.of();
        }
        results.sort(Comparator.comparing(InstalledVersion::id, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(results);
    }

    private static InstalledVersion inspectInstalledVersion(
            Path gameRoot, Path versionDir, String id, Path jsonFile) {
        String mcVersion = id;
        String loaderSummary = "";
        try {
            JsonNode tree = PRETTY_MAPPER.readTree(Files.readString(jsonFile, StandardCharsets.UTF_8));
            if (tree instanceof ObjectNode obj) {
                String clientVersion = textField(obj, "clientVersion");
                String inheritsFrom = textField(obj, "inheritsFrom");
                if (!clientVersion.isEmpty()) {
                    mcVersion = clientVersion;
                } else if (!inheritsFrom.isEmpty()) {
                    mcVersion = inheritsFrom;
                }
                loaderSummary = detectLoaderSummary(id, obj);
            }
        } catch (IOException ignored) {
            // Keep the directory visible even if the version JSON is damaged so the user can inspect or delete it.
            loaderSummary = detectLoaderFromId(id);
        }

        boolean isolated = Files.isDirectory(versionDir.resolve("mods"))
                || Files.isDirectory(versionDir.resolve("saves"))
                || Files.isDirectory(versionDir.resolve("config"));
        Path modsDir = isolated ? versionDir.resolve("mods") : gameRoot.resolve("mods");
        boolean hasSaves = hasDirectoryEntries(versionDir.resolve("saves"));
        int modCount = countModJars(modsDir);
        return new InstalledVersion(
                id, mcVersion, loaderSummary, versionDir, modsDir, isolated, hasSaves, modCount);
    }

    private static String textField(ObjectNode obj, String field) {
        JsonNode node = obj.get(field);
        return node != null && node.isTextual() ? node.asText().trim() : "";
    }

    private static String detectLoaderSummary(String id, ObjectNode obj) {
        String mainClass = textField(obj, "mainClass").toLowerCase(Locale.ROOT);
        if (mainClass.contains("quiltmc")) {
            return "Quilt";
        }
        if (mainClass.contains("fabricmc")) {
            return "Fabric";
        }
        JsonNode libs = obj.get("libraries");
        if (libs != null && libs.isArray()) {
            boolean hasNeoForge = false;
            boolean hasForge = false;
            boolean hasQuilt = false;
            boolean hasFabric = false;
            for (JsonNode lib : libs) {
                JsonNode nameNode = lib.get("name");
                if (nameNode == null || !nameNode.isTextual()) {
                    continue;
                }
                String name = nameNode.asText().toLowerCase(Locale.ROOT);
                if (name.startsWith("net.neoforged:")) {
                    hasNeoForge = true;
                } else if (name.startsWith("net.minecraftforge:")) {
                    hasForge = true;
                } else if (name.startsWith("org.quiltmc:quilt-loader:")) {
                    hasQuilt = true;
                } else if (name.startsWith("net.fabricmc:fabric-loader:")) {
                    hasFabric = true;
                }
            }
            if (hasNeoForge) {
                return "NeoForge";
            }
            if (hasForge) {
                return "Forge";
            }
            if (hasQuilt) {
                return "Quilt";
            }
            if (hasFabric) {
                return "Fabric";
            }
        }
        return detectLoaderFromId(id);
    }

    private static String detectLoaderFromId(String id) {
        String lower = id.toLowerCase(Locale.ROOT);
        if (lower.contains("neoforge")) {
            return "NeoForge";
        }
        if (lower.contains("forge")) {
            return "Forge";
        }
        if (lower.contains("quilt")) {
            return "Quilt";
        }
        if (lower.contains("fabric")) {
            return "Fabric";
        }
        return "";
    }

    private static boolean hasDirectoryEntries(Path dir) {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (var entries = Files.list(dir)) {
            return entries.findAny().isPresent();
        } catch (IOException ignored) {
            return false;
        }
    }

    private static int countModJars(Path modsDir) {
        if (!Files.isDirectory(modsDir)) {
            return 0;
        }
        try (var entries = Files.list(modsDir)) {
            return (int) entries
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .count();
        } catch (IOException ignored) {
            return 0;
        }
    }

    /**
     * Deletes {@code versions/<versionId>/} and removes any matching entry from
     * {@code launcher_profiles.json} without affecting other versions or shared assets/libraries.
     */
    public static void deleteInstalledVersion(Path gameDir, String versionId) throws IOException {
        Objects.requireNonNull(gameDir, "gameDir");
        Objects.requireNonNull(versionId, "versionId");

        GameDirectory gd = GameDirectory.open(gameDir);
        Path targetDir = gd.versionDirectory(versionId);
        if (Files.exists(targetDir)) {
            try (var walk = Files.walk(targetDir)) {
                List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
                for (Path p : paths) {
                    Files.deleteIfExists(p);
                }
            }
        }
        removeProfileEntries(gd.root(), versionId);
    }

    private static void removeProfileEntries(Path gameRoot, String versionId) throws IOException {
        Path profilesFile = gameRoot.resolve("launcher_profiles.json");
        if (!Files.isRegularFile(profilesFile)) {
            return;
        }
        String raw = Files.readString(profilesFile, StandardCharsets.UTF_8);
        if (raw.isBlank()) {
            return;
        }
        JsonNode parsed;
        try {
            parsed = PRETTY_MAPPER.readTree(raw);
        } catch (IOException ignored) {
            // Never clobber a corrupted user file during a version delete.
            return;
        }
        if (!(parsed instanceof ObjectNode root)) {
            return;
        }
        JsonNode profilesNode = root.get("profiles");
        if (!(profilesNode instanceof ObjectNode profiles)) {
            return;
        }

        String expectedKey = profileKey(versionId);
        List<String> keysToRemove = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> fields = profiles.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            if (key.equals(expectedKey)) {
                keysToRemove.add(key);
            } else if (value instanceof ObjectNode obj
                    && versionId.equals(textField(obj, "lastVersionId"))) {
                keysToRemove.add(key);
            }
        }
        if (keysToRemove.isEmpty()) {
            return;
        }
        for (String key : keysToRemove) {
            profiles.remove(key);
        }
        String selected = textField(root, "selectedProfile");
        if (keysToRemove.contains(selected)) {
            Iterator<String> remaining = profiles.fieldNames();
            if (remaining.hasNext()) {
                root.put("selectedProfile", remaining.next());
            } else {
                root.remove("selectedProfile");
            }
        }

        String json = PRETTY_MAPPER.writeValueAsString(root) + System.lineSeparator();
        Path temp = profilesFile.resolveSibling("launcher_profiles.json.tmp");
        try {
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            StagingArea.commit(temp, profilesFile);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static ObjectNode loadOrCreateRoot(Path profilesFile) throws IOException {
        if (!Files.isRegularFile(profilesFile)) {
            return PRETTY_MAPPER.createObjectNode();
        }
        String raw = Files.readString(profilesFile, StandardCharsets.UTF_8);
        if (raw.isBlank()) {
            return PRETTY_MAPPER.createObjectNode();
        }
        try {
            JsonNode parsed = PRETTY_MAPPER.readTree(raw);
            if (parsed instanceof ObjectNode obj) {
                return obj;
            }
        } catch (IOException ignored) {
            // Preserve the unreadable file before replacing it so user data is never lost silently.
        }
        Path backup = profilesFile.resolveSibling("launcher_profiles.json.bak");
        Files.copy(profilesFile, backup, StandardCopyOption.REPLACE_EXISTING);
        return PRETTY_MAPPER.createObjectNode();
    }

    private static ObjectNode ensureObject(ObjectNode parent, String field) {
        JsonNode existing = parent.get(field);
        if (existing instanceof ObjectNode obj) {
            return obj;
        }
        ObjectNode created = PRETTY_MAPPER.createObjectNode();
        parent.set(field, created);
        return created;
    }

    private static void ensureDefaultSettings(ObjectNode root) {
        if (root.has("settings") && root.get("settings").isObject()) {
            return;
        }
        ObjectNode settings = PRETTY_MAPPER.createObjectNode();
        settings.put("crashAssistance", true);
        settings.put("enableAdvanced", false);
        settings.put("enableAnalytics", false);
        settings.put("enableHistorical", false);
        settings.put("enableReleases", true);
        settings.put("enableSnapshots", false);
        settings.put("keepLauncherOpen", false);
        settings.put("profileActivationLimit", 2);
        settings.put("showGameLog", false);
        settings.put("showMenu", false);
        settings.put("soundOn", false);
        root.set("settings", settings);
    }

    static String profileKey(String versionId) {
        return "mcxz-" + versionId.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
