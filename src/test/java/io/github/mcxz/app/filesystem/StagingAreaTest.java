package io.github.mcxz.app.filesystem;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link StagingArea}.
 *
 * <p>Downloads land in the staging area precisely so that a crash cannot leave a
 * half-written game file, and so that nothing reaches the game directory without a
 * passing hash. Two regressions matter most here: treating a missing hash as a
 * passing check, and leaving the temp file behind after a commit (which silently
 * doubles disk use and confuses the next run's "is it already there?" logic).
 */
class StagingAreaTest {

    /** SHA-1 of the bytes {@code "abc"}. */
    private static final String ABC_SHA1 = "a9993e364706816aba3e25717850c26c9cd0d89d";

    /** SHA-256 of the bytes {@code "abc"}. */
    private static final String ABC_SHA256 =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @TempDir
    Path gameDirectory;

    @Test
    @DisplayName("create() puts the staging directory inside the game directory")
    void createMakesTheStagingDirectory() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);

        assertAll(
                () -> assertEquals(gameDirectory.resolve(StagingArea.STAGING_DIR_NAME),
                        staging.directory(),
                        "staging must live at <gameDir>/.mcxz-staging"),
                () -> assertTrue(Files.isDirectory(staging.directory()),
                        "create() must actually create the directory"),
                () -> assertEquals(".mcxz-staging", StagingArea.STAGING_DIR_NAME,
                        "the directory name is part of the on-disk contract"),
                () -> assertTrue(staging.directory().startsWith(gameDirectory),
                        "a download must never be staged outside the game directory"));
    }

    @Test
    @DisplayName("a second install cannot claim a directory that is already installing")
    void createRefusesASecondOwner() throws IOException {
        StagingArea first = StagingArea.create(gameDirectory);
        StagingArea second = null;
        try {
            StagingArea.InstallBusyException busy = assertThrows(
                    StagingArea.InstallBusyException.class,
                    () -> StagingArea.create(gameDirectory),
                    "two installs sharing one directory delete each other's temp files");

            assertAll(
                    () -> assertTrue(busy.getMessage().contains(gameDirectory.toString()),
                            "the error must name the directory: " + busy.getMessage()),
                    () -> assertTrue(Files.isDirectory(first.directory()),
                            "the running install keeps its staging directory"));

            // Releasing the first owner must let the next one in.
            first.cleanup();
            second = StagingArea.create(gameDirectory);
            assertTrue(Files.isDirectory(second.directory()),
                    "after cleanup a new install must be able to start");
        } finally {
            first.cleanup();
            if (second != null) {
                second.cleanup();
            }
        }
    }

    @Test
    @DisplayName("cleanup() releases the directory lock and removes the lock file")
    void cleanupReleasesTheLock() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);
        Path lockFile = gameDirectory.resolve(StagingArea.LOCK_FILE_NAME);

        staging.cleanup();

        assertAll(
                () -> assertFalse(Files.exists(lockFile),
                        "a finished install must not leave the lock file behind"),
                () -> assertDoesNotThrow(() -> StagingArea.create(gameDirectory).cleanup(),
                        "the next install must be able to claim the directory"));
    }

    @Test
    @DisplayName("tempFileFor() is unique per target path and never contains a separator")
    void tempFileNamesAreDistinctAndFlat() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);

        Path first = staging.tempFileFor("libraries/com/example/a.jar");
        Path second = staging.tempFileFor("libraries/com/example/b.jar");
        Path third = staging.tempFileFor("versions/1.21.4/1.21.4.json");

        String firstName = first.getFileName().toString();
        assertAll(
                () -> assertFalse(first.equals(second),
                        "two targets must not share a temp file"),
                () -> assertFalse(first.equals(third),
                        "a different directory must not share a temp file"),
                () -> assertEquals(staging.directory(), first.getParent(),
                        "temp files must be directly inside the staging directory"),
                () -> assertFalse(firstName.contains("/"),
                        "a temp name must not contain '/': " + firstName),
                () -> assertFalse(firstName.contains("\\"),
                        "a temp name must not contain '\\': " + firstName),
                () -> assertFalse(second.getFileName().toString().contains("/"),
                        "the second temp name must be flat too"));
    }

    @Test
    @DisplayName("tempFileFor() is stable for the same target so a retry reuses one slot")
    void tempFileNameIsStable() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);

        assertEquals(staging.tempFileFor("libraries/a.jar"),
                staging.tempFileFor("libraries/a.jar"));
    }

    @Test
    @DisplayName("verifySha1 accepts the right hash and rejects the wrong one")
    void verifySha1() throws IOException {
        Path file = write("abc");

        assertAll(
                () -> assertTrue(StagingArea.verifySha1(file, ABC_SHA1),
                        "the published hash of the content must verify"),
                () -> assertTrue(StagingArea.verifySha1(file, ABC_SHA1.toUpperCase()),
                        "hex case must not matter: metadata casing is not guaranteed"),
                () -> assertFalse(StagingArea.verifySha1(file,
                                "1111111111111111111111111111111111111111"),
                        "a different hash must not verify"));
    }

    @Test
    @DisplayName("verifySha256 accepts the right hash and rejects the wrong one")
    void verifySha256() throws IOException {
        Path file = write("abc");

        assertAll(
                () -> assertTrue(StagingArea.verifySha256(file, ABC_SHA256),
                        "the published sha256 of the content must verify"),
                () -> assertTrue(StagingArea.verifySha256(file, ABC_SHA256.toUpperCase()),
                        "hex case must not matter"),
                () -> assertFalse(StagingArea.verifySha256(file,
                                "0000000000000000000000000000000000000000000000000000000000000000"),
                        "a different hash must not verify"));
    }

    @Test
    @DisplayName("an empty expected hash is never a pass")
    void emptyHashNeverVerifies() throws IOException {
        Path file = write("abc");

        assertAll(
                () -> assertFalse(StagingArea.verifySha1(file, ""),
                        "an unpublished sha1 must not count as verified"),
                () -> assertFalse(StagingArea.verifySha1(file, "   "),
                        "a blank sha1 must not count as verified"),
                () -> assertFalse(StagingArea.verifySha1(file, null),
                        "a null sha1 must not count as verified"),
                () -> assertFalse(StagingArea.verifySha256(file, ""),
                        "an unpublished sha256 must not count as verified"),
                () -> assertFalse(StagingArea.verifySha256(file, null),
                        "a null sha256 must not count as verified"));
    }

    @Test
    @DisplayName("sha1() and sha256() produce the documented digests for known bytes")
    void digestsMatchKnownVectors() throws IOException {
        Path file = write("abc");

        assertAll(
                () -> assertEquals(ABC_SHA1, StagingArea.sha1(file)),
                () -> assertEquals(ABC_SHA256, StagingArea.sha256(file)));
    }

    @Test
    @DisplayName("sha1() of an empty file matches the empty-input digest")
    void digestOfEmptyFile() throws IOException {
        Path file = gameDirectory.resolve("empty.bin");
        Files.createFile(file);

        assertAll(
                () -> assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709",
                        StagingArea.sha1(file), "the empty-input digest must not be special-cased"),
                () -> assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                        StagingArea.sha256(file)));
    }

    @Test
    @DisplayName("hashing a missing file throws instead of returning a hash of nothing")
    void hashingMissingFileThrows() {
        assertThrows(NoSuchFileException.class,
                () -> StagingArea.sha1(gameDirectory.resolve("absent.bin")));
    }

    @Test
    @DisplayName("commit() moves the temp file into place and removes it from staging")
    void commitMovesTheFile() throws IOException {
        Path source = write("verified body");
        Path target = gameDirectory.resolve("libraries/com/example/a.jar");

        StagingArea.commit(source, target);

        assertAll(
                () -> assertEquals("verified body", Files.readString(target),
                        "the target must receive the staged content"),
                () -> assertFalse(Files.exists(source),
                        "the temp file must be gone after the move, not copied"),
                () -> assertTrue(Files.isDirectory(target.getParent()),
                        "commit must create missing parent directories"));
    }

    @Test
    @DisplayName("commit() replaces an existing target file")
    void commitReplacesExistingTarget() throws IOException {
        Path target = gameDirectory.resolve("versions/1.21.4/1.21.4.json");
        Files.createDirectories(target.getParent());
        Files.writeString(target, "old content");
        Path source = write("new content");

        StagingArea.commit(source, target);

        assertAll(
                () -> assertEquals("new content", Files.readString(target),
                        "re-running an install must overwrite a stale file"),
                () -> assertFalse(Files.exists(source), "the temp file must be consumed"));
    }

    @Test
    @DisplayName("cleanup() removes the staging directory and its leftovers")
    void cleanupRemovesTheStagingDirectory() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);
        Path partial = staging.tempFileFor("libraries/partial.bin");
        Files.writeString(partial, "half a download");

        staging.cleanup();

        assertAll(
                () -> assertFalse(Files.exists(staging.directory()),
                        "cleanup must remove the staging directory tree"),
                () -> assertFalse(Files.exists(partial), "leftover temp files must be deleted"),
                () -> assertTrue(Files.exists(gameDirectory),
                        "cleanup must not touch the game directory itself"));
    }

    @Test
    @DisplayName("cleanup() on an already-clean directory does not throw")
    void cleanupIsIdempotent() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);

        staging.cleanup();
        staging.cleanup();

        assertFalse(Files.exists(staging.directory()));
    }

    @Test
    @DisplayName("ioError wraps an IO failure as a user-actionable LOCAL_IO_ERROR")
    void ioErrorIsALocalIoError() {
        IOException cause = new IOException("disk full");

        AppError error = StagingArea.ioError("err.io.write", "libraries/a.jar", cause);

        assertAll(
                () -> assertEquals(ErrorType.LOCAL_IO_ERROR, error.type(),
                        "a failed write is a local IO error, not a network one"),
                () -> assertTrue(error.describe().contains("libraries/a.jar"),
                        "the message must name the failed operation: " + error.describe()),
                () -> assertTrue(error.detail().contains("IOException"),
                        "the detail must carry the exception type: " + error.detail()),
                () -> assertTrue(error.detail().contains("disk full"),
                        "the detail must carry the cause message: " + error.detail()),
                () -> assertEquals(cause, error.cause(), "the cause must be preserved for logging"),
                () -> assertTrue(error.isUserActionable(),
                        "the user can free disk space or close the file holding it"));
    }

    @Test
    @DisplayName("tempFileFor() sanitises a target name that contains shell/path characters")
    void tempFileNameIsSanitised() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);

        Path temp = staging.tempFileFor("libraries/a b:c?.jar");
        String name = temp.getFileName().toString();

        assertAll(
                () -> assertFalse(name.contains(" "), "spaces must be replaced: " + name),
                () -> assertFalse(name.contains(":"), "a colon must be replaced: " + name),
                () -> assertFalse(name.contains("?"), "a '?' must be replaced: " + name),
                () -> assertEquals(staging.directory(), temp.getParent(),
                        "sanitising must not move the file out of staging"));
    }

    @Test
    @DisplayName("two different targets in the same directory still get different temp files")
    void sameFileNameDifferentDirectoriesDoNotCollide() throws IOException {
        StagingArea staging = StagingArea.create(gameDirectory);
        List<Path> temps = List.of(
                staging.tempFileFor("libraries/com/a/lib.jar"),
                staging.tempFileFor("libraries/com/b/lib.jar"));

        assertFalse(temps.get(0).equals(temps.get(1)),
                "same file name in different directories must not share one temp slot: "
                        + temps);
    }

    private Path write(String content) throws IOException {
        Path file = gameDirectory.resolve("content-" + content.hashCode() + ".bin");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }
}
