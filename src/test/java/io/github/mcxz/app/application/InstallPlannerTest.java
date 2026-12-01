package io.github.mcxz.app.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.metadata.Rule;
import io.github.mcxz.app.metadata.VersionJson;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Covers plan construction and, more importantly, the merge rules that decide
 * which of two claims about the same file wins.
 */
class InstallPlannerTest {

    private static final Path GAME_DIR = Path.of("C:/mc-test/game").toAbsolutePath();

    private static final String VANILLA_JSON = """
            {
              "id": "1.20.1",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "javaVersion": {"majorVersion": 17, "component": "java-runtime-gamma"},
              "assets": "5",
              "assetIndex": {
                "id": "5",
                "url": "https://example.invalid/index5.json",
                "sha1": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "size": 10
              },
              "downloads": {
                "client": {
                  "url": "https://example.invalid/client.jar",
                  "sha1": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "size": 20
                }
              },
              "libraries": [
                {"name": "com.example:thing:1.0",
                 "downloads": {"artifact": {
                   "path": "com/example/thing/1.0/thing-1.0.jar",
                   "url": "https://example.invalid/thing.jar",
                   "sha1": "cccccccccccccccccccccccccccccccccccccccc",
                   "size": 30}}}
              ]
            }
            """;

    private static VersionJson parseVanilla() throws Exception {
        return VersionJson.parse(VANILLA_JSON);
    }

    private static ManagedFile file(String path, FileIntegrity integrity, String url) {
        return new ManagedFile(path, integrity, url == null ? null : URI.create(url), false);
    }

    private static LoaderProvider stubProvider(String resultingId) {
        return new LoaderProvider() {
            @Override
            public LoaderId loaderId() {
                return LoaderId.FABRIC;
            }

            @Override
            public List<io.github.mcxz.app.loader.LoaderVersion> listVersions(String mc)
                    throws java.io.IOException {
                return List.of();
            }

            @Override
            public LoaderAddition prepare(String mc, String loaderVersion) throws java.io.IOException {
                return LoaderAddition.empty();
            }

            @Override
            public String resultingVersionId(String mc, String loaderVersion) {
                return resultingId;
            }
        };
    }

    @Test
    @DisplayName("a vanilla plan writes the version JSON and carries the required Java version")
    void vanillaPlanBasics() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());
        VersionJson json = parseVanilla();

        var planned = planner.plan(GAME_DIR, "1.20.1", json, VANILLA_JSON, null,
                LoaderId.VANILLA, null, null, null);

        assertEquals("1.20.1", planned.plan().versionId());
        assertEquals(LoaderId.VANILLA, planned.plan().loader());
        assertEquals("", planned.plan().loaderVersion(),
                "vanilla must not carry a loader version");
        assertEquals(17, planned.plan().requiredJavaMajor());

        InstallPlan.WriteTextStep write = planned.plan().steps().stream()
                .filter(step -> step instanceof InstallPlan.WriteTextStep)
                .map(step -> (InstallPlan.WriteTextStep) step)
                .findFirst()
                .orElseThrow();
        assertEquals("versions/1.20.1/1.20.1.json", write.relativePath());
        assertEquals(VANILLA_JSON, write.content());
    }

    @Test
    @DisplayName("planning for the wrong version id is a programming error, not a silent mismatch")
    void versionIdMismatchIsRejected() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());

        assertThrows(IllegalArgumentException.class,
                () -> planner.plan(GAME_DIR, "1.20.2", parseVanilla(), VANILLA_JSON, null,
                        LoaderId.VANILLA, null, null, null));
    }

    @Test
    @DisplayName("a mod loader plan uses the provider's version id and merges its files")
    void loaderPlanMergesFiles() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());
        VersionJson json = parseVanilla();
        ManagedFile fabricLib = file("libraries/net/fabricmc/fabric-loader/0.16.10/fabric-loader-0.16.10.jar",
                FileIntegrity.UNKNOWN, "https://example.invalid/fabric-loader.jar");
        ManagedFile profile = new ManagedFile(
                "versions/fabric-loader-0.16.10-1.20.1/fabric-loader-0.16.10-1.20.1.json",
                FileIntegrity.UNKNOWN, null, false);
        LoaderProvider.LoaderAddition addition = new LoaderProvider.LoaderAddition(
                List.of(profile, fabricLib),
                List.of(new InstallPlan.WriteTextStep(
                        "versions/fabric-loader-0.16.10-1.20.1/fabric-loader-0.16.10-1.20.1.json",
                        "{}",
                        Note.of("step.writeLoaderJson", "Fabric"))),
                21);

        var planned = planner.plan(GAME_DIR, "1.20.1", json, VANILLA_JSON, null,
                LoaderId.FABRIC, stubProvider("fabric-loader-0.16.10-1.20.1"), "0.16.10", addition);

        assertEquals("fabric-loader-0.16.10-1.20.1", planned.plan().versionId());
        assertEquals(LoaderId.FABRIC, planned.plan().loader());
        assertEquals("0.16.10", planned.plan().loaderVersion());
        assertEquals(21, planned.plan().requiredJavaMajor(),
                "the loader's Java requirement must win when it is higher");
        assertTrue(planned.plan().files().stream()
                        .anyMatch(f -> f.relativePath().contains("fabric-loader-0.16.10.jar")),
                "the loader's libraries must be part of the plan");
        assertTrue(planned.plan().files().stream()
                        .anyMatch(f -> f.relativePath().equals("versions/fabric-loader-0.16.10-1.20.1/fabric-loader-0.16.10-1.20.1.jar")),
                "the client jar must land inside the modded version directory");
        assertFalse(planned.plan().files().stream()
                        .anyMatch(f -> f.relativePath().startsWith("versions/1.20.1/")),
                "mod loader plans must not install a duplicate standalone vanilla entry");
        assertEquals(1, planned.plan().steps().size(),
                "only one merged version JSON write step is emitted for a standalone mod-loader install");
        InstallPlan.WriteTextStep step = (InstallPlan.WriteTextStep) planned.plan().steps().get(0);
        assertEquals("versions/fabric-loader-0.16.10-1.20.1/fabric-loader-0.16.10-1.20.1.json",
                step.relativePath());
    }

    @Test
    @DisplayName("mod loader plans merge vanilla metadata into a self-contained profile and redirect {MINECRAFT_JAR}")
    void modLoaderMergesJsonAndRedirectsClientJar() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());
        String vanillaWithLogging = """
                {
                  "id": "1.20.1",
                  "type": "release",
                  "mainClass": "net.minecraft.client.main.Main",
                  "assets": "5",
                  "assetIndex": {"id": "5", "url": "https://example.invalid/5.json", "sha1": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "size": 10},
                  "downloads": {"client": {"url": "https://example.invalid/client.jar", "sha1": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "size": 20}},
                  "logging": {"client": {"argument": "-Dlog4j.configurationFile=${path}", "file": {"id": "client-1.12.xml"}}},
                  "arguments": {"game": ["--username", "${auth_player_name}"], "jvm": ["-cp", "${classpath}"]},
                  "libraries": [
                    {"name": "org.ow2.asm:asm:9.3"},
                    {"name": "com.google.guava:guava:31.1-jre"}
                  ]
                }
                """;
        String forgeProfile = """
                {
                  "id": "1.20.1-forge-47.4.0",
                  "inheritsFrom": "1.20.1",
                  "mainClass": "cpw.mods.bootstraplauncher.BootstrapLauncher",
                  "logging": {},
                  "arguments": {"game": ["--launchTarget", "forgeclient"], "jvm": ["-DignoreList=test"]},
                  "libraries": [
                    {"name": "org.ow2.asm:asm:9.7.1"}
                  ]
                }
                """;
        InstallPlan.ProcessorStep processor = new InstallPlan.ProcessorStep(
                "jarsplitter",
                "libraries/net/minecraftforge/jarsplitter/1.0/jarsplitter-1.0.jar",
                List.of(),
                List.of(new InstallPlan.ProcArg.GameFile("versions/1.20.1/1.20.1.jar")),
                List.of(),
                null);
        LoaderProvider.LoaderAddition addition = new LoaderProvider.LoaderAddition(
                List.of(),
                List.of(
                        new InstallPlan.WriteTextStep(
                                "versions/1.20.1-forge-47.4.0/1.20.1-forge-47.4.0.json",
                                forgeProfile,
                                Note.of("step.writeLoaderJson", "Forge")),
                        processor),
                17);

        var planned = planner.plan(GAME_DIR, "1.20.1", VersionJson.parse(vanillaWithLogging), vanillaWithLogging, null,
                LoaderId.FORGE, stubProvider("1.20.1-forge-47.4.0"), "47.4.0", addition);

        InstallPlan.WriteTextStep written = (InstallPlan.WriteTextStep) planned.plan().steps().get(0);
        var node = io.github.mcxz.app.metadata.MetadataMapper.mapper().readTree(written.content());
        assertEquals("1.20.1-forge-47.4.0", node.get("id").asText());
        assertEquals("1.20.1", node.get("clientVersion").asText());
        assertFalse(node.has("inheritsFrom"), "merged profile must not require a separate vanilla directory");
        assertEquals("cpw.mods.bootstraplauncher.BootstrapLauncher", node.get("mainClass").asText());
        assertTrue(node.get("logging").has("client"), "empty loader logging object must not clobber vanilla logging");
        assertEquals(4, node.get("arguments").get("game").size());
        assertEquals(3, node.get("arguments").get("jvm").size());
        assertEquals("org.ow2.asm:asm:9.7.1", node.get("libraries").get(0).get("name").asText());
        assertEquals("com.google.guava:guava:31.1-jre", node.get("libraries").get(1).get("name").asText());
        assertEquals(2, node.get("libraries").size(), "loader asm should supersede older vanilla asm");

        InstallPlan.ProcessorStep mappedProcessor = (InstallPlan.ProcessorStep) planned.plan().steps().get(1);
        assertEquals("versions/1.20.1-forge-47.4.0/1.20.1-forge-47.4.0.jar",
                ((InstallPlan.ProcArg.GameFile) mappedProcessor.arguments().get(0)).relativePath());
    }

    @Test
    @DisplayName("custom version name retargets vanilla json/jar and isolated loader mods")
    void customVersionNameRetargetsPlanOutputs() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());

        // Vanilla with custom name
        var vanillaCustom = planner.plan(GAME_DIR, "1.20.1", parseVanilla(), VANILLA_JSON, null,
                LoaderId.VANILLA, null, "", null, true, "my-vanilla-1.20.1");
        assertEquals("my-vanilla-1.20.1", vanillaCustom.plan().versionId());
        assertTrue(vanillaCustom.plan().files().stream()
                .anyMatch(f -> f.relativePath().equals("versions/my-vanilla-1.20.1/my-vanilla-1.20.1.jar")));
        InstallPlan.WriteTextStep vanillaWrite = (InstallPlan.WriteTextStep) vanillaCustom.plan().steps().get(0);
        assertEquals("versions/my-vanilla-1.20.1/my-vanilla-1.20.1.json", vanillaWrite.relativePath());
        var vanillaNode = io.github.mcxz.app.metadata.MetadataMapper.mapper().readTree(vanillaWrite.content());
        assertEquals("my-vanilla-1.20.1", vanillaNode.get("id").asText());
        assertEquals("1.20.1", vanillaNode.get("clientVersion").asText());

        // Fabric with custom name and isolated companion API mod
        String defaultId = "fabric-loader-0.16.10-1.20.1";
        ManagedFile apiMod = file("versions/" + defaultId + "/mods/fabric-api.jar",
                FileIntegrity.ofSha1(10, "a".repeat(40)), "https://example.invalid/fabric-api.jar");
        InstallPlan.WriteTextStep fabricWrite = new InstallPlan.WriteTextStep(
                "versions/" + defaultId + "/" + defaultId + ".json",
                "{\"id\":\"" + defaultId + "\",\"inheritsFrom\":\"1.20.1\",\"mainClass\":\"net.fabricmc.loader.impl.launch.knot.KnotClient\",\"libraries\":[]}",
                io.github.mcxz.app.domain.Note.of("step.writeLoaderJson", "Fabric"));
        var fabricCustom = planner.plan(GAME_DIR, "1.20.1", parseVanilla(), VANILLA_JSON, null,
                LoaderId.FABRIC, stubProvider(defaultId), "0.16.10",
                new LoaderProvider.LoaderAddition(
                        List.of(ManagedFile.produced("versions/" + defaultId + "/" + defaultId + ".json"), apiMod),
                        List.of(fabricWrite), 17),
                true, "1.20.1-custom-pack");

        assertEquals("1.20.1-custom-pack", fabricCustom.plan().versionId());
        assertTrue(fabricCustom.plan().files().stream()
                .anyMatch(f -> f.relativePath().equals("versions/1.20.1-custom-pack/1.20.1-custom-pack.jar")));
        assertTrue(fabricCustom.plan().files().stream()
                .anyMatch(f -> f.relativePath().equals("versions/1.20.1-custom-pack/mods/fabric-api.jar")));
        InstallPlan.WriteTextStep mergedWrite = (InstallPlan.WriteTextStep) fabricCustom.plan().steps().get(0);
        assertEquals("versions/1.20.1-custom-pack/1.20.1-custom-pack.json", mergedWrite.relativePath());
        var mergedNode = io.github.mcxz.app.metadata.MetadataMapper.mapper().readTree(mergedWrite.content());
        assertEquals("1.20.1-custom-pack", mergedNode.get("id").asText());
        assertEquals("1.20.1", mergedNode.get("clientVersion").asText());
    }

    @Test
    @DisplayName("a loader plan without provider additions is rejected rather than half-planned")
    void loaderPlanRequiresAddition() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());

        assertThrows(IllegalArgumentException.class,
                () -> planner.plan(GAME_DIR, "1.20.1", parseVanilla(), VANILLA_JSON, null,
                        LoaderId.FABRIC, stubProvider("x"), "0.16.10", null));
    }

    @Test
    @DisplayName("a loader that reuses the vanilla id is flagged so it cannot silently overwrite")
    void collidingVersionIdWarns() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());

        var planned = planner.plan(GAME_DIR, "1.20.1", parseVanilla(), VANILLA_JSON, null,
                LoaderId.FABRIC, stubProvider("1.20.1"), "0.16.10",
                LoaderProvider.LoaderAddition.empty());

        assertTrue(planned.warnings().stream().anyMatch(w -> "note.loader.sameVersionId".equals(w.messageKey())),
                planned.warnings().toString());
    }

    @Test
    @DisplayName("the higher Java requirement wins between vanilla and the loader")
    void requiredJavaTakesTheMaximum() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());

        // Vanilla needs 17, the loader only claims 8: 17 must survive.
        var planned = planner.plan(GAME_DIR, "1.20.1", parseVanilla(), VANILLA_JSON, null,
                LoaderId.FABRIC, stubProvider("fabric-x"), "1",
                new LoaderProvider.LoaderAddition(List.of(), List.of(), 8));

        assertEquals(17, planned.plan().requiredJavaMajor(),
                "a lower loader claim must not downgrade the vanilla requirement");
    }

    @Test
    @DisplayName("a verified claim beats an unverified one for the same path")
    void mergePrefersVerified() {
        String path = "libraries/x/y/1/y-1.jar";
        ManagedFile verified = file(path,
                FileIntegrity.ofSha1(10, "d".repeat(40)), "https://example.invalid/a.jar");
        ManagedFile unverified = file(path, FileIntegrity.UNKNOWN, "https://example.invalid/b.jar");

        assertEquals(verified, InstallPlanner.mergeFiles(List.of(unverified, verified)).get(0));
        assertEquals(verified, InstallPlanner.mergeFiles(List.of(verified, unverified)).get(0));
    }

    @Test
    @DisplayName("two different hashes for one path fail instead of guessing")
    void mergeRejectsConflictingHashes() {
        String path = "libraries/x/y/1/y-1.jar";
        ManagedFile first = file(path,
                FileIntegrity.ofSha1(10, "e".repeat(40)), "https://example.invalid/a.jar");
        ManagedFile second = file(path,
                FileIntegrity.ofSha1(10, "f".repeat(40)), "https://example.invalid/b.jar");

        assertThrows(IllegalStateException.class,
                () -> InstallPlanner.mergeFiles(List.of(first, second)));
    }

    @Test
    @DisplayName("size-only disagreement is tolerated but size-only agreement is not proof")
    void mergeSizeHandling() {
        String path = "libraries/x/y/1/y-1.jar";
        ManagedFile sha1 = new ManagedFile(path, FileIntegrity.ofSha1(10, "1".repeat(40)),
                URI.create("https://example.invalid/a.jar"), false);
        ManagedFile sha256 = new ManagedFile(path, FileIntegrity.ofSha256(10, "2".repeat(64)),
                URI.create("https://example.invalid/b.jar"), false);

        List<ManagedFile> merged = InstallPlanner.mergeFiles(List.of(sha1, sha256));

        assertEquals(1, merged.size());
        assertTrue(merged.get(0).integrity().hasAnyHash());
    }

    @Test
    @DisplayName("merging is case insensitive so a Windows path cannot appear twice")
    void mergeIsCaseInsensitive() {
        ManagedFile upper = file("Libraries/X/Y/1/Y-1.JAR", FileIntegrity.UNKNOWN, "https://a.invalid/1.jar");
        ManagedFile lower = file("libraries/x/y/1/y-1.jar", FileIntegrity.UNKNOWN, "https://a.invalid/2.jar");

        List<ManagedFile> merged = InstallPlanner.mergeFiles(List.of(upper, lower));

        assertEquals(1, merged.size());
    }

    @Test
    @DisplayName("a download-less entry loses to a downloadable one when neither is verified")
    void mergePrefersDownloadable() {
        String path = "libraries/x/y/1/y-1.jar";
        ManagedFile produced = new ManagedFile(path, FileIntegrity.UNKNOWN, null, false);
        ManagedFile downloadable = file(path, FileIntegrity.UNKNOWN, "https://example.invalid/a.jar");

        List<ManagedFile> merged = InstallPlanner.mergeFiles(List.of(produced, downloadable));

        assertEquals(1, merged.size());
        assertTrue(merged.get(0).isDownloadable());
    }

    @Test
    @DisplayName("the total download size only counts files that actually download")
    void totalBytesCountsDownloadsOnly() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());

        var planned = planner.plan(GAME_DIR, "1.20.1", parseVanilla(), VANILLA_JSON, null,
                LoaderId.VANILLA, null, null, null);

        // client.jar (20) + thing-1.0.jar (30) + asset index (10). The version JSON
        // is produced locally and must not be counted as a download.
        assertEquals(60, planned.plan().totalDownloadBytes());
        assertNotNull(planned.plan().gameDirectory());
        assertTrue(planned.plan().gameDirectory().isAbsolute());
    }

    @Test
    @DisplayName("the plan rejects a relative game directory before anything is downloaded")
    void relativeGameDirectoryRejected() throws Exception {
        InstallPlanner planner =
                new InstallPlanner(new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());

        assertThrows(IllegalArgumentException.class,
                () -> planner.plan(Path.of("relative/dir"), "1.20.1", parseVanilla(), VANILLA_JSON,
                        null, LoaderId.VANILLA, null, null, null));
    }

    @Test
    @DisplayName("a platform-specific library is planned only for the platform being planned")
    void platformFilteringAppliesToPlanning() throws Exception {
        String doc = """
                {
                  "id": "1.20.1",
                  "type": "release",
                  "mainClass": "a.B",
                  "libraries": [
                    {"name": "com.example:win:1.0",
                     "rules": [{"action": "allow", "os": {"name": "windows"}}],
                     "downloads": {"artifact": {
                       "path": "com/example/win/1.0/win-1.0.jar",
                       "url": "https://example.invalid/win.jar",
                       "sha1": "1111111111111111111111111111111111111111",
                       "size": 1}}},
                    {"name": "com.example:linux:1.0",
                     "rules": [{"action": "allow", "os": {"name": "linux"}}],
                     "downloads": {"artifact": {
                       "path": "com/example/linux/1.0/linux-1.0.jar",
                       "url": "https://example.invalid/linux.jar",
                       "sha1": "2222222222222222222222222222222222222222",
                       "size": 2}}}
                  ]
                }
                """;
        InstallPlanner windows = new InstallPlanner(
                new Rule.Platform("windows", "x86_64", "10"), Rule.FeatureSet.none());
        InstallPlanner linux = new InstallPlanner(
                new Rule.Platform("linux", "x86_64", "6.1"), Rule.FeatureSet.none());
        VersionJson json = VersionJson.parse(doc);

        var winPlan = windows.plan(GAME_DIR, "1.20.1", json, doc, null,
                LoaderId.VANILLA, null, null, null);
        var linuxPlan = linux.plan(GAME_DIR, "1.20.1", json, doc, null,
                LoaderId.VANILLA, null, null, null);

        assertTrue(winPlan.plan().files().stream().anyMatch(f -> f.relativePath().contains("/win/")));
        assertFalse(winPlan.plan().files().stream().anyMatch(f -> f.relativePath().contains("/linux/")));
        assertTrue(linuxPlan.plan().files().stream().anyMatch(f -> f.relativePath().contains("/linux/")));
        assertFalse(linuxPlan.plan().files().stream().anyMatch(f -> f.relativePath().contains("/win/")));
    }
}
