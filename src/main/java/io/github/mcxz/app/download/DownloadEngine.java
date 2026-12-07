package io.github.mcxz.app.download;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.DownloadTask;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.TaskState;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.StagingArea;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.source.SourceResolver;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downloads a set of {@link ManagedFile}s with bounded concurrency, verifying each
 * one before it enters the game directory.
 *
 * <h2>Failure semantics</h2>
 *
 * <p>One file failing does <strong>not</strong> abort the batch by default: the
 * engine records the failure, continues with the rest, and reports a summary. The
 * application layer then refuses to declare the install successful if any file
 * failed. This keeps a transient 404 on one optional library from throwing away
 * dozens of already-completed downloads.
 *
 * <p>The engine never deletes a file that already exists in the game directory
 * and matches its hash — re-running an install is cheap.
 */
public final class DownloadEngine {

    private static final int MAX_ATTEMPTS = 3;
    private static final Duration[] RETRY_DELAYS = {
        Duration.ofMillis(500), Duration.ofSeconds(2), Duration.ofSeconds(5)
    };

    private final HttpClientFacade facade;
    private final SourceResolver resolver;
    private final AppLogger logger;
    private final AtomicInteger concurrency;
    private final String userAgent;
    private final AtomicLong activeTransferredBytes = new AtomicLong();

    /**
     * The HTTP surface the engine needs, isolated so tests can substitute a stub
     * without opening sockets.
     */
    public interface HttpClientFacade {
        /** Downloads one file to {@code tempFile}. */
        FileDownloader.Outcome fetch(
                URI url,
                FileIntegrity integrity,
                Path tempFile,
                FileDownloader.ProgressListener progress,
                AtomicBoolean cancelled);

        /** Returns the status code for a HEAD request, or -1. */
        int statusOf(URI url);
    }

    public DownloadEngine(
            HttpClientFacade facade,
            SourceResolver resolver,
            AppLogger logger,
            int concurrency,
            String userAgent) {
        this.facade = Objects.requireNonNull(facade, "facade");
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.concurrency = new AtomicInteger(clampConcurrency(concurrency));
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
    }

    private static int clampConcurrency(int threads) {
        return Math.max(1, Math.min(64, threads));
    }

    /** Builds an engine backed by a real {@link HttpFetcher}-based downloader. */
    public static DownloadEngine create(
            SourceResolver resolver, AppLogger logger, int concurrency, String userAgent) {
        var client = HttpClients.createDefault();
        FileDownloader downloader = new FileDownloader(client, userAgent);
        HttpFetcher fetcher = new HttpFetcher(client, Duration.ofSeconds(30), userAgent);
        return new DownloadEngine(
                new HttpClientFacade() {
                    @Override
                    public FileDownloader.Outcome fetch(
                            URI url,
                            FileIntegrity integrity,
                            Path tempFile,
                            FileDownloader.ProgressListener progress,
                            AtomicBoolean cancelled) {
                        return downloader.download(url, integrity, tempFile, progress, cancelled);
                    }

                    @Override
                    public int statusOf(URI url) {
                        return fetcher.statusOf(url);
                    }
                },
                resolver,
                logger,
                concurrency,
                userAgent);
    }

    /**
     * The outcome of downloading a batch.
     *
     * @param completed files that are present and verified in the game directory
     * @param failures per-file failures keyed by relative path
     * @param skipped files that already existed and matched their hash
     * @param totalBytes bytes transferred in this run
     */
    public record BatchResult(
            List<ManagedFile> completed,
            Map<String, AppError> failures,
            List<ManagedFile> skipped,
            long totalBytes) {

        public BatchResult {
            completed = List.copyOf(completed);
            skipped = List.copyOf(skipped);
            failures = Map.copyOf(failures);
        }

        public boolean ok() {
            return failures.isEmpty();
        }

        public int totalFiles() {
            return completed.size() + skipped.size() + failures.size();
        }
    }

    /**
     * Downloads every file in {@code files} into {@code gameDirectory}.
     *
     * <p>Returns normally even when files fail; inspect {@link BatchResult#failures()}.
     */
    public BatchResult downloadAll(
            List<ManagedFile> files,
            GameDirectory gameDirectory,
            StagingArea staging,
            Map<String, DownloadTask> tasks,
            AtomicBoolean cancelled) {
        return downloadAll(files, gameDirectory, staging, tasks, cancelled, (java.util.function.Consumer<String>) null);
    }

    /**
     * Downloads every file in {@code files} into {@code gameDirectory}, invoking
     * {@code onProgress} whenever any task advances or reaches a terminal state.
     *
     * <p>Returns normally even when files fail; inspect {@link BatchResult#failures()}.
     */
    public BatchResult downloadAll(
            List<ManagedFile> files,
            GameDirectory gameDirectory,
            StagingArea staging,
            Map<String, DownloadTask> tasks,
            AtomicBoolean cancelled,
            Runnable onProgress) {
        java.util.function.Consumer<String> consumer =
                onProgress == null ? null : ignored -> onProgress.run();
        return downloadAll(files, gameDirectory, staging, tasks, cancelled, consumer);
    }

    /**
     * Downloads every file in {@code files} into {@code gameDirectory}, invoking
     * {@code onFileProgress} with the active file name whenever any task advances
     * or reaches a terminal state.
     */
    public BatchResult downloadAll(
            List<ManagedFile> files,
            GameDirectory gameDirectory,
            StagingArea staging,
            Map<String, DownloadTask> tasks,
            AtomicBoolean cancelled,
            java.util.function.Consumer<String> onFileProgress) {

        Objects.requireNonNull(files, "files");
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(staging, "staging");

        List<ManagedFile> completed = new ArrayList<>();
        List<ManagedFile> skipped = new ArrayList<>();
        Map<String, AppError> failures = new LinkedHashMap<>();
        AtomicLong bytes = new AtomicLong();
        activeTransferredBytes.set(0L);

        // Deduplicate first: a plan legitimately lists the same library twice
        // when two loaders share a dependency, and downloading it twice wastes
        // bandwidth and races on the same temp file.
        List<ManagedFile> unique = deduplicate(files);
        int threads = concurrency.get();
        logger.info("Downloading " + unique.size() + " files (" + threads + " at a time)");

        ExecutorService pool = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "mcxz-download");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<?>> futures = new ArrayList<>(unique.size());
            for (ManagedFile file : unique) {
                futures.add(pool.submit(() -> {
                    Outcome outcome = downloadOne(
                            file, gameDirectory, staging, tasks, cancelled, onFileProgress);
                    synchronized (completed) {
                        switch (outcome.kind()) {
                            case COMPLETED -> {
                                completed.add(file);
                                bytes.addAndGet(outcome.bytes());
                            }
                            case SKIPPED -> skipped.add(file);
                            case FAILED -> failures.put(file.relativePath(), outcome.error());
                        }
                    }
                    notifyProgress(onFileProgress, file.fileName());
                }));
            }
            for (int index = 0; index < futures.size(); index++) {
                ManagedFile file = unique.get(index);
                try {
                    futures.get(index).get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    cancelled.set(true);
                    break;
                } catch (java.util.concurrent.ExecutionException e) {
                    // A worker threw outside the normal error path. Recording it is
                    // mandatory: a file that vanishes from completed, skipped and
                    // failures would leave BatchResult.ok() true for an install
                    // that is missing a file, which is exactly the false success
                    // the failure-safety rule forbids.
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    AppError error = new AppError(ErrorType.INTERNAL_ERROR,
                            "err.download.threadFailure", java.util.List.<Object>of(file.relativePath()),
                            file.relativePath() + ": "
                                    + cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                            cause);
                    logger.error("Download thread failed: " + file.relativePath() + " / "
                            + cause.getClass().getSimpleName());
                    synchronized (completed) {
                        failures.put(file.relativePath(), error);
                    }
                }
            }
        } finally {
            pool.shutdownNow();
            try {
                if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                    logger.warn("The download pool did not shut down within 5 seconds");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        logger.info("Download finished: " + completed.size() + " succeeded, " + skipped.size()
                + " skipped, " + failures.size() + " failed, " + bytes.get() + " bytes");
        return new BatchResult(completed, failures, skipped, bytes.get());
    }

    private enum Kind {
        COMPLETED,
        SKIPPED,
        FAILED
    }

    private record Outcome(Kind kind, long bytes, AppError error) {
        static Outcome completed(long bytes) {
            return new Outcome(Kind.COMPLETED, bytes, null);
        }

        static Outcome skipped() {
            return new Outcome(Kind.SKIPPED, 0, null);
        }

        static Outcome failed(AppError error) {
            return new Outcome(Kind.FAILED, 0, error);
        }
    }

    private Outcome downloadOne(
            ManagedFile file,
            GameDirectory gameDirectory,
            StagingArea staging,
            Map<String, DownloadTask> tasks,
            AtomicBoolean cancelled,
            java.util.function.Consumer<String> onFileProgress) {

        // Look the task up by the same key the caller used to build the map.
        // Installer.createTasks() keys by deduplicationKey(), so looking up by
        // relativePath() here would silently miss every task whose path contains
        // uppercase characters (Windows launchers and some loader profiles do
        // that), leaving progress and state reporting stuck at zero.
        DownloadTask task = tasks == null ? null : tasks.get(file.deduplicationKey());
        Path target;
        try {
            target = gameDirectory.resolve(file.relativePath());
        } catch (IllegalArgumentException e) {
            return fail(task, new AppError(
                    ErrorType.INTERNAL_ERROR,
                    "err.download.invalidUrl",
                    file.relativePath() + ": " + e.getMessage(), e));
        }

        if (cancelled != null && cancelled.get()) {
            return fail(task, new AppError(ErrorType.CANCELLED, "err.cancelled", "cancelled before start"));
        }

        // Already installed and matching? Skip. This makes re-running an install
        // fast and also protects a user's existing files from needless rewrites.
        boolean targetExists = Files.exists(target);
        if (targetExists && verified(target, file.integrity())) {
            markSucceeded(task);
            return Outcome.skipped();
        }

        if (!file.isDownloadable()) {
            // A produced file (for example a patched jar) cannot be downloaded. If it
            // is not already present, that is a real failure, not something to skip.
            if (targetExists) {
                markSucceeded(task);
                return Outcome.skipped();
            }
            return fail(task, new AppError(
                    ErrorType.VERIFICATION_FAILED,
                    "err.download.productMissing",
                    "missing produced file: " + file.relativePath()));
        }

        URI primary = file.urlToDownload();
        List<URI> candidates = new ArrayList<>(candidateUrls(primary));
        for (URI fallback : file.fallbackUrls()) {
            if (fallback != null && HttpClients.isSecure(fallback) && !candidates.contains(fallback)) {
                candidates.add(fallback);
            }
        }
        AppError lastError = null;
        int attempt = 0;

        // Try each candidate URL in turn. Retryable failures (timeouts, 5xx) get
        // retried on the same URL; deterministic failures (404, checksum mismatch)
        // move straight to the next candidate, because the mirror may simply not
        // host that artifact while the official host does.
        for (int c = 0; c < candidates.size(); c++) {
            URI current = candidates.get(c);
            boolean definitiveFailure = false;
            for (int tries = 0; tries < MAX_ATTEMPTS && !definitiveFailure; tries++) {
                attempt++;
                if (cancelled != null && cancelled.get()) {
                    return fail(task, new AppError(ErrorType.CANCELLED, "err.cancelled", "cancelled"));
                }
                long plannedSize = file.integrity().hasSize() ? file.integrity().size() : -1L;
                if (task != null) {
                    if (attempt > 1) {
                        task.reportAttempt(attempt);
                        task.reportBytes(0, plannedSize);
                    }
                    if (task.state() == TaskState.PENDING) {
                        task.transitionTo(TaskState.QUEUED);
                    }
                    if (task.state() == TaskState.QUEUED || task.state() == TaskState.RETRYING) {
                        task.transitionTo(TaskState.RUNNING);
                    }
                }

                try {
                    Path temp = staging.tempFileFor(file.relativePath());
                    AtomicLong attemptReported = new AtomicLong(0L);
                    FileDownloader.Outcome outcome = facade.fetch(
                            current,
                            file.integrity(),
                            temp,
                            total -> {
                                long prev = attemptReported.getAndSet(total);
                                if (total > prev) {
                                    activeTransferredBytes.addAndGet(total - prev);
                                }
                                if (task != null) {
                                    task.reportBytes(total, plannedSize);
                                }
                                notifyProgress(onFileProgress, file.fileName());
                            },
                            cancelled);

                    if (outcome.ok()) {
                        if (task != null && outcome.hashVerified()) {
                            logger.debug("Verified: " + file.relativePath());
                        }
                        try {
                            StagingArea.commit(outcome.tempFile(), target);
                        } catch (IOException e) {
                            return fail(task, StagingArea.ioError("err.io.write", file.relativePath(), e));
                        }
                        if (file.executable()) {
                            markExecutable(target);
                        }
                        if (task != null) {
                            task.reportBytes(outcome.bytes(), plannedSize);
                        }
                        markSucceeded(task);
                        return Outcome.completed(outcome.bytes());
                    }

                    lastError = outcome.error();
                    if (lastError != null && !lastError.isRetryable()) {
                        // Deterministic: this source will not start working. Move on.
                        definitiveFailure = true;
                        break;
                    }
                    if (tries + 1 < MAX_ATTEMPTS) {
                        if (task != null && task.state() == TaskState.RUNNING) {
                            task.transitionTo(TaskState.RETRYING);
                        }
                        logger.warn("Download failed, retrying (attempt " + (tries + 1) + "): "
                                + file.relativePath() + " — " + describe(lastError));
                        Duration delay =
                                RETRY_DELAYS[Math.min(tries, RETRY_DELAYS.length - 1)];
                        if (!sleep(delay, cancelled)) {
                            return fail(task, new AppError(
                                    ErrorType.CANCELLED, "err.cancelled", "cancelled during retry"));
                        }
                    }
                } catch (IOException e) {
                    return fail(task, StagingArea.ioError("err.io.prepare", file.relativePath(), e));
                }
            }
            if (c + 1 < candidates.size()) {
                logger.warn("Switching to a fallback download source: " + file.relativePath() + " - " + describe(lastError));
            }
        }

        AppError finalError = lastError == null
                ? new AppError(ErrorType.INTERNAL_ERROR, "err.download.failed", java.util.List.<Object>of("?"), "no outcome recorded", null)
                : lastError;
        return fail(task, finalError);
    }

    /**
     * The URLs to try for one file, best first.
     *
     * <p>The plan stores the vendor's own URL. When mirrors are enabled the source
     * layer may know a verified re-targeting for that URL's prefix; the official
     * URL is always kept as the last resort so a mirror that lacks the artifact
     * cannot make an install fail. When mirrors are disabled the list is just the
     * original URL.
     */
    List<URI> candidateUrls(URI official) {
        if (official == null) {
            return List.of();
        }
        if (!resolver.useMirrors()) {
            return List.of(official);
        }
        List<URI> candidates = new ArrayList<>();
        // Sort by declared priority rather than trusting collection order: a slower
        // mirror registered earlier would otherwise win every race, and adding a
        // new mirror would silently reorder existing ones.
        List<DownloadSource> ordered = new ArrayList<>();
        for (DownloadSource source : resolver.allSources()) {
            if (!source.isOfficial()) {
                ordered.add(source);
            }
        }
        ordered.sort(java.util.Comparator.comparingInt(DownloadSource::priority));
        for (DownloadSource source : ordered) {
            Optional<URI> retargeted = resolver.retarget(official, source);
            if (retargeted.isPresent() && !candidates.contains(retargeted.get())) {
                candidates.add(retargeted.get());
            }
        }
        if (!candidates.contains(official)) {
            candidates.add(official);
        }
        if (resolver.preferOfficialFirst(official) && !resolver.preferMirrorFirst()) {
            // A measured-slower mirror route must not be tried first just because a
            // mirror is enabled. The source layer made this call, so the engine only
            // applies the outcome: official here, mirrors as the fallback. A user who
            // explicitly chose "mirror first" overrides the measurement, which is why
            // this is guarded rather than applied unconditionally.
            candidates.remove(official);
            candidates.add(0, official);
        }
        return candidates;
    }

    /**
     * Marks a task succeeded from whatever state it is in.
     *
     * <p>A file that was already on disk never entered the running state, and a task
     * that was never claimed is still {@code PENDING}. Enforcing the strict
     * transition table here turned every already-present file of a resumed install
     * into an {@code illegal transition PENDING -> SUCCEEDED} exception, which the
     * batch then reported as a download-thread failure. The state machine exists to
     * keep progress honest, not to reject a legitimate outcome, so the skip path
     * walks the intermediate states instead of jumping.
     */
    private static void markSucceeded(DownloadTask task) {
        if (task == null) {
            return;
        }
        if (task.state() == TaskState.PENDING) {
            task.transitionTo(TaskState.QUEUED);
        }
        if (task.state() == TaskState.QUEUED || task.state() == TaskState.RETRYING) {
            task.transitionTo(TaskState.RUNNING);
        }
        if (task.state() == TaskState.RUNNING) {
            task.transitionTo(TaskState.SUCCEEDED);
        }
    }

    private Outcome fail(DownloadTask task, AppError error) {
        if (task != null) {
            task.reportError(error);
            // A task can fail before it ever starts (an illegal plan path is caught
            // before the fetch), so walk through the legal states rather than only
            // handling the running case.
            if (task.state() == TaskState.PENDING) {
                task.transitionTo(TaskState.QUEUED);
            }
            if (task.state() == TaskState.QUEUED || task.state() == TaskState.RETRYING
                    || task.state() == TaskState.RUNNING) {
                task.transitionTo(TaskState.FAILED);
            }
        }
        logger.warn("File failed: " + describe(error));
        return Outcome.failed(error);
    }

    private static String describe(AppError error) {
        if (error == null) {
            return "(unknown)";
        }
        return error.type() + " " + error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH)
                + (error.detail().isBlank() ? "" : " | " + error.detail());
    }

    private static boolean sleep(Duration duration, AtomicBoolean cancelled) {
        long deadline = System.nanoTime() + duration.toNanos();
        while (System.nanoTime() < deadline) {
            if (cancelled != null && cancelled.get()) {
                return false;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /**
     * Whether an existing file satisfies an integrity requirement.
     *
     * <p>An unknown integrity never counts as satisfied; the caller then falls
     * through to a download, which is correct but wasteful. That is intentional:
     * silently trusting an unverifiable existing file is exactly the bug this
     * method exists to avoid.
     */
    private static boolean verified(Path target, FileIntegrity integrity) {
        if (!integrity.isVerifiable()) {
            return false;
        }
        try {
            if (integrity.hasSize() && Files.size(target) != integrity.size()) {
                return false;
            }
            if (!integrity.sha1().isEmpty() && !StagingArea.verifySha1(target, integrity.sha1())) {
                return false;
            }
            if (!integrity.sha256().isEmpty() && !StagingArea.verifySha256(target, integrity.sha256())) {
                return false;
            }
            if (!integrity.sha512().isEmpty() && !StagingArea.verifySha512(target, integrity.sha512())) {
                return false;
            }
            return integrity.hasAnyHash();
        } catch (IOException e) {
            return false;
        }
    }

    private static void markExecutable(Path path) {
        try {
            if (!path.toFile().setExecutable(true, false)) {
                // On Windows this is a no-op; on POSIX a false return means the
                // filesystem refused. Not fatal: the launcher does not need the
                // bit for jars, only for bundled scripts.
                return;
            }
        } catch (SecurityException ignored) {
            // Sandboxed filesystems may forbid chmod; the jar is still usable.
        }
    }

    /** Keeps the first occurrence of each relative path, case-insensitively. */
    static List<ManagedFile> deduplicate(List<ManagedFile> files) {
        Map<String, ManagedFile> byKey = new LinkedHashMap<>();
        for (ManagedFile file : files) {
            byKey.putIfAbsent(file.deduplicationKey(), file);
        }
        return new ArrayList<>(byKey.values());
    }

    /** Exposed for tests: the retry budget per file. */
    public static int maxAttempts() {
        return MAX_ATTEMPTS;
    }

    private static void notifyProgress(
            java.util.function.Consumer<String> onFileProgress, String fileName) {
        if (onFileProgress != null) {
            onFileProgress.accept(fileName == null ? "" : fileName);
        }
    }

    public int concurrency() {
        return concurrency.get();
    }

    /** Updates the concurrency used by subsequent {@link #downloadAll} calls (clamped to 1..64). */
    public void setConcurrency(int threads) {
        concurrency.set(clampConcurrency(threads));
    }

    /** Network bytes transferred during the current or most recent {@link #downloadAll} batch (excludes skipped files). */
    public long activeTransferredBytes() {
        return activeTransferredBytes.get();
    }

}
