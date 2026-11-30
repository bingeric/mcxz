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
        if (gameDir == null || versionId == null || versionId.isBlank()) {
            return false;
        }
        Path json = gameDir.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        return Files.isRegularFile(json);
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
