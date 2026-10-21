package io.github.mcxz.app.filesystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Resolves relative, {@code /}-separated paths from a plan against a game
 * directory, and refuses anything that would escape it.
 *
 * <p>All path construction in the installer goes through this class. Doing it
 * ad hoc is how installers end up writing outside the game directory when a
 * metadata file contains {@code ../../evil}.
 */
public final class GameDirectory {

    private final Path root;

    private GameDirectory(Path root) {
        this.root = root;
    }

    /**
     * Opens an existing directory as a game directory.
     *
     * @throws IOException if the path exists but is not a directory, or cannot
     *     be accessed
     */
    public static GameDirectory open(Path directory) throws IOException {
        Objects.requireNonNull(directory, "directory");
        Path absolute = directory.toAbsolutePath().normalize();
        if (Files.exists(absolute) && !Files.isDirectory(absolute)) {
            throw new IOException("not a directory: " + absolute);
        }
        return new GameDirectory(absolute);
    }

    public Path root() {
        return root;
    }

    /**
     * Resolves a plan-relative path.
     *
     * <p>Rejects absolute paths, drive-relative paths, and any path whose
     * normalised form escapes {@link #root()}.
     *
     * @throws IllegalArgumentException if the path would escape the game dir
     */
    public Path resolve(String relativePath) {
        Objects.requireNonNull(relativePath, "relativePath");
        if (relativePath.isBlank()) {
            throw new IllegalArgumentException("relativePath must not be blank");
        }
        if (relativePath.startsWith("/") || relativePath.startsWith("\\")) {
            throw new IllegalArgumentException("absolute path rejected: " + relativePath);
        }
        if (relativePath.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("drive-qualified path rejected: " + relativePath);
        }
        String native_ = relativePath.replace('/', java.io.File.separatorChar);
        Path resolved = root.resolve(native_).normalize();
        if (!resolved.startsWith(root)) {
            // Do not include the resolved path in the message: it leaks the
            // absolute game directory into logs and UI.
            throw new IllegalArgumentException(
                    "path escapes the game directory: " + relativePath);
        }
        return resolved;
    }

    /** Convenience for a single-segment name such as a version id. */
    public Path versionDirectory(String versionId) {
        Objects.requireNonNull(versionId, "versionId");
        if (versionId.contains("/") || versionId.contains("\\")
                || versionId.contains("..") || versionId.isBlank()) {
            throw new IllegalArgumentException("invalid version id: " + versionId);
        }
        return resolve("versions/" + versionId);
    }

    public Path versionJson(String versionId) {
        return versionDirectory(versionId).resolve(versionId + ".json");
    }

    public Path versionJar(String versionId) {
        return versionDirectory(versionId).resolve(versionId + ".jar");
    }

    public Path librariesDirectory() {
        return resolve("libraries");
    }

    public Path assetsDirectory() {
        return resolve("assets");
    }

    @Override
    public String toString() {
        return "GameDirectory[" + root + "]";
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof GameDirectory g && g.root.equals(root);
    }

    @Override
    public int hashCode() {
        return root.hashCode();
    }
}
