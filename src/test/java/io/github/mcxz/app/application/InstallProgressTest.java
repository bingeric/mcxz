package io.github.mcxz.app.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadTask;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.TaskState;
import io.github.mcxz.app.i18n.Messages;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InstallProgressTest {

    /**
     * The summary line is rendered in the active UI language, so the expected
     * strings are read from the bundle instead of being hard-coded. Pinning the
     * locale here also keeps this suite independent of whatever language another
     * test left behind, because Messages.setLocale is global state.
     */
    @BeforeEach
    void useChinese() {
        Messages.setLocale(Messages.CHINESE);
    }

    @AfterEach
    void restoreEnglish() {
        Messages.setLocale(Messages.ENGLISH);
    }

    private static DownloadTask runningTask(String id, long done, long total) {
        DownloadTask task = new DownloadTask(id,
                ManagedFile.produced("versions/test/test.json"));
        task.transitionTo(TaskState.RUNNING);
        task.reportBytes(done, total);
        return task;
    }

    @Test
    @DisplayName("a fresh progress starts idle with no fraction")
    void idleHasNoFraction() {
        InstallProgress progress = InstallProgress.idle();

        assertEquals(InstallProgress.Phase.IDLE, progress.phase());
        assertEquals(0.0, progress.fraction());
        assertFalse(progress.phase().isTerminal());
    }

    @Test
    @DisplayName("byte totals drive the fraction")
    void fractionUsesBytes() {
        InstallProgress progress =
                new InstallProgress(InstallProgress.Phase.DOWNLOADING, 250, 1000, 1, 4, "a", "", null);

        assertEquals(0.25, progress.fraction(), 1e-9);
    }

    @Test
    @DisplayName("with no byte total the fraction falls back to file counts")
    void fractionFallsBackToFiles() {
        InstallProgress progress =
                new InstallProgress(InstallProgress.Phase.DOWNLOADING, 0, 0, 3, 4, "", "", null);

        assertEquals(0.75, progress.fraction(), 1e-9);
    }

    @Test
    @DisplayName("the fraction never leaves the unit interval")
    void fractionIsClamped() {
        InstallProgress over =
                new InstallProgress(InstallProgress.Phase.DOWNLOADING, 5000, 1000, 0, 0, "", "", null);
        InstallProgress under =
                new InstallProgress(InstallProgress.Phase.DOWNLOADING, 0, 1000, 0, 0, "", "", null);

        assertEquals(1.0, over.fraction());
        assertEquals(0.0, under.fraction());
    }

    @Test
    @DisplayName("only the three finished phases are terminal")
    void terminalPhases() {
        assertTrue(InstallProgress.Phase.DONE.isTerminal());
        assertTrue(InstallProgress.Phase.CANCELLED.isTerminal());
        assertTrue(InstallProgress.Phase.FAILED.isTerminal());
        assertFalse(InstallProgress.Phase.PLANNING.isTerminal());
        assertFalse(InstallProgress.Phase.DOWNLOADING.isTerminal());
        assertFalse(InstallProgress.Phase.POST_PROCESSING.isTerminal());
        assertFalse(InstallProgress.Phase.VERIFYING.isTerminal());
    }

    @Test
    @DisplayName("task aggregation sums the byte totals")
    void withTasksAggregatesBytes() {
        InstallProgress base = InstallProgress.idle();
        List<DownloadTask> tasks = List.of(
                runningTask("a", 100, 400),
                runningTask("b", 0, 600));

        InstallProgress progress = base.withTasks(tasks);

        assertEquals(100, progress.bytesDone());
        assertEquals(1000, progress.bytesTotal());
        assertEquals(0, progress.filesDone());
        assertEquals(2, progress.filesTotal());
    }

    @Test
    @DisplayName("a finished task counts as fully transferred even if its last callback was lost")
    void succeededTaskCountsAsComplete() {
        DownloadTask done = runningTask("a", 10, 400);
        done.transitionTo(TaskState.SUCCEEDED);

        InstallProgress progress = InstallProgress.idle().withTasks(List.of(done));

        // Without the "succeeded means complete" rule this would read 10/400 and
        // the bar would never reach 100%.
        assertEquals(400, progress.bytesDone());
        assertEquals(400, progress.bytesTotal());
        assertEquals(1, progress.filesDone());
    }

    @Test
    @DisplayName("a task with an unknown total adds to the numerator only")
    void unknownTotalDoesNotShrinkTheDenominator() {
        // Bytes without a total would make the fraction jump backwards when it
        // finished, so they must not contribute to the denominator at all.
        InstallProgress progress = InstallProgress.idle()
                .withTasks(List.of(runningTask("a", 500, -1)));

        assertEquals(500, progress.bytesDone());
        assertEquals(0, progress.bytesTotal());
    }

    @Test
    @DisplayName("summaryLine reports percent before the run finishes")
    void summaryLineShowsPercent() {
        InstallProgress progress = new InstallProgress(
                InstallProgress.Phase.DOWNLOADING, 512, 1024, 1, 2, "", "", null);

        String line = progress.summaryLine();

        assertTrue(line.contains(Messages.get("phase.downloading")), line);
        assertTrue(line.contains("50%"), line);
        assertTrue(line.contains("512 B"), line);
        assertTrue(line.contains("1.0 KB"), line);
    }

    @Test
    @DisplayName("summaryLine on a failure is just the phase label")
    void summaryLineOnFailureIsShort() {
        InstallProgress failed = new InstallProgress(InstallProgress.Phase.FAILED, 10, 20, 1, 2,
                "", "", new AppError(ErrorType.NETWORK_UNREACHABLE, "no route"));

        assertEquals(Messages.get("phase.failed"), failed.summaryLine());
    }

    @Test
    @DisplayName("byte formatting uses binary prefixes")
    void formatBytes() {
        assertEquals("0 B", InstallProgress.formatBytes(0));
        assertEquals("1023 B", InstallProgress.formatBytes(1023));
        assertEquals("1.0 KB", InstallProgress.formatBytes(1024));
        assertEquals("1.5 KB", InstallProgress.formatBytes(1536));
        assertEquals("1.0 MB", InstallProgress.formatBytes(1024L * 1024L));
        assertEquals("2.0 GB", InstallProgress.formatBytes(2L * 1024L * 1024L * 1024L));
    }

    @Test
    @DisplayName("withError moves the phase to failed and keeps the counters")
    void withErrorMarksFailure() {
        InstallProgress progress = new InstallProgress(
                InstallProgress.Phase.DOWNLOADING, 5, 10, 1, 2, "a.jar", Messages.get("phase.verifying"), null);

        InstallProgress failed = progress.withError(new AppError(ErrorType.TIMEOUT, "slow"));

        assertEquals(InstallProgress.Phase.FAILED, failed.phase());
        assertEquals(5, failed.bytesDone());
        assertEquals("a.jar", failed.currentFile());
        assertEquals(ErrorType.TIMEOUT, failed.error().type());
    }

    @Test
    @DisplayName("negative counters are rejected")
    void negativeCountersRejected() {
        assertThrows(IllegalArgumentException.class, () -> new InstallProgress(
                InstallProgress.Phase.DOWNLOADING, -1, 10, 0, 0, "", "", null));
        assertThrows(IllegalArgumentException.class, () -> new InstallProgress(
                InstallProgress.Phase.DOWNLOADING, 0, 10, -1, 0, "", "", null));
    }

    @Test
    @DisplayName("null strings are normalised so the UI can bind them directly")
    void nullStringsBecomeEmpty() {
        InstallProgress progress =
                new InstallProgress(InstallProgress.Phase.IDLE, 0, 0, 0, 0, null, null, null);

        assertEquals("", progress.currentFile());
        assertEquals("", progress.currentStep());
    }

    @Test
    @DisplayName("the immutable withers preserve the rest of the snapshot")
    void withersPreserve() {
        InstallProgress start = InstallProgress.idle();

        assertSame(start, start);
        assertEquals(InstallProgress.Phase.PLANNING, start.withPhase(InstallProgress.Phase.PLANNING).phase());
        assertEquals("x.jar", start.withCurrentFile("x.jar").currentFile());
        assertEquals(Messages.get("phase.verifying"), start.withCurrentStep(Messages.get("phase.verifying")).currentStep());
    }

    @Test
    @DisplayName("pending tasks pre-seed their planned byte sizes so the denominator does not jump backwards")
    void pendingTasksPreSeedPlannedByteTotals() {
        ManagedFile a = ManagedFile.downloadable(
                "libraries/a.jar", 1000, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                java.net.URI.create("https://example.invalid/a.jar"));
        ManagedFile b = ManagedFile.downloadable(
                "libraries/b.jar", 9000, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                java.net.URI.create("https://example.invalid/b.jar"));
        DownloadTask taskA = new DownloadTask("a", a);
        DownloadTask taskB = new DownloadTask("b", b);

        // Only taskA has started; taskB is still PENDING.
        taskA.transitionTo(TaskState.RUNNING);
        taskA.reportBytes(500, 1000);

        InstallProgress mid = InstallProgress.idle()
                .withPhase(InstallProgress.Phase.DOWNLOADING)
                .withTasks(List.of(taskA, taskB));
        assertEquals(500, mid.bytesDone());
        assertEquals(10_000, mid.bytesTotal());
        assertEquals(0.05, mid.fraction(), 1e-9);

        // Skipping/completing taskB without reportBytes still credits its planned size.
        taskB.transitionTo(TaskState.RUNNING);
        taskB.transitionTo(TaskState.SUCCEEDED);
        InstallProgress afterSkip = InstallProgress.idle()
                .withPhase(InstallProgress.Phase.DOWNLOADING)
                .withTasks(List.of(taskA, taskB));
        assertEquals(9500, afterSkip.bytesDone());
        assertEquals(10_000, afterSkip.bytesTotal());
        assertEquals(1, afterSkip.filesDone());
        assertEquals(2, afterSkip.filesTotal());
    }

    @Test
    @DisplayName("downloading progress never reports 100% while files are still running")
    void downloadingNeverReportsHundredPercentBeforeAllFilesFinish() {
        InstallProgress progress = new InstallProgress(
                InstallProgress.Phase.DOWNLOADING, 1000, 1000, 1, 2, "b.jar", "", null);

        assertTrue(progress.fraction() < 1.0);
        assertEquals(0.99, progress.fraction(), 1e-9);
        assertFalse(progress.summaryLine().contains("100%"), progress.summaryLine());
    }

    @Test
    @DisplayName("speed and ETA formatting render human-readable rates and durations")
    void speedAndEtaTelemetry() {
        InstallProgress progress = new InstallProgress(
                InstallProgress.Phase.DOWNLOADING,
                5L * 1024 * 1024,
                25L * 1024 * 1024,
                2,
                10,
                "client.jar",
                "",
                null,
                2L * 1024 * 1024);

        assertEquals(10L, progress.estimatedRemainingSeconds());
        assertEquals("2.0 MB/s", InstallProgress.formatSpeed(2L * 1024 * 1024));
        assertEquals("10s", InstallProgress.formatDuration(10));
        assertEquals("2m 05s", InstallProgress.formatDuration(125));
        assertEquals("1h 02m", InstallProgress.formatDuration(3720));

        String summary = progress.summaryLine();
        assertTrue(summary.contains("2.0 MB/s"), summary);
        assertTrue(summary.contains("10s"), summary);
    }
}
