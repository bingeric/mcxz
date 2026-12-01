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

    @Test
    @DisplayName("isValidVersionId accepts safe names (including Unicode) and rejects traversal or reserved names")
    void validatesCustomVersionNames() {
        assertTrue(GameDirectory.isValidVersionId("1.21.4"));
        assertTrue(GameDirectory.isValidVersionId("1.21.4-fabric-0.16.10"));
        assertTrue(GameDirectory.isValidVersionId("1.21.4-\u751f\u7535"));
        assertFalse(GameDirectory.isValidVersionId(""));
        assertFalse(GameDirectory.isValidVersionId("   "));
        assertFalse(GameDirectory.isValidVersionId(".."));
        assertFalse(GameDirectory.isValidVersionId("a/b"));
        assertFalse(GameDirectory.isValidVersionId("a\\b"));
        assertFalse(GameDirectory.isValidVersionId("bad:name"));
        assertFalse(GameDirectory.isValidVersionId("trailing."));
        assertFalse(GameDirectory.isValidVersionId(" leading"));
        assertFalse(GameDirectory.isValidVersionId("CON"));
        assertFalse(GameDirectory.isValidVersionId("nul.json"));
    }

    @Test
    @DisplayName("listInstalledVersionDetails parses clientVersion, loader type, mods count, and saves")
    void inspectsInstalledVersionDetails() throws IOException {
        Path root = tempDir.resolve(".minecraft");
        Path fabricDir = root.resolve("versions/my-fabric");
        Files.createDirectories(fabricDir.resolve("mods"));
        Files.createDirectories(fabricDir.resolve("saves/MyWorld"));
        Files.writeString(fabricDir.resolve("mods/fabric-api.jar"), "jar");
        Files.writeString(fabricDir.resolve("my-fabric.json"), """
                {
                  "id": "my-fabric",
                  "clientVersion": "1.21.4",
                  "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
                  "libraries": [{"name": "net.fabricmc:fabric-loader:0.16.10"}]
                }
                """, StandardCharsets.UTF_8);

        Path vanillaDir = root.resolve("versions/1.21.4");
        Files.createDirectories(vanillaDir);
        Files.writeString(vanillaDir.resolve("1.21.4.json"), "{\"id\":\"1.21.4\"}");

        List<InstalledVersion> details = MinecraftLayout.listInstalledVersionDetails(root);
        assertEquals(2, details.size());

        InstalledVersion vanilla = details.get(0);
        assertEquals("1.21.4", vanilla.id());
        assertEquals("1.21.4", vanilla.minecraftVersion());
        assertEquals("", vanilla.loaderSummary());
        assertFalse(vanilla.isolated());
        assertFalse(vanilla.hasSaves());

        InstalledVersion fabric = details.get(1);
        assertEquals("my-fabric", fabric.id());
        assertEquals("1.21.4", fabric.minecraftVersion());
        assertEquals("Fabric", fabric.loaderSummary());
        assertTrue(fabric.isolated());
        assertTrue(fabric.hasSaves());
        assertEquals(1, fabric.modCount());
        assertEquals(fabricDir.resolve("mods").toAbsolutePath().normalize(), fabric.modsDirectory());
    }

    @Test
    @DisplayName("deleteInstalledVersion removes version folder and matching launcher profile without touching others")
    void deletesInstalledVersionAndUpdatesProfiles() throws IOException {
        Path root = tempDir.resolve(".minecraft");
        MinecraftLayout.ensureBaseStructure(root, "1.21.4", true);
        MinecraftLayout.ensureBaseStructure(root, "my-fabric", true);
        Files.writeString(root.resolve("versions/1.21.4/1.21.4.json"), "{\"id\":\"1.21.4\"}");
        Files.writeString(root.resolve("versions/my-fabric/my-fabric.json"), "{\"id\":\"my-fabric\"}");
        Files.writeString(root.resolve("libraries/shared.jar"), "keep");

        StagingArea staging = StagingArea.create(root);
        try {
            MinecraftLayout.ensureLauncherProfiles(root, "1.21.4", true, staging);
            MinecraftLayout.ensureLauncherProfiles(root, "my-fabric", true, staging);
        } finally {
            staging.cleanup();
        }

        MinecraftLayout.deleteInstalledVersion(root, "my-fabric");

        assertFalse(Files.exists(root.resolve("versions/my-fabric")));
        assertTrue(Files.isRegularFile(root.resolve("versions/1.21.4/1.21.4.json")));
        assertTrue(Files.isRegularFile(root.resolve("libraries/shared.jar")));

        JsonNode json = MAPPER.readTree(Files.readString(root.resolve("launcher_profiles.json")));
        assertFalse(json.path("profiles").has("mcxz-my-fabric"));
        assertTrue(json.path("profiles").has("mcxz-1.21.4"));
    }
}
