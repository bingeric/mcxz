package io.github.mcxz.app.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the version id / path rules every layer depends on.
 *
 * <p>These are the rules that, when wrong, produce an install that looks fine but
 * is invisible to a launcher, so they are tested directly rather than only through
 * the layers that use them.
 */
class ManagedFileTest {

    @Test
    @DisplayName("a relative path with forward slashes is accepted")
    void acceptsRelativePath() {
        ManagedFile file = ManagedFile.produced("versions/1.21.4/1.21.4.json");
        assertEquals("versions/1.21.4/1.21.4.json", file.relativePath());
        assertEquals("1.21.4.json", file.fileName());
        assertFalse(file.isDownloadable());
    }

    @Test
    @DisplayName("absolute paths are rejected")
    void rejectsAbsolutePath() {
        assertThrows(IllegalArgumentException.class,
                () -> ManagedFile.produced("/etc/passwd"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedFile.produced("C:/Windows/system32"));
    }

    @Test
    @DisplayName("escaping the game directory is rejected")
    void rejectsTraversal() {
        assertThrows(IllegalArgumentException.class,
                () -> ManagedFile.produced("../outside.json"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedFile.produced("libraries/../../outside.json"));
        assertThrows(IllegalArgumentException.class,
                () -> ManagedFile.produced("./here.json"));
    }

    @Test
    @DisplayName("backslashes are rejected so paths are portable")
    void rejectsBackslashes() {
        assertThrows(IllegalArgumentException.class,
                () -> ManagedFile.produced("versions\\1.21.4\\1.21.4.json"));
    }

    @Test
    @DisplayName("deduplication keys are case insensitive")
    void deduplicationKeyIsLowerCase() {
        ManagedFile upper = ManagedFile.produced("Libraries/Foo.jar");
        ManagedFile lower = ManagedFile.produced("libraries/foo.jar");
        assertEquals(upper.deduplicationKey(), lower.deduplicationKey());
    }

    @Test
    @DisplayName("a downloadable file keeps its integrity claim")
    void downloadableKeepsIntegrity() {
        ManagedFile file = ManagedFile.downloadable(
                "libraries/com/example/a.jar", 1234, "0123456789abcdef0123456789abcdef01234567",
                java.net.URI.create("https://example.invalid/a.jar"));
        assertTrue(file.isDownloadable());
        assertEquals(1234, file.integrity().size());
        assertTrue(file.integrity().isVerifiable());
    }
}
