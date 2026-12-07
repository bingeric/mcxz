package io.github.mcxz.app.filesystem;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Content-addressed staging area.
 *
 * <p>Downloads never write directly into the game directory. They land in
 * {@code <gameDir>/.mcxz-staging/}, are verified there, and only then are moved
 * into place. A crash therefore leaves a half-written temp file, never a
 * half-written game file.
 *
 * <p>One staging area owns its game directory exclusively. Two installs running
 * against the same directory at the same time share nothing but the temp folder
 * name, so each one's {@link #cleanup()} deletes the other's in-flight files. On
 * Windows the delete usually fails with a sharing violation, but a temp file that
 * has not been opened yet disappears silently and the download then fails while
 * verifying a file it just finished writing. Since there is no meaningful way to
 * interleave two installs of a game directory, the second one is refused up front
 * instead of being allowed to corrupt the first.
 */
public final class StagingArea {

    /** Directory name used inside the game directory. Kept out of launcher scans. */
    public static final String STAGING_DIR_NAME = ".mcxz-staging";

    /**
     * Lock file marking that an install owns the game directory.
     *
     * <p>Deliberately outside the staging directory: cleanup deletes that whole
     * tree, and a lock file cannot be deleted while it is held.
     */
    public static final String LOCK_FILE_NAME = ".mcxz-install.lock";

    private final Path directory;
    private final Path lockFile;
    private final FileChannel lockChannel;
    private final FileLock lock;

    private StagingArea(Path directory, Path lockFile, FileChannel lockChannel, FileLock lock) {
        this.directory = directory;
        this.lockFile = lockFile;
        this.lockChannel = lockChannel;
        this.lock = lock;
    }

    /**
     * Creates the staging directory under a game directory and locks it.
     *
     * @throws InstallBusyException if another install already owns this directory
     * @throws IOException if the directory cannot be created
     */
    public static StagingArea create(Path gameDirectory) throws IOException {
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Path staging = gameDirectory.resolve(STAGING_DIR_NAME);
        Files.createDirectories(staging);

        Path lockFile = gameDirectory.resolve(LOCK_FILE_NAME);
        FileChannel channel = FileChannel.open(lockFile,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock acquired;
        try {
            acquired = channel.tryLock();
        } catch (OverlappingFileLockException e) {
            // Same JVM: the file lock table already knows this path. Reported as
            // busy rather than as an IO failure, because that is what it means.
            closeQuietly(channel);
            throw new InstallBusyException(gameDirectory);
        } catch (IOException e) {
            closeQuietly(channel);
            throw e;
        }
        if (acquired == null) {
            closeQuietly(channel);
            throw new InstallBusyException(gameDirectory);
        }
        return new StagingArea(staging, lockFile, channel, acquired);
    }

    private static void closeQuietly(FileChannel channel) {
        try {
            channel.close();
        } catch (IOException ignored) {
            // Nothing useful to do; the failure we are reporting is more precise.
        }
    }

    /**
     * Thrown when another install already owns the target game directory.
     *
     * <p>A dedicated type so the caller can report "another install is running"
     * instead of a generic disk error: the cause is not the disk, and retrying
     * immediately will fail the same way.
     */
    public static final class InstallBusyException extends IOException {

        private static final long serialVersionUID = 1L;

        InstallBusyException(Path gameDirectory) {
            super(io.github.mcxz.app.i18n.Messages.english("err.io.busy", gameDirectory));
        }
    }

    public Path directory() {
        return directory;
    }

    /**
     * A temp path for a given relative target path.
     *
     * <p>Uses a deterministic name derived from the target so that two concurrent
     * tasks targeting the same file do not collide yet retries reuse the same
     * slot.
     */
    public Path tempFileFor(String relativePath) throws IOException {
        Objects.requireNonNull(relativePath, "relativePath");
        String safeName = shortHash(relativePath) + "-" + sanitize(relativePath);
        Path temp = directory.resolve(safeName);
        Files.createDirectories(temp.getParent());
        return temp;
    }

    private static String shortHash(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the JDK but missing", e);
        }
    }

    private static String sanitize(String relativePath) {
        int slash = relativePath.lastIndexOf('/');
        String name = slash < 0 ? relativePath : relativePath.substring(slash + 1);
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /**
     * Verifies {@code file} against the expected SHA-1.
     *
     * @return {@code true} only when a hash was published and matched. A missing
     *     hash is <em>not</em> a pass.
     */
    public static boolean verifySha1(Path file, String expectedSha1) throws IOException {
        if (expectedSha1 == null || expectedSha1.isBlank()) {
            return false;
        }
        return expectedSha1.equalsIgnoreCase(sha1(file));
    }

    /**
     * Verifies {@code file} against the expected SHA-256.
     *
     * @return {@code true} only when a hash was published and matched
     */
    public static boolean verifySha256(Path file, String expectedSha256) throws IOException {
        if (expectedSha256 == null || expectedSha256.isBlank()) {
            return false;
        }
        return expectedSha256.equalsIgnoreCase(sha256(file));
    }

    /**
     * Verifies {@code file} against the expected SHA-512.
     *
     * @return {@code true} only when a hash was published and matched
     */
    public static boolean verifySha512(Path file, String expectedSha512) throws IOException {
        if (expectedSha512 == null || expectedSha512.isBlank()) {
            return false;
        }
        return expectedSha512.equalsIgnoreCase(sha512(file));
    }

    public static String sha1(Path file) throws IOException {
        return hexDigest(file, "SHA-1");
    }

    public static String sha256(Path file) throws IOException {
        return hexDigest(file, "SHA-256");
    }

    public static String sha512(Path file) throws IOException {
        return hexDigest(file, "SHA-512");
    }

    private static String hexDigest(Path file, String algorithm) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(algorithm + " is required by the JDK but missing", e);
        }
        byte[] buffer = new byte[64 * 1024];
        try (InputStream in = Files.newInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * Moves a verified temp file into place, creating parent directories.
     *
     * <p>Replaces an existing target atomically where the filesystem supports it;
     * otherwise falls back to a non-atomic replace, which is still safe because
     * the content was verified before the move.
     */
    public static void commit(Path tempFile, Path target) throws IOException {
        Objects.requireNonNull(tempFile, "tempFile");
        Objects.requireNonNull(target, "target");
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try {
            Files.move(tempFile, target,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Best-effort cleanup of the staging directory.
     *
     * <p>Releases the directory lock as well: an install that has finished must
     * not keep the next one out. Never throws.
     */
    public void cleanup() {
        try {
            if (Files.exists(directory)) {
                try (var stream = Files.walk(directory)) {
                    stream.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                            // A leftover temp file is harmless; the next run overwrites it.
                        }
                    });
                }
            }
        } catch (IOException ignored) {
            // Same rationale: staging leftovers never affect a committed install.
        } finally {
            releaseLock();
        }
    }

    private void releaseLock() {
        try {
            if (lock != null && lock.isValid()) {
                lock.release();
            }
        } catch (IOException ignored) {
            // Closing the channel below drops the lock anyway.
        }
        closeQuietly(lockChannel);
        // Best effort: on Windows the file cannot be removed while any handle is
        // still open, but a stale empty lock file is harmless - it holds no lock.
        try {
            Files.deleteIfExists(lockFile);
        } catch (IOException ignored) {
            // Keeping the file is fine; the OS-level lock is what matters.
        }
    }

    /**
     * Wraps an IO failure as a domain error.
     *
     * @param whatKey the message key naming the operation, e.g. {@code err.io.write}
     * @param whatArg the argument for that key, usually a file name
     */
    public static AppError ioError(String whatKey, Object whatArg, IOException cause) {
        return new AppError(
                ErrorType.LOCAL_IO_ERROR,
                whatKey,
                java.util.List.of(whatArg),
                cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                cause);
    }

    /**
     * The create-temp-directory variant, which has no file name to report.
     *
     * <p>Kept as a separate method so no call site has to invent a placeholder
     * argument just to satisfy a pattern.
     */
    public static AppError ioError(String whatKey, IOException cause) {
        return new AppError(
                ErrorType.LOCAL_IO_ERROR,
                whatKey,
                cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                cause);
    }
}
