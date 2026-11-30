package io.github.mcxz.app.domain;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The mutable state of one download, exposed through {@link Progress} snapshots.
 *
 * <p>Only the download layer mutates this; everyone else reads
 * {@link #snapshot()}. State transitions are validated against
 * {@link TaskState#canTransitionTo}, so a cancelled task can never be revived by
 * a late-arriving worker.
 */
public final class DownloadTask {

    private final ManagedFile file;
    private final AtomicReference<Progress> progress;

    public DownloadTask(String taskId, ManagedFile file) {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(file, "file");
        this.file = file;
        long plannedSize = file.integrity().hasSize() ? file.integrity().size() : -1L;
        this.progress = new AtomicReference<>(Progress.pending(taskId, plannedSize));
    }

    public String taskId() {
        return progress.get().taskId();
    }

    public ManagedFile file() {
        return file;
    }

    public Progress snapshot() {
        return progress.get();
    }

    public TaskState state() {
        return progress.get().state();
    }

    public boolean isTerminal() {
        return state().isTerminal();
    }

    /**
     * Attempts a state transition.
     *
     * @return {@code true} if the task is now in {@code next}
     * @throws IllegalStateException if the transition is not legal, which means
     *     a programming error in the caller rather than a runtime condition
     */
    public boolean transitionTo(TaskState next) {
        while (true) {
            Progress current = progress.get();
            if (current.state() == next) {
                return true;
            }
            if (!current.state().canTransitionTo(next)) {
                throw new IllegalStateException(
                        "illegal transition " + current.state() + " -> " + next
                                + " for task " + current.taskId());
            }
            Progress updated = current.withState(next);
            if (progress.compareAndSet(current, updated)) {
                return true;
            }
        }
    }

    /** Records bytes transferred. Ignored once the task is terminal. */
    public void reportBytes(long done, long total) {
        while (true) {
            Progress current = progress.get();
            if (current.state().isTerminal()) {
                return;
            }
            Progress updated = current.withBytes(done, total);
            if (progress.compareAndSet(current, updated)) {
                return;
            }
        }
    }

    public void reportAttempt(int attempt) {
        while (true) {
            Progress current = progress.get();
            Progress updated = current.withAttempt(attempt);
            if (progress.compareAndSet(current, updated)) {
                return;
            }
        }
    }

    public void reportError(AppError error) {
        while (true) {
            Progress current = progress.get();
            Progress updated = current.withError(error);
            if (progress.compareAndSet(current, updated)) {
                return;
            }
        }
    }
}
