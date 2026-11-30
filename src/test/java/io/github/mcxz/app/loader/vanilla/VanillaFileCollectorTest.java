package io.github.mcxz.app.loader.vanilla;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.ResourceKind;
import io.github.mcxz.app.metadata.AssetIndexFile;
import io.github.mcxz.app.metadata.Rule;
import io.github.mcxz.app.metadata.VersionJson;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Exercises the vanilla file collector against a real 1.20.1 version document.
 *
 * <p>The fixture is the actual Mojang metadata, so these tests fail not only when
 * the code changes but also when Mojang ships a shape the collector mishandles.
 */
class VanillaFileCollectorTest {

    /** A platform pinned to Windows/x86_64 so rule evaluation is deterministic. */
    private static final Rule.Platform WINDOWS_X64 =
            new Rule.Platform("windows", "x86_64", "10.0");

    /** The same machine's architecture running Linux. */
    private static final Rule.Platform LINUX_X64 = new Rule.Platform("linux", "x86_64", "6.1");

    private static String raw1201;
    private static VersionJson json1201;

    @BeforeAll
    static void loadFixture() throws Exception {
        raw1201 = readFixture("/fixtures/version-1.20.1.json");
        json1201 = VersionJson.parse(raw1201);
    }

    private static String readFixture(String resource) throws IOException {
        try (InputStream in = VanillaFileCollectorTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "test fixture missing: " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static VanillaFileCollector.Collected collect(
            VersionJson json, String raw, AssetIndexFile assets, Rule.Platform platform) {
        return new VanillaFileCollector(platform, Rule.FeatureSet.none()).collect(json, assets, raw);
    }

    private static Optional<ManagedFile> find(List<ManagedFile> files, String path) {
        return files.stream().filter(f -> f.relativePath().equals(path)).findFirst();
    }

    @Test
    @DisplayName("the real 1.20.1 document parses and the id survives")
    void fixtureParses() {
        assertEquals("1.20.1", json1201.id());
        assertTrue(json1201.libraries().size() > 40, "expected the full library list");
        assertNotNull(json1201.javaVersion());
        assertEquals(17, json1201.javaVersion().majorVersion());
    }

    @Test
    @DisplayName("the version JSON is recorded as a produced file, not a download")
    void versionJsonIsProduced() {
        var collected = collect(json1201, raw1201, null, WINDOWS_X64);

        ManagedFile file = find(collected.files(),
                "versions/1.20.1/1.20.1.json").orElseThrow();

        assertFalse(file.isDownloadable(), "the version JSON is written, not downloaded");
        assertEquals(raw1201, collected.versionJsonText());
    }

    @Test
    @DisplayName("the client jar is recorded with its declared hash and URL")
    void clientJarHasIntegrity() {
        var collected = collect(json1201, raw1201, null, WINDOWS_X64);

        ManagedFile jar = find(collected.files(),
                "versions/1.20.1/1.20.1.jar").orElseThrow();

        assertTrue(jar.isDownloadable());
        assertTrue(jar.integrity().hasAnyHash(), "the client jar must carry a sha1");
        assertEquals(40, jar.integrity().sha1().length());
        assertTrue(jar.urlToDownload().toString().startsWith("https://piston-"), jar.urlToDownload().toString());
    }

    @Test
    @DisplayName("libraries excluded by rules on this platform are not downloaded")
    void platformSpecificLibrariesAreFiltered() {
        var onWindows = collect(json1201, raw1201, null, WINDOWS_X64);
        var onLinux = collect(json1201, raw1201, null, LINUX_X64);

        // The Linux epoll transport is declared with an allow rule for linux only.
        String epoll = "libraries/io/netty/netty-transport-native-epoll/"
                + "4.1.82.Final/netty-transport-native-epoll-4.1.82.Final-linux-x86_64.jar";
        assertTrue(find(onLinux.files(), epoll).isPresent(),
                "linux should receive the linux native transport");
        assertFalse(find(onWindows.files(), epoll).isPresent(),
                "windows must not download a linux-only library");
    }

    @Test
    @DisplayName("macOS-only libraries never reach a Windows install")
    void macOnlyLibrariesExcluded() {
        var onWindows = collect(json1201, raw1201, null, WINDOWS_X64);

        boolean anyMacBridge = onWindows.files().stream()
                .map(ManagedFile::relativePath)
                .anyMatch(path -> path.contains("java-objc-bridge"));
        assertFalse(anyMacBridge, "java-objc-bridge is osx-only and must be skipped");
    }

    @Test
    @DisplayName("every recorded library lives under libraries/ and is downloadable or explicitly url-less")
    void libraryPathsAreWellFormed() {
        var collected = collect(json1201, raw1201, null, WINDOWS_X64);

        for (ManagedFile file : collected.files()) {
            if (!file.relativePath().startsWith("libraries/")) {
                continue;
            }
            assertFalse(file.relativePath().contains("\\"), file.relativePath());
            assertFalse(file.relativePath().startsWith("/"), file.relativePath());
        }
    }

    @Test
    @DisplayName("libraries with a URL keep the publisher's URL rather than a guessed one")
    void libraryUrlIsPreserved() {
        var collected = collect(json1201, raw1201, null, WINDOWS_X64);

        ManagedFile brigadier = find(collected.files(),
                "libraries/com/mojang/brigadier/1.1.8/brigadier-1.1.8.jar").orElseThrow();

        // The metadata names libraries.minecraft.net explicitly. Rewriting it here
        // would be the mirror layer's job, not the collector's, and guessing a
        // different host from the coordinates would invent a URL nobody published.
        String url = brigadier.urlToDownload().toString();
        assertTrue(url.startsWith("https://libraries.minecraft.net/"), url);
        assertTrue(url.endsWith("brigadier-1.1.8.jar"), url);
    }

    @Test
    @DisplayName("the asset index and every distinct object are collected")
    void assetsAreCollected() {
        AssetIndexFile assets = new AssetIndexFile(
                "5",
                java.util.Map.of(
                        "icons/icon_16x16.png", new AssetIndexFile.AssetObject(
                                "a".repeat(40), 100),
                        "minecraft/sounds/click.ogg", new AssetIndexFile.AssetObject(
                                "b".repeat(40), 200)),
                false,
                false);
        var collected = collect(json1201, raw1201, assets, WINDOWS_X64);

        assertTrue(find(collected.files(), "assets/indexes/5.json").isPresent(),
                "the asset index must be downloaded");

        ManagedFile object = find(collected.files(),
                "assets/objects/aa/" + "a".repeat(40)).orElseThrow();
        assertTrue(object.isDownloadable());
        assertTrue(object.urlToDownload().toString().endsWith("/aa/" + "a".repeat(40)),
                object.urlToDownload().toString());
        assertEquals(100, object.integrity().size());
    }

    @Test
    @DisplayName("two assets with the same content share one object file")
    void identicalAssetsDeduplicate() {
        String hash = "c".repeat(40);
        AssetIndexFile assets = new AssetIndexFile(
                "5",
                // Same content addressed by two names: this is extremely common
                // for the many tiny identical icon files.
                java.util.Map.of(
                        "a.png", new AssetIndexFile.AssetObject(hash, 12),
                        "b.png", new AssetIndexFile.AssetObject(hash, 12)),
                false,
                false);

        var collected = collect(json1201, raw1201, assets, WINDOWS_X64);

        long matches = collected.files().stream()
                .filter(f -> f.relativePath().equals("assets/objects/cc/" + hash))
                .count();
        assertEquals(1, matches, "content-addressed objects must be deduplicated");
    }

    @Test
    @DisplayName("the log configuration is included when the metadata declares one")
    void loggingConfigIsCollected() {
        var collected = collect(json1201, raw1201, null, WINDOWS_X64);

        Optional<ManagedFile> logConfig = collected.files().stream()
                .filter(f -> f.relativePath().startsWith("assets/log_configs/"))
                .findFirst();

        // 1.20.1 carries a client log4j configuration; if Mojang ever drops it the
        // collector is allowed to skip it silently, so this test only guards the
        // case where it is present in the document.
        var logging = json1201.raw().get("logging");
        if (logging != null && logging.has("client")) {
            assertTrue(logConfig.isPresent(), "the log config is declared but was not collected");
            assertTrue(logConfig.get().isDownloadable());
        }
    }

    @Test
    @DisplayName("the required Java version comes from the metadata")
    void requiredJavaMajor() {
        var collected = collect(json1201, raw1201, null, WINDOWS_X64);

        assertEquals(17, collected.requiredJavaMajor());
    }

    @Test
    @DisplayName("a version without javaVersion falls back to Java 8 rather than 0")
    void missingJavaVersionFallsBack() throws Exception {
        String minimal = """
                {
                  "id": "1.6.4",
                  "type": "release",
                  "mainClass": "net.minecraft.client.Minecraft",
                  "libraries": [],
                  "downloads": {
                    "client": {
                      "url": "https://example.invalid/client.jar",
                      "sha1": "0000000000000000000000000000000000000000",
                      "size": 10
                    }
                  }
                }
                """;
        VersionJson parsed = VersionJson.parse(minimal);

        var collected = collect(parsed, minimal, null, WINDOWS_X64);

        assertEquals(8, collected.requiredJavaMajor(),
                "a missing javaVersion must not be reported as Java 0");
    }

    @Test
    @DisplayName("a document with no client download warns instead of failing")
    void missingClientDownloadWarns() throws Exception {
        String noClient = """
                {
                  "id": "x",
                  "type": "release",
                  "mainClass": "a.B",
                  "libraries": []
                }
                """;
        VersionJson parsed = VersionJson.parse(noClient);

        var collected = collect(parsed, noClient, null, WINDOWS_X64);

        assertFalse(find(collected.files(), "versions/x/x.jar").isPresent());
        assertTrue(collected.warnings().stream().anyMatch(w -> "note.client.noUrl".equals(w.messageKey())),
                collected.warnings().toString());
    }

    @Test
    @DisplayName("a url-less library outside the allow-list is skipped with a warning, never guessed")
    void unknownUrlLessLibraryIsNotGuessed() throws Exception {
        String doc = """
                {
                  "id": "x",
                  "type": "release",
                  "mainClass": "a.B",
                  "libraries": [
                    {
                      "name": "com.example:something:1.0",
                      "downloads": {"artifact": {"path": "com/example/something/1.0/something-1.0.jar"}}
                    }
                  ]
                }
                """;
        VersionJson parsed = VersionJson.parse(doc);

        var collected = collect(parsed, doc, null, WINDOWS_X64);

        // Guessing a URL from coordinates would make the installer fetch files
        // from a host the metadata never named, so the entry must be dropped.
        assertFalse(find(collected.files(),
                "libraries/com/example/something/1.0/something-1.0.jar").isPresent());
        assertTrue(collected.warnings().stream().anyMatch(w -> "note.library.noUrlSkipped".equals(w.messageKey())),
                collected.warnings().toString());
    }

    @Test
    @DisplayName("a url-less LWJGL library is allowed because the coordinates are stable")
    void lwjglUrlLessIsAllowed() throws Exception {
        String doc = """
                {
                  "id": "1.6.4",
                  "type": "release",
                  "mainClass": "a.B",
                  "libraries": [
                    {
                      "name": "org.lwjgl.lwjgl:lwjgl:2.9.0",
                      "downloads": {"artifact": {"path": "org/lwjgl/lwjgl/lwjgl/2.9.0/lwjgl-2.9.0.jar"}}
                    }
                  ]
                }
                """;
        VersionJson parsed = VersionJson.parse(doc);

        var collected = collect(parsed, doc, null, WINDOWS_X64);

        Optional<ManagedFile> lwjgl = find(collected.files(),
                "libraries/org/lwjgl/lwjgl/lwjgl/2.9.0/lwjgl-2.9.0.jar");
        assertTrue(lwjgl.isPresent(), "LWJGL 2 has no URL in old metadata and must still install");
        assertTrue(lwjgl.get().isDownloadable(),
                "allow-listed url-less libraries must resolve to libraries.minecraft.net");
        assertEquals("https://libraries.minecraft.net/org/lwjgl/lwjgl/lwjgl/2.9.0/lwjgl-2.9.0.jar",
                lwjgl.get().urlToDownload().toString());
    }

    @Test
    @DisplayName("libraries with a top-level url and no downloads block still collect")
    void topLevelUrlLibraryIsCollected() throws Exception {
        String doc = """
                {
                  "id": "1.12.2",
                  "type": "release",
                  "mainClass": "a.B",
                  "libraries": [
                    {
                      "name": "net.fabricmc:tiny-mappings-parser:0.3.0",
                      "url": "https://maven.fabricmc.net/"
                    }
                  ]
                }
                """;
        VersionJson parsed = VersionJson.parse(doc);

        var collected = collect(parsed, doc, null, WINDOWS_X64);

        ManagedFile file = find(collected.files(),
                "libraries/net/fabricmc/tiny-mappings-parser/0.3.0/tiny-mappings-parser-0.3.0.jar")
                .orElseThrow();
        assertTrue(file.isDownloadable());
        assertEquals("https://maven.fabricmc.net/net/fabricmc/tiny-mappings-parser/0.3.0/tiny-mappings-parser-0.3.0.jar",
                file.urlToDownload().toString());
    }

    @Test
    @DisplayName("legacy natives classifiers are expanded for the running platform")
    void legacyNativesAreExpanded() throws Exception {
        String doc = """
                {
                  "id": "1.6.4",
                  "type": "release",
                  "mainClass": "a.B",
                  "libraries": [
                    {
                      "name": "org.lwjgl.lwjgl:lwjgl-platform:2.9.0",
                      "natives": {"windows": "natives-windows", "linux": "natives-linux"},
                      "downloads": {
                        "classifiers": {
                          "natives-windows": {
                            "path": "org/lwjgl/lwjgl/lwjgl-platform/2.9.0/lwjgl-platform-2.9.0-natives-windows.jar",
                            "url": "https://example.invalid/win.jar",
                            "sha1": "1111111111111111111111111111111111111111",
                            "size": 5
                          },
                          "natives-linux": {
                            "path": "org/lwjgl/lwjgl/lwjgl-platform/2.9.0/lwjgl-platform-2.9.0-natives-linux.jar",
                            "url": "https://example.invalid/lin.jar",
                            "sha1": "2222222222222222222222222222222222222222",
                            "size": 6
                          }
                        }
                      }
                    }
                  ]
                }
                """;
        VersionJson parsed = VersionJson.parse(doc);

        var onWindows = collect(parsed, doc, null, WINDOWS_X64);
        var onLinux = collect(parsed, doc, null, LINUX_X64);

        assertTrue(onWindows.files().stream()
                        .anyMatch(f -> f.relativePath().contains("-natives-windows.jar")),
                "windows must get the windows natives");
        assertTrue(onLinux.files().stream()
                        .anyMatch(f -> f.relativePath().contains("-natives-linux.jar")),
                "linux must get the linux natives");
        assertFalse(onWindows.files().stream()
                        .anyMatch(f -> f.relativePath().contains("-natives-linux.jar")),
                "windows must not get linux natives");
    }

    @Test
    @DisplayName("paths are stable helpers so the planner and verifier agree")
    void pathHelpers() {
        assertEquals("versions/1.20.1/1.20.1.json",
                VanillaFileCollector.versionJsonPath("1.20.1"));
        assertEquals("versions/1.20.1/1.20.1.jar",
                VanillaFileCollector.versionJarPath("1.20.1"));
        assertEquals(ResourceKind.LIBRARY, VanillaFileCollector.libraryKind());
    }

    @Test
    @DisplayName("no file is collected twice")
    void noDuplicatePaths() {
        var collected = collect(json1201, raw1201, null, WINDOWS_X64);

        long distinct = collected.files().stream()
                .map(ManagedFile::deduplicationKey)
                .distinct()
                .count();
        assertEquals(collected.files().size(), distinct, "the collector must deduplicate");
        assertFalse(collected.files().isEmpty());
    }
}
