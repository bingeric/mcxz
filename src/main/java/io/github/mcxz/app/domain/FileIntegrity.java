package io.github.mcxz.app.domain;

import java.util.Objects;

/**
 * An integrity claim about a file: expected size plus at least one hash.
 *
 * <p>Minecraft metadata publishes {@code size} and {@code sha1} for downloads;
 * some sources only give one or the other. A {@code null} size or blank hash
 * means "not published", not "skip verification" — {@link #hasAnyHash()} and
 * {@link #hasSize()} let callers decide what they are able to check. It is
 * always wrong to treat an absent claim as a passing check.
 *
 * @param size expected size in bytes, or -1 when unpublished
 * @param sha1 lowercase hex SHA-1, or empty when unpublished
 * @param sha256 lowercase hex SHA-256, or empty when unpublished
 */
public record FileIntegrity(long size, String sha1, String sha256, String sha512) {

    public static final FileIntegrity UNKNOWN = new FileIntegrity(-1, "", "", "");

    /** Backward-compatible constructor without SHA-512. */
    public FileIntegrity(long size, String sha1, String sha256) {
        this(size, sha1, sha256, "");
    }

    public FileIntegrity {
        Objects.requireNonNull(sha1, "sha1");
        Objects.requireNonNull(sha256, "sha256");
        sha512 = sha512 == null ? "" : sha512;
        if (size < -1) {
            throw new IllegalArgumentException("size must be >= -1, was " + size);
        }
        sha1 = sha1.trim().toLowerCase(java.util.Locale.ROOT);
        sha256 = sha256.trim().toLowerCase(java.util.Locale.ROOT);
        sha512 = sha512.trim().toLowerCase(java.util.Locale.ROOT);
        if (!sha1.isEmpty() && !sha1.matches("[0-9a-f]{40}")) {
            throw new IllegalArgumentException("sha1 must be 40 hex chars, was: " + sha1);
        }
        if (!sha256.isEmpty() && !sha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("sha256 must be 64 hex chars, was: " + sha256);
        }
        if (!sha512.isEmpty() && !sha512.matches("[0-9a-f]{128}")) {
            throw new IllegalArgumentException("sha512 must be 128 hex chars, was: " + sha512);
        }
    }

    public static FileIntegrity ofSha1(long size, String sha1) {
        return new FileIntegrity(size, sha1, "", "");
    }

    public static FileIntegrity ofSha256(long size, String sha256) {
        return new FileIntegrity(size, "", sha256, "");
    }

    public static FileIntegrity ofSha512(long size, String sha512) {
        return new FileIntegrity(size, "", "", sha512);
    }

    public static FileIntegrity ofSha1AndSha512(long size, String sha1, String sha512) {
        return new FileIntegrity(size, sha1 == null ? "" : sha1, "", sha512 == null ? "" : sha512);
    }

    public boolean hasSize() {
        return size >= 0;
    }

    public boolean hasAnyHash() {
        return !sha1.isEmpty() || !sha256.isEmpty() || !sha512.isEmpty();
    }

    /**
     * Whether this claim is strong enough to detect a corrupted download.
     *
     * <p>Size alone is not: truncated and swapped files of equal length would
     * pass. Verification code must refuse to report success on size alone.
     */
    public boolean isVerifiable() {
        return hasAnyHash();
    }
}
