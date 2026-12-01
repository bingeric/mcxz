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

    private static final int MAX_VERSION_ID_LENGTH = 128;
    private static final java.util.Set<String> WINDOWS_RESERVED_NAMES = java.util.Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    /**
     * Checks whether {@code versionId} is safe to use as a directory name under
     * {@code versions/} across Windows, macOS, and Linux.
     */
    public static boolean isValidVersionId(String versionId) {
        if (versionId == null) {
            return false;
        }
        String trimmed = versionId.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_VERSION_ID_LENGTH) {
            return false;
        }
        if (".".equals(trimmed) || "..".equals(trimmed) || trimmed.contains("..")) {
            return false;
        }
        if (trimmed.endsWith(".") || !trimmed.equals(versionId)) {
            // Trailing dots are silently stripped by Windows, and leading/trailing spaces
            // cause subtle path mismatches with launchers.
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch < 0x20 || ch == '<' || ch == '>' || ch == ':' || ch == '"'
                    || ch == '/' || ch == '\\' || ch == '|' || ch == '?' || ch == '*') {
                return false;
            }
        }
        String base = trimmed;
        int dot = base.indexOf('.');
        if (dot >= 0) {
            base = base.substring(0, dot);
        }
        return !WINDOWS_RESERVED_NAMES.contains(base.toUpperCase(java.util.Locale.ROOT));
    }

    /** Convenience for a single-segment name such as a version id. */
    public Path versionDirectory(String versionId) {
        Objects.requireNonNull(versionId, "versionId");
        if (!isValidVersionId(versionId)) {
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

    /**
     * Resolves the effective {@code .minecraft} root from a user-selected directory.
     *
     * <p>When {@code autoCreateDotMinecraft} is enabled, a parent folder such as
     * {@code D:\Games} automatically resolves to {@code D:\Games\.minecraft} unless
     * the folder is already named {@code .minecraft} or already looks like an
     * existing Minecraft game directory.
     */
    public static Path resolveTargetRoot(Path chosen, boolean autoCreateDotMinecraft) {
        if (chosen == null) {
            return null;
        }
        Path normalized = chosen.toAbsolutePath().normalize();
        if (!autoCreateDotMinecraft) {
            return normalized;
        }
        Path fileName = normalized.getFileName();
        if (fileName != null && ".minecraft".equalsIgnoreCase(fileName.toString())) {
            return normalized;
        }
        if (looksLikeMinecraftRoot(normalized)) {
            return normalized;
        }
        return normalized.resolve(".minecraft").normalize();
    }

    /**
     * Returns whether {@code dir} already resembles an initialized Minecraft
     * game directory.
     */
    public static boolean looksLikeMinecraftRoot(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return false;
        }
        if (Files.isDirectory(dir.resolve("versions"))
                || Files.isRegularFile(dir.resolve("launcher_profiles.json"))) {
            return true;
        }
        return Files.isDirectory(dir.resolve("assets"))
                && Files.isDirectory(dir.resolve("libraries"));
    }

    /**
     * Lists version IDs already installed under {@code versions/<id>/<id>.json},
     * sorted alphabetically.
     */
    public static java.util.List<String> listInstalledVersions(Path gameDirectory) {
        if (gameDirectory == null) {
            return java.util.List.of();
        }
        Path versionsDir = gameDirectory.resolve("versions");
        if (!Files.isDirectory(versionsDir)) {
            return java.util.List.of();
        }
        java.util.List<String> ids = new java.util.ArrayList<>();
        try (var entries = Files.list(versionsDir)) {
            entries.filter(Files::isDirectory).forEach(dir -> {
                Path name = dir.getFileName();
                if (name != null) {
                    String id = name.toString();
                    if (Files.isRegularFile(dir.resolve(id + ".json"))) {
                        ids.add(id);
                    }
                }
            });
        } catch (IOException ignored) {
            return java.util.List.of();
        }
        java.util.Collections.sort(ids);
        return java.util.List.copyOf(ids);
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
