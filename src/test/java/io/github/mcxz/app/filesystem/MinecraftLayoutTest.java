package io.github.mcxz.app.filesystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MinecraftLayoutTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("resolveTargetRoot creates .minecraft inside a parent directory when auto-enabled")
    void resolvesDotMinecraftSubfolder() throws IOException {
        Path parent = tempDir.resolve("Games");
        Files.createDirectories(parent);

        assertEquals(parent.resolve(".minecraft").normalize(),
                GameDirectory.resolveTargetRoot(parent, true));
        assertEquals(parent.normalize(),
                GameDirectory.resolveTargetRoot(parent, false));

        Path direct = parent.resolve(".minecraft");
        assertEquals(direct.normalize(),
                GameDirectory.resolveTargetRoot(direct, true));
    }

    @Test
    @DisplayName("resolveTargetRoot keeps an existing game directory that already has versions/")
    void keepsExistingGameRoot() throws IOException {
        Path custom = tempDir.resolve("CustomInstance");
        Files.createDirectories(custom.resolve("versions"));

        assertEquals(custom.normalize(),
                GameDirectory.resolveTargetRoot(custom, true));
    }

    @Test
    @DisplayName("ensureBaseStructure creates isolated subdirectories per version")
    void createsIsolatedVersionDirectories() throws IOException {
        Path root = tempDir.resolve(".minecraft");
        MinecraftLayout.ensureBaseStructure(root, "1.20.1-forge-47.4.28", true);
        MinecraftLayout.ensureBaseStructure(root, "fabric-loader-0.16.10-1.21.4", true);

        assertTrue(Files.isDirectory(root.resolve("assets/objects")));
        assertTrue(Files.isDirectory(root.resolve("libraries")));
        assertTrue(Files.isDirectory(root.resolve("versions/1.20.1-forge-47.4.28/mods")));
        assertTrue(Files.isDirectory(root.resolve("versions/1.20.1-forge-47.4.28/saves")));
        assertTrue(Files.isDirectory(root.resolve("versions/fabric-loader-0.16.10-1.21.4/mods")));
    }

    @Test
    @DisplayName("ensureLauncherProfiles initializes and non-destructively adds multiple isolated versions")
    void launcherProfilesPreservesExistingAndAddsMultiple() throws IOException {
        Path root = tempDir.resolve(".minecraft");
        Files.createDirectories(root);
        Files.writeString(root.resolve("launcher_profiles.json"), """
                {
                  "profiles": {
                    "user-existing": {
                      "name": "My Existing Survival",
                      "lastVersionId": "1.19.4"
                    }
                  },
                  "authenticationDatabase": { "demo": true },
                  "selectedProfile": "user-existing"
                }
                """, StandardCharsets.UTF_8);

        StagingArea staging = StagingArea.create(root);
        try {
            MinecraftLayout.ensureLauncherProfiles(root, "1.20.1", true, staging);
            MinecraftLayout.ensureLauncherProfiles(root, "fabric-loader-0.16.10-1.21.4", true, staging);
        } finally {
            staging.cleanup();
        }

        JsonNode json = MAPPER.readTree(Files.readString(root.resolve("launcher_profiles.json")));
        assertTrue(json.path("authenticationDatabase").path("demo").asBoolean());
        assertEquals("user-existing", json.path("selectedProfile").asText());
        assertEquals("1.19.4", json.path("profiles").path("user-existing").path("lastVersionId").asText());

        JsonNode fabricProfile = json.path("profiles").path("mcxz-fabric-loader-0.16.10-1.21.4");
        assertEquals("fabric-loader-0.16.10-1.21.4", fabricProfile.path("lastVersionId").asText());
        assertEquals(root.resolve("versions/fabric-loader-0.16.10-1.21.4").toAbsolutePath().normalize().toString(),
                fabricProfile.path("gameDir").asText());
    }

    @Test
    @DisplayName("listInstalledVersions discovers valid version directories sorted alphabetically")
    void listsInstalledVersions() throws IOException {
        Path root = tempDir.resolve(".minecraft");
        Files.createDirectories(root.resolve("versions/1.20.1"));
        Files.writeString(root.resolve("versions/1.20.1/1.20.1.json"), "{\"id\":\"1.20.1\"}");
        Files.createDirectories(root.resolve("versions/fabric-loader-0.16.10-1.20.1"));
        Files.writeString(root.resolve("versions/fabric-loader-0.16.10-1.20.1/fabric-loader-0.16.10-1.20.1.json"),
                "{\"id\":\"fabric-loader-0.16.10-1.20.1\"}");
        Files.createDirectories(root.resolve("versions/incomplete"));

        List<String> versions = GameDirectory.listInstalledVersions(root);
        assertEquals(List.of("1.20.1", "fabric-loader-0.16.10-1.20.1"), versions);
        assertTrue(MinecraftLayout.hasExistingVersion(root, "1.20.1"));
        assertFalse(MinecraftLayout.hasExistingVersion(root, "incomplete"));
    }
}
