package io.github.mcxz.app.domain;

import java.util.Objects;

/**
 * An immutable snapshot of one unit of work's progress.
 *
 * <p>Immutable on purpose: progress is published from worker threads and read by
 * the UI thread, so it must never be mutated in place after publication.
 *
 * @param taskId identifier of the task this snapshot belongs to
 * @param state current state
 * @param bytesDone bytes transferred so far
 * @param bytesTotal expected total, or -1 when unknown
 * @param attempt 1-based attempt counter
 * @param error the failure that caused {@link TaskState#FAILED} or
 *     {@link TaskState#RETRYING}, else {@code null}
 */
public record Progress(
        String taskId,
        TaskState state,
        long bytesDone,
        long bytesTotal,
        int attempt,
        AppError error) {

    public Progress {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(state, "state");
        if (bytesDone < 0) {
            throw new IllegalArgumentException("bytesDone must be >= 0");
        }
        if (bytesTotal < -1) {
            throw new IllegalArgumentException("bytesTotal must be >= -1");
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be >= 1");
        }
    }

    public static Progress pending(String taskId) {
        return pending(taskId, -1L);
    }

    public static Progress pending(String taskId, long bytesTotal) {
        long normalizedTotal = bytesTotal > 0 ? bytesTotal : -1L;
        return new Progress(taskId, TaskState.PENDING, 0, normalizedTotal, 1, null);
    }

    /** Fraction complete in {@code [0,1]}, or 0 when the total is unknown. */
    public double fraction() {
        if (bytesTotal <= 0) {
            return 0.0;
        }
        double f = (double) bytesDone / (double) bytesTotal;
        return Math.max(0.0, Math.min(1.0, f));
    }

    public Progress withState(TaskState newState) {
        return new Progress(taskId, newState, bytesDone, bytesTotal, attempt, error);
    }

    public Progress withBytes(long done, long total) {
        return new Progress(taskId, state, done, total, attempt, error);
    }

    public Progress withAttempt(int newAttempt) {
        return new Progress(taskId, state, bytesDone, bytesTotal, newAttempt, error);
    }

    public Progress withError(AppError newError) {
        return new Progress(taskId, state, bytesDone, bytesTotal, attempt, newError);
    }
}
