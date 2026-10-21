package io.github.mcxz.app.domain;

/**
 * Stable, user-facing error categories.
 *
 * <p>Each type carries whether it is worth retrying and whether the user can do
 * something about it, because the UI needs both to decide between "retry",
 * "change source", and "fix your directory". New types require a doc update:
 * see {@code docs/ERROR_HANDLING_AND_LOGGING.md}.
 */
public enum ErrorType {
    /** The target directory is missing, not writable, or not a directory. */
    INVALID_TARGET_DIRECTORY(false, true),
    /** The target directory already contains a conflicting install. */
    TARGET_CONFLICT(false, true),
    /** No network route to any usable source. */
    NETWORK_UNREACHABLE(true, false),
    /** A source answered with an unexpected HTTP status. */
    HTTP_ERROR(true, false),
    /** The request exceeded its timeout. */
    TIMEOUT(true, false),
    /** A downloaded file failed size or hash verification. */
    CHECKSUM_MISMATCH(true, false),
    /** Metadata (manifest / version JSON / loader metadata) could not be parsed. */
    METADATA_INVALID(false, false),
    /** The requested version or loader does not exist. */
    NOT_FOUND(false, true),
    /** The requested loader does not support the requested Minecraft version. */
    INCOMPATIBLE_VERSION(false, true),
    /** The loader's own installer exited non-zero or produced no output. */
    LOADER_INSTALL_FAILED(false, false),
    /** A needed Java runtime is absent or too old. */
    JAVA_RUNTIME_UNSUPPORTED(false, true),
    /** The operation was cancelled by the user. */
    CANCELLED(false, false),
    /** A local file could not be written, moved, or deleted. */
    LOCAL_IO_ERROR(true, true),
    /** Post-install verification found the result incomplete. */
    VERIFICATION_FAILED(false, false),
    /** An error we did not anticipate; always a bug worth reporting. */
    INTERNAL_ERROR(false, false);

    private final boolean retryable;
    private final boolean userActionable;

    ErrorType(boolean retryable, boolean userActionable) {
        this.retryable = retryable;
        this.userActionable = userActionable;
    }

    /** Whether an identical retry has a reasonable chance of succeeding. */
    public boolean isRetryable() {
        return retryable;
    }

    /** Whether the user can fix this by changing an input (path, version, source). */
    public boolean isUserActionable() {
        return userActionable;
    }
}
