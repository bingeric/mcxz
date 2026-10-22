package io.github.mcxz.app.filesystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link GameDirectory}.
 *
 * <p>This class is the only barrier between install-plan metadata and the user's
 * filesystem. A metadata file is attacker-influenced input (a mirror, a loader
 * manifest, a shared modpack), so a traversal bug here writes outside the chosen
 * game directory. Each test below pins down one shape of malicious or accidental
 * path that must be refused, plus the error-message rule that keeps the user's
 * home directory out of logs and UI.
 */
class GameDirectoryTest {

    @TempDir
    Path root;

    private GameDirectory game;

    @BeforeEach
    void setUp() throws IOException {
        game = GameDirectory.open(root);
    }

    @Test
    @DisplayName("a relative directory path is accepted and made absolute against the cwd")
    void opensRelativePath() throws IOException {
        // Deliberately a path that does not exist: open() may only refuse a path
        // that exists and is not a directory, because the installer creates the
        // game directory itself.
        Path relative = Path.of("mcxz-relative-game-dir");

        GameDirectory opened = GameDirectory.open(relative);

        assertAll(
                () -> assertTrue(opened.root().isAbsolute(),
                        "root must be absolute so later resolutions do not depend on the cwd"),
                () -> assertEquals(relative.toAbsolutePath().normalize(), opened.root(),
                        "a relative path must resolve against the process directory"),
                () -> assertEquals("mcxz-relative-game-dir",
                        opened.root().getFileName().toString(),
                        "only the last segment may change when the path is made absolute"));
    }

    @Test
    @DisplayName("'.' and '..' segments in an absolute path are normalised away")
    void openNormalisesTheRoot() throws IOException {
        Path redundant = root.resolve("a").resolve("..");

        GameDirectory opened = GameDirectory.open(redundant);

        assertEquals(root.toAbsolutePath().normalize(), opened.root(),
                "the stored root must be normalised, otherwise resolve() containment checks "
                        + "compare against an unnormalised prefix");
    }

    @Test
    @DisplayName("open rejects a path that exists but is a regular file")
    void openRejectsAFile() throws IOException {
        Path file = Files.writeString(root.resolve("not-a-dir.txt"), "x");

        IOException failure = assertThrows(IOException.class, () -> GameDirectory.open(file));

        assertTrue(failure.getMessage().contains("not a directory"),
                "the message must say what is wrong, was: " + failure.getMessage());
    }

    @Test
    @DisplayName("a nested relative path is joined onto the root")
    void resolvesNestedPath() {
        Path resolved = game.resolve("libraries/com/example/a.jar");

        assertEquals(root.resolve("libraries").resolve("com").resolve("example").resolve("a.jar"),
                resolved);
    }

    @Test
    @DisplayName("a leading '/' is refused instead of being treated as root-relative")
    void rejectsUnixAbsolutePath() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.resolve("/etc/passwd"),
                        "an absolute unix path must be rejected"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.resolve("\\Windows\\system32"),
                        "a backslash-rooted path must be rejected too"));
    }

    @Test
    @DisplayName("a drive-qualified path is refused so a plan cannot escape the drive layout")
    void rejectsDriveQualifiedPath() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.resolve("C:/Windows/System32/drivers/etc/hosts"),
                        "a drive-letter path must be rejected"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.resolve("d:relative"),
                        "a drive-relative path must be rejected as well"));
    }

    @Test
    @DisplayName("'..' segments that escape the root are refused")
    void rejectsTraversal() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.resolve("../outside.txt"),
                        "a plain parent escape must be rejected"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.resolve("libraries/../../outside.txt"),
                        "a traversal hidden mid-path must be rejected"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.resolve("a/b/../../.."),
                        "traversal reaching above the root by one level must be rejected"));
    }

    @Test
    @DisplayName("'..' that stays inside the root is allowed and normalised")
    void allowsTraversalThatStaysInside() {
        // This is legitimate: a plan may express "a/lib/a.jar" as "a/b/../lib/a.jar".
        Path resolved = game.resolve("libraries/com/../com/a.jar");

        assertEquals(root.resolve("libraries").resolve("com").resolve("a.jar"), resolved);
    }

    @Test
    @DisplayName("a blank relative path is refused")
    void rejectsBlankPath() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> game.resolve("")),
                () -> assertThrows(IllegalArgumentException.class, () -> game.resolve("   ")));
    }

    @Test
    @DisplayName("version paths have the exact shape the launcher expects")
    void versionPathsHaveTheExpectedShape() {
        Path versionDirectory = game.versionDirectory("1.21.4");

        assertAll(
                () -> assertEquals(root.resolve("versions").resolve("1.21.4"), versionDirectory),
                () -> assertEquals(root.resolve("versions/1.21.4/1.21.4.json"),
                        game.versionJson("1.21.4"),
                        "the launcher looks for versions/<id>/<id>.json"),
                () -> assertEquals(root.resolve("versions/1.21.4/1.21.4.jar"),
                        game.versionJar("1.21.4"),
                        "the client jar must sit next to the version json"));
    }

    @Test
    @DisplayName("a version id containing separators or dots is refused")
    void rejectsMalformedVersionId() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.versionDirectory("../escape"), "traversal in a version id"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.versionDirectory("a/b"), "a slash is not part of a version id"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.versionDirectory("1.21.4/../../x"), "embedded traversal"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.versionDirectory(""), "an empty version id"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> game.versionDirectory(" "), "a blank version id"));
    }

    @Test
    @DisplayName("library and asset directories are the standard launcher locations")
    void libraryAndAssetDirectories() {
        assertAll(
                () -> assertEquals(root.resolve("libraries"), game.librariesDirectory()),
                () -> assertEquals(root.resolve("assets"), game.assetsDirectory()));
    }

    @Test
    @DisplayName("rejection messages do not leak the absolute game directory")
    void errorMessagesDoNotLeakTheAbsoluteRoot() {
        // Messages reach logs and the UI. Printing the resolved path would expose the
        // user's home directory, so the message may only echo the offending input.
        IllegalArgumentException escaped = assertThrows(IllegalArgumentException.class,
                () -> game.resolve("libraries/../../outside.txt"));

        assertAll(
                () -> assertFalse(escaped.getMessage().contains(root.toString()),
                        "the message must not contain the absolute root: "
                                + escaped.getMessage()),
                () -> assertTrue(escaped.getMessage().contains("libraries/../../outside.txt"),
                        "the message must still name the offending path for diagnosis: "
                                + escaped.getMessage()),
                () -> assertFalse(escaped.getMessage().contains("..\\..\\"),
                        "the message must not contain a resolved native path"));
    }

    @Test
    @DisplayName("two handles on the same directory compare equal")
    void equalityFollowsTheRoot() throws IOException {
        assertAll(
                () -> assertEquals(game, GameDirectory.open(root)),
                () -> assertEquals(game.hashCode(), GameDirectory.open(root).hashCode()),
                () -> assertFalse(game.equals(GameDirectory.open(root.resolve("sub-that-is-missing"))),
                        "different roots must not compare equal"));
    }
}
