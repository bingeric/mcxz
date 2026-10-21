package io.github.mcxz.app.domain;

/**
 * Terminal and transitional states of a unit of work (a download task, a loader
 * install step, or a whole install run).
 *
 * <p>Legal transitions are documented, and checked, in
 * {@link #canTransitionTo(TaskState)}. In particular {@link #CANCELLED} and
 * {@link #SUCCEEDED} are terminal: an operation that reached them must never be
 * moved back to a running state.
 */
public enum TaskState {
    /** Known about, not yet scheduled. */
    PENDING,
    /** Accepted by a scheduler, waiting for a worker. */
    QUEUED,
    /** Actively executing. */
    RUNNING,
    /** A recoverable failure occurred; a retry has been or will be scheduled. */
    RETRYING,
    /** Finished successfully. Terminal. */
    SUCCEEDED,
    /** Finished unsuccessfully and will not be retried. Terminal. */
    FAILED,
    /** Stopped at the user's request. Terminal. */
    CANCELLED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }

    public boolean isSuccess() {
        return this == SUCCEEDED;
    }

    /**
     * Whether moving from this state to {@code next} is legal.
     *
     * <p>Self-transitions are always allowed so that progress reporting can
     * update a {@code RUNNING} task without a special case.
     */
    public boolean canTransitionTo(TaskState next) {
        if (next == null || next == this) {
            return true;
        }
        if (isTerminal()) {
            return false;
        }
        return switch (this) {
            case PENDING -> next == QUEUED || next == RUNNING || next == CANCELLED;
            case QUEUED -> next == RUNNING || next == CANCELLED;
            case RUNNING -> next == SUCCEEDED
                    || next == FAILED
                    || next == RETRYING
                    || next == CANCELLED;
            case RETRYING -> next == QUEUED || next == RUNNING || next == FAILED || next == CANCELLED;
            default -> false;
        };
    }
}
