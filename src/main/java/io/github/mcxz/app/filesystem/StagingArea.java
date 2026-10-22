package io.github.mcxz.app.filesystem;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
 */
public final class StagingArea {

    /** Directory name used inside the game directory. Kept out of launcher scans. */
    public static final String STAGING_DIR_NAME = ".mcxz-staging";

    private final Path directory;

    private StagingArea(Path directory) {
        this.directory = directory;
    }

    /**
     * Creates the staging directory under a game directory.
     *
     * @throws IOException if the directory cannot be created
     */
    public static StagingArea create(Path gameDirectory) throws IOException {
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Path staging = gameDirectory.resolve(STAGING_DIR_NAME);
        Files.createDirectories(staging);
        return new StagingArea(staging);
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
        String safeName = Integer.toHexString(relativePath.hashCode()) + "-" + sanitize(relativePath);
        Path temp = directory.resolve(safeName);
        Files.createDirectories(temp.getParent());
        return temp;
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

    public static String sha1(Path file) throws IOException {
        return hexDigest(file, "SHA-1");
    }

    public static String sha256(Path file) throws IOException {
        return hexDigest(file, "SHA-256");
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

    /** Best-effort cleanup of the staging directory. Never throws. */
    public void cleanup() {
        try {
            if (!Files.exists(directory)) {
                return;
            }
            try (var stream = Files.walk(directory)) {
                stream.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                        // A leftover temp file is harmless; the next run overwrites it.
                    }
                });
            }
        } catch (IOException ignored) {
            // Same rationale: staging leftovers never affect a committed install.
        }
    }

    /**
     * Wraps an IO failure as a domain error.
     *
     * @param what a short description such as {@code "write libraries/foo.jar"}
     */
    public static AppError ioError(String what, IOException cause) {
        return new AppError(
                ErrorType.LOCAL_IO_ERROR,
                "无法" + what + "：磁盘写入失败或文件被占用",
                cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                cause);
    }
}
