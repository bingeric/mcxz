package io.github.mcxz.app.metadata;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for Maven coordinate parsing, which every loader depends on. */
class MavenCoordinatesTest {

    @Test
    @DisplayName("group:artifact:version is parsed")
    void plainCoordinate() {
        var coordinate = MavenCoordinates.parse("net.minecraftforge:installertools:1.4.1");
        assertEquals("net.minecraftforge", coordinate.groupId());
        assertEquals("installertools", coordinate.artifactId());
        assertEquals("1.4.1", coordinate.version());
        assertEquals("", coordinate.classifier());
        assertEquals("jar", coordinate.extension());
        assertEquals("net/minecraftforge/installertools/1.4.1/installertools-1.4.1.jar",
                coordinate.mavenPath());
        assertEquals("installertools-1.4.1.jar", coordinate.fileName());
    }

    @Test
    @DisplayName("a classifier is preserved")
    void coordinateWithClassifier() {
        var coordinate = MavenCoordinates.parse(
                "net.minecraftforge:ForgeAutoRenamingTool:0.1.22:all");
        assertEquals("all", coordinate.classifier());
        assertEquals(
                "net/minecraftforge/ForgeAutoRenamingTool/0.1.22/"
                        + "ForgeAutoRenamingTool-0.1.22-all.jar",
                coordinate.mavenPath());
    }

    @Test
    @DisplayName("an extension overrides the default jar")
    void coordinateWithExtension() {
        var coordinate = MavenCoordinates.parse(
                "de.oceanlabs.mcp:mcp_config:1.20.1-20230612.114412:mappings@txt");
        assertEquals("mappings", coordinate.classifier());
        assertEquals("txt", coordinate.extension());
        assertTrue(coordinate.mavenPath().endsWith("mcp_config-1.20.1-20230612.114412-mappings.txt"));
    }

    @Test
    @DisplayName("no classifier but an extension parses")
    void extensionWithoutClassifier() {
        var coordinate = MavenCoordinates.parse("net.neoforged:neoform:1.21.1-20240808.144430@zip");
        assertEquals("", coordinate.classifier());
        assertEquals("zip", coordinate.extension());
        assertTrue(coordinate.mavenPath().endsWith("neoform-1.21.1-20240808.144430.zip"));
    }

    @Test
    @DisplayName("the version is required")
    void versionIsRequired() {
        assertThrows(IllegalArgumentException.class, () -> MavenCoordinates.parse("g:a"));
        assertThrows(IllegalArgumentException.class, () -> MavenCoordinates.parse("single"));
        assertThrows(IllegalArgumentException.class, () -> MavenCoordinates.parse(""));
        assertThrows(IllegalArgumentException.class, () -> MavenCoordinates.parse(null));
    }

    @Test
    @DisplayName("artifact urls are built relative to a maven root")
    void artifactUrl() {
        var coordinate = MavenCoordinates.parse("org.ow2.asm:asm:9.7.1");
        assertEquals(
                "https://maven.creeperhost.net/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar",
                MavenCoordinates.artifactUrl("https://maven.creeperhost.net/", coordinate));
        // A root without a trailing slash must not produce a double slash.
        assertEquals(
                "https://maven.creeperhost.net/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar",
                MavenCoordinates.artifactUrl("https://maven.creeperhost.net", coordinate));
    }

    @Test
    @DisplayName("coordinates round-trip through render")
    void renderRoundTrip() {
        var coordinate = MavenCoordinates.parse(
                "net.minecraftforge:jarsplitter:1.1.4:all@jar");
        assertEquals("net.minecraftforge:jarsplitter:1.1.4:all",
                MavenCoordinates.render(coordinate));
    }

    @Test
    @DisplayName("sidecar hashes are read defensively")
    void sidecarHash() {
        String hash = "0123456789abcdef0123456789abcdef01234567";
        assertEquals(hash, io.github.mcxz.app.loader.LoaderSupport.parseSidecarSha1(hash));
        assertEquals(hash,
                io.github.mcxz.app.loader.LoaderSupport.parseSidecarSha1(hash + "  asm-9.7.1.jar"));
        // Anything that is not a sha1 must become "unknown", never a bogus hash.
        assertEquals("", io.github.mcxz.app.loader.LoaderSupport.parseSidecarSha1(""));
        assertEquals("", io.github.mcxz.app.loader.LoaderSupport.parseSidecarSha1("Not Found"));
        assertEquals("",
                io.github.mcxz.app.loader.LoaderSupport.parseSidecarSha1("<html>404</html>"));
    }

    @Test
    @DisplayName("sidecar url appends the suffix to the artifact path")
    void sidecarUrl() {
        var url = java.net.URI.create(
                "https://maven.creeperhost.net/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar");
        assertEquals(
                "https://maven.creeperhost.net/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar.sha1",
                io.github.mcxz.app.loader.LoaderSupport.sidecarSha1Url(url).toString());
    }

    @Test
    @DisplayName("a library path is resolved under the libraries directory")
    void libraryFile() {
        var coordinate = MavenCoordinates.parse("org.ow2.asm:asm:9.7.1");
        var file = io.github.mcxz.app.loader.LoaderSupport.libraryFile(
                coordinate, "https://maven.creeperhost.net/",
                io.github.mcxz.app.domain.FileIntegrity.UNKNOWN);
        assertEquals("libraries/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar", file.relativePath());
        assertTrue(file.isDownloadable());
        assertFalse(file.integrity().isVerifiable());
    }

    @Test
    @DisplayName("the vanilla library kind is used for maven jars")
    void libraryKind() {
        assertEquals(io.github.mcxz.app.domain.ResourceKind.LIBRARY,
                io.github.mcxz.app.loader.vanilla.VanillaFileCollector.libraryKind());
    }
}
