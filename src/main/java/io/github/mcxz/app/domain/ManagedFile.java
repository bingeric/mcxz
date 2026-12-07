package io.github.mcxz.app.domain;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A file that must exist in the target game directory after installation.
 *
 * <p>Paths are always <em>relative</em> to the game directory and always use
 * {@code /} as the separator, because that is what the Minecraft launcher
 * metadata uses on every platform. Converting to a native path happens once,
 * in the filesystem layer. Using a native separator here would make install
 * plans non-portable and would break launching on a different OS.
 *
 * @param relativePath target path relative to the game directory, using {@code /}
 * @param integrity expected size/hashes; {@link FileIntegrity#UNKNOWN} if none
 * @param urlToDownload where to fetch it from, or {@code null} if the file is
 *     produced locally (e.g. written by a loader installer)
 * @param executable whether the file must be marked executable once installed
 */
public record ManagedFile(
        String relativePath,
        FileIntegrity integrity,
        URI urlToDownload,
        boolean executable,
        List<URI> fallbackUrls) {

    /** Backward-compatible constructor with no extra fallback URLs. */
    public ManagedFile(
            String relativePath,
            FileIntegrity integrity,
            URI urlToDownload,
            boolean executable) {
        this(relativePath, integrity, urlToDownload, executable, List.of());
    }

    public ManagedFile {
        Objects.requireNonNull(relativePath, "relativePath");
        Objects.requireNonNull(integrity, "integrity");
        fallbackUrls = fallbackUrls == null ? List.of() : List.copyOf(fallbackUrls);
        if (relativePath.isBlank()) {
            throw new IllegalArgumentException("relativePath must not be blank");
        }
        if (relativePath.startsWith("/") || relativePath.startsWith("\\")) {
            throw new IllegalArgumentException("relativePath must be relative: " + relativePath);
        }
        if (relativePath.contains("\\")) {
            throw new IllegalArgumentException(
                    "relativePath must use '/' separators (got '\\'): " + relativePath);
        }
        // Reject traversal before it ever reaches the filesystem layer. The check
        // runs over every segment, not only when the path contains "..", because
        // "./x" and "x/./y" normalise to a different path than the caller wrote
        // and would break de-duplication.
        for (String segment : relativePath.split("/")) {
            if (segment.equals("..") || segment.equals(".")) {
                throw new IllegalArgumentException(
                        "relativePath must not contain '.' or '..' segments: " + relativePath);
            }
            if (segment.isEmpty()) {
                throw new IllegalArgumentException(
                        "relativePath must not contain empty segments: " + relativePath);
            }
        }
        if (relativePath.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("relativePath must not be absolute: " + relativePath);
        }
    }

    /** Convenience factory for a downloadable file with a SHA-1 claim. */
    public static ManagedFile downloadable(String relativePath, long size, String sha1, URI url) {
        return new ManagedFile(relativePath, FileIntegrity.ofSha1(size, sha1), url, false);
    }

    /** Convenience factory for a file produced locally by an installer step. */
    public static ManagedFile produced(String relativePath) {
        return new ManagedFile(relativePath, FileIntegrity.UNKNOWN, null, false);
    }

    public boolean isDownloadable() {
        return urlToDownload != null;
    }

    public String fileName() {
        int slash = relativePath.lastIndexOf('/');
        return slash < 0 ? relativePath : relativePath.substring(slash + 1);
    }

    /**
     * Case-insensitive comparison key.
     *
     * <p>Used for de-duplication only. On case-insensitive filesystems
     * {@code libraries/A.jar} and {@code libraries/a.jar} are the same file, so
     * two plan entries that differ only by case would race each other writing
     * the same target. De-duplication keys off this; the on-disk path keeps the
     * original casing.
     */
    public String deduplicationKey() {
        return relativePath.toLowerCase(Locale.ROOT);
    }
}
