package io.github.mcxz.app.application;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadTask;
import io.github.mcxz.app.domain.TaskState;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The aggregate progress of one install, as shown in the UI.
 *
 * <p>A single install is not one task: it is a plan with hundreds of small
 * downloads plus a handful of post-processing steps. The UI needs one number to
 * draw a bar, so this type folds the per-file tasks into a byte-weighted total.
 *
 * <p>Bytes are used as the weight rather than file counts because a plan is
 * dominated by a few large files (the client jar, the asset objects) and file
 * counts would freeze the bar for minutes and then jump.
 *
 * <p>Instances are immutable snapshots published through an
 * {@link AtomicReference}; the UI polls {@code latest()} from the FX thread.
 */
public record InstallProgress(
        Phase phase,
        long bytesDone,
        long bytesTotal,
        int filesDone,
        int filesTotal,
        String currentFile,
        String currentStep,
        AppError error,
        long bytesPerSecond) {

    /** Backward-compatible constructor without transfer-speed telemetry. */
    public InstallProgress(
            Phase phase,
            long bytesDone,
            long bytesTotal,
            int filesDone,
            int filesTotal,
            String currentFile,
            String currentStep,
            AppError error) {
        this(phase, bytesDone, bytesTotal, filesDone, filesTotal, currentFile, currentStep, error, 0L);
    }

    /** What the installer is doing right now. */
    public enum Phase {
        /** Nothing has started yet. */
        IDLE("phase.idle"),
        /** Fetching version metadata and building the plan. */
        PLANNING("phase.planning"),
        /** Downloading files. */
        DOWNLOADING("phase.downloading"),
        /** Running loader post-processing steps. */
        POST_PROCESSING("phase.postProcessing"),
        /** Checking the result before declaring success. */
        VERIFYING("phase.verifying"),
        /** Everything finished successfully. */
        DONE("phase.done"),
        /** Stopped by the user. */
        CANCELLED("phase.cancelled"),
        /** Stopped by an error. */
        FAILED("phase.failed");

        private final String labelKey;

        Phase(String labelKey) {
            this.labelKey = labelKey;
        }

        /** Resource key of the phase name, resolved at display time. */
        public String labelKey() {
            return labelKey;
        }

        /** Phase name in the UI's current language. */
        public String label() {
            return io.github.mcxz.app.i18n.Messages.get(labelKey);
        }

        public boolean isTerminal() {
            return this == DONE || this == CANCELLED || this == FAILED;
        }
    }

    public InstallProgress {
        Objects.requireNonNull(phase, "phase");
        if (bytesDone < 0 || bytesTotal < 0) {
            throw new IllegalArgumentException("byte counters must be >= 0");
        }
        if (filesDone < 0 || filesTotal < 0) {
            throw new IllegalArgumentException("file counters must be >= 0");
        }
        currentFile = currentFile == null ? "" : currentFile;
        currentStep = currentStep == null ? "" : currentStep;
        if (bytesPerSecond < 0) {
            bytesPerSecond = 0L;
        }
    }

    public static InstallProgress idle() {
        return new InstallProgress(Phase.IDLE, 0, 0, 0, 0, "", "", null, 0L);
    }

    /** Fraction complete in {@code [0,1]}; 0 when the total is not known yet. */
    public double fraction() {
        double raw;
        if (bytesTotal <= 0) {
            // Before the plan is built there is nothing to weigh, so fall back to
            // file counts; a determinate bar is still better than a spinner once
            // the first files start completing.
            if (filesTotal <= 0) {
                return 0.0;
            }
            raw = Math.min(1.0, (double) filesDone / (double) filesTotal);
        } else {
            raw = Math.max(0.0, Math.min(1.0, (double) bytesDone / (double) bytesTotal));
        }
        // Never report 100% during DOWNLOADING while files are still in flight
        // (for instance when size-unknown files add bytes to the numerator).
        if (phase == Phase.DOWNLOADING && filesTotal > 0 && filesDone < filesTotal && raw >= 0.995) {
            return 0.99;
        }
        return raw;
    }

    /** A short human-readable line such as {@code "Downloading files 37%  1.2 GB / 3.4 GB"}. */
    public String summaryLine() {
        if (phase.isTerminal() && phase != Phase.DONE) {
            return phase.label();
        }
        String base;
        if (bytesTotal > 0) {
            base = io.github.mcxz.app.i18n.Messages.get(
                    "progress.summaryBytes",
                    phase.label(),
                    Math.round(fraction() * 100),
                    formatBytes(bytesDone),
                    formatBytes(bytesTotal));
        } else if (filesTotal > 0) {
            base = io.github.mcxz.app.i18n.Messages.get(
                    "progress.summaryFiles", phase.label(), filesDone, filesTotal);
        } else {
            return phase.label();
        }
        if (phase == Phase.DOWNLOADING && bytesPerSecond > 0) {
            long eta = estimatedRemainingSeconds();
            if (eta > 0) {
                return base + "  " + io.github.mcxz.app.i18n.Messages.get(
                        "progress.speedEta", formatSpeed(bytesPerSecond), formatDuration(eta));
            }
            return base + "  " + formatSpeed(bytesPerSecond);
        }
        return base;
    }

    /** Estimated seconds remaining at the current download rate, or {@code -1} when unavailable. */
    public long estimatedRemainingSeconds() {
        if (phase != Phase.DOWNLOADING || bytesPerSecond <= 0 || bytesTotal <= bytesDone) {
            return -1L;
        }
        long remaining = bytesTotal - bytesDone;
        return Math.max(1L, (remaining + bytesPerSecond - 1) / bytesPerSecond);
    }

    /** Formats a transfer rate such as {@code "12.4 MB/s"}. */
    public static String formatSpeed(long bytesPerSecond) {
        return formatBytes(Math.max(0L, bytesPerSecond)) + "/s";
    }

    /** Formats a duration in seconds as a compact string such as {@code "45s"} or {@code "2m 15s"}. */
    public static String formatDuration(long totalSeconds) {
        long seconds = Math.max(0L, totalSeconds);
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%dh %02dm", hours, minutes);
        }
        if (minutes > 0) {
            return String.format(Locale.ROOT, "%dm %02ds", minutes, secs);
        }
        return secs + "s";
    }

    /** Formats a byte count with a binary-prefix unit, e.g. {@code "1.2 GB"}. */
    public static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double value = bytes / 1024.0;
        int unit = 0;
        while (value >= 1024.0 && unit < units.length - 1) {
            value /= 1024.0;
            unit++;
        }
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit]);
    }

    public InstallProgress withPhase(Phase newPhase) {
        long speed = newPhase == Phase.DOWNLOADING ? bytesPerSecond : 0L;
        return new InstallProgress(newPhase, bytesDone, bytesTotal, filesDone, filesTotal,
                currentFile, currentStep, error, speed);
    }

    public InstallProgress withCurrentFile(String file) {
        return new InstallProgress(phase, bytesDone, bytesTotal, filesDone, filesTotal,
                file, currentStep, error, bytesPerSecond);
    }

    public InstallProgress withCurrentStep(String step) {
        return new InstallProgress(phase, bytesDone, bytesTotal, filesDone, filesTotal,
                currentFile, step, error, bytesPerSecond);
    }

    public InstallProgress withBytesPerSecond(long speed) {
        return new InstallProgress(phase, bytesDone, bytesTotal, filesDone, filesTotal,
                currentFile, currentStep, error, Math.max(0L, speed));
    }

    public InstallProgress withError(AppError failure) {
        return new InstallProgress(Phase.FAILED, bytesDone, bytesTotal, filesDone, filesTotal,
                currentFile, currentStep, failure, 0L);
    }

    /**
     * Recomputes the byte and file counters from the live download tasks.
     *
     * <p>A task whose total is unknown contributes its bytes to the numerator but
     * nothing to the denominator; that keeps the fraction monotone instead of
     * letting it jump backwards when a size-unknown file finishes.
     */
    public InstallProgress withTasks(Collection<DownloadTask> tasks) {
        long done = 0;
        long total = 0;
        int finished = 0;
        int counted = 0;
        for (DownloadTask task : tasks) {
            counted++;
            var snapshot = task.snapshot();
            long taskTotal = snapshot.bytesTotal();
            long taskDone = snapshot.bytesDone();
            if (taskTotal > 0) {
                total += taskTotal;
                // A terminal task counts as fully transferred even if the last
                // progress callback was dropped: otherwise a completed download
                // would leave the bar permanently short of 100%.
                done += task.state() == TaskState.SUCCEEDED
                        ? taskTotal
                        : Math.min(taskDone, taskTotal);
            } else {
                done += taskDone;
            }
            if (task.isTerminal()) {
                finished++;
            }
        }
        // Never let rounding produce 100% while files are still running.
        if (total > 0 && done > total && finished < counted) {
            done = total;
        }
        return new InstallProgress(phase, done, total, finished, counted,
                currentFile, currentStep, error, bytesPerSecond);
    }
}
