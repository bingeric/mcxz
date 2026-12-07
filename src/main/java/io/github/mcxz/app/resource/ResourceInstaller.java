package io.github.mcxz.app.resource;

import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadTask;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.download.DownloadEngine;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.filesystem.StagingArea;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.logging.AppLogger;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Downloads and installs community resources (mods, shaders, resource packs)
 * into either an isolated version directory or the shared {@code .minecraft} root.
 *
 * <p>Files whose existing on-disk copy already matches the published hash are
 * skipped automatically; mismatched files are atomically overwritten via
 * {@link StagingArea}. Files without a direct download URL are never silently
 * ignored — they are returned as {@link ManualDownloadItem}s for UI guidance.
 */
public final class ResourceInstaller {

    private final DownloadEngine engine;
    private final AppLogger logger;

    public ResourceInstaller(DownloadEngine engine, AppLogger logger) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public record Outcome(
            boolean ok,
            Path targetDirectory,
            int downloadedCount,
            int skippedCount,
            List<ManualDownloadItem> manualDownloads,
            AppError error) {

        public Outcome {
            manualDownloads = manualDownloads == null ? List.of() : List.copyOf(manualDownloads);
        }

        public static Outcome success(Path dir, int downloaded, int skipped, List<ManualDownloadItem> manual) {
            return new Outcome(true, dir, downloaded, skipped, manual, null);
        }

        public static Outcome failure(Path dir, AppError error, List<ManualDownloadItem> manual) {
            return new Outcome(false, dir, 0, 0, manual, error);
        }
    }

    /**
     * Resolves the destination directory for {@code type} inside {@code gameRoot}
     * or the chosen {@code targetVersion} (when non-null and isolated).
     */
    public static Path resolveDestinationDirectory(
            Path gameRoot, InstalledVersion targetVersion, ResourceType type) {
        Objects.requireNonNull(gameRoot, "gameRoot");
        Objects.requireNonNull(type, "type");
        if (type == ResourceType.MODPACK) {
            throw new IllegalArgumentException("modpacks are installed via ModpackInstaller, not ResourceInstaller");
        }
        Path base = (targetVersion != null && targetVersion.isolated())
                ? targetVersion.versionDirectory()
                : gameRoot.toAbsolutePath().normalize();
        return base.resolve(type.folderName()).toAbsolutePath().normalize();
    }

    public Outcome install(
            Path gameRoot,
            InstalledVersion targetVersion,
            ResourceType type,
            List<ResourceVersion.FileEntry> files,
            Consumer<InstallProgress> progress,
            AtomicBoolean cancelled) {
        Objects.requireNonNull(gameRoot, "gameRoot");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(files, "files");
        Objects.requireNonNull(cancelled, "cancelled");
        Consumer<InstallProgress> sink = progress == null ? ignored -> { } : progress;

        Path destinationDir = resolveDestinationDirectory(gameRoot, targetVersion, type);
        Path baseRoot = destinationDir.getParent();
        String folderSegment = type.folderName();

        List<ManagedFile> planned = new ArrayList<>();
        List<ManualDownloadItem> manual = new ArrayList<>();

        for (ResourceVersion.FileEntry entry : files) {
            String safeName = sanitizeFileName(entry.fileName());
            if (safeName == null) {
                return Outcome.failure(destinationDir, new AppError(
                        ErrorType.METADATA_INVALID,
                        "err.resource.invalidFileName",
                        List.of(entry.fileName()),
                        "unsafe filename rejected: " + entry.fileName()), manual);
            }
            if (!entry.hasDirectDownload()) {
                manual.add(new ManualDownloadItem(safeName, safeName, entry.fallbackWebUrl(), destinationDir));
                continue;
            }
            planned.add(new ManagedFile(
                    folderSegment + "/" + safeName,
                    entry.integrity(),
                    entry.downloadUrl(),
                    false));
        }

        if (planned.isEmpty()) {
            try {
                Files.createDirectories(destinationDir);
            } catch (IOException e) {
                return Outcome.failure(destinationDir, StagingArea.ioError("err.io.write", destinationDir, e), manual);
            }
            if (manual.isEmpty()) {
                return Outcome.failure(destinationDir, new AppError(
                        ErrorType.NOT_FOUND,
                        "err.resource.noFiles",
                        "selected version has no downloadable files"), manual);
            }
            return Outcome.success(destinationDir, 0, 0, manual);
        }

        GameDirectory gd;
        StagingArea staging = null;
        try {
            Files.createDirectories(destinationDir);
            gd = GameDirectory.open(baseRoot);
            staging = StagingArea.create(gameRoot.toAbsolutePath().normalize());
        } catch (StagingArea.InstallBusyException e) {
            return Outcome.failure(destinationDir, new AppError(
                    ErrorType.TARGET_CONFLICT,
                    "err.install.directoryBusy",
                    Messages.english("err.install.directoryBusyHint") + " " + gameRoot, e), manual);
        } catch (IOException e) {
            return Outcome.failure(destinationDir, StagingArea.ioError("err.io.createTempDirectory", e), manual);
        }

        try {
            Map<String, DownloadTask> tasks = new ConcurrentHashMap<>();
            long totalBytes = 0L;
            for (ManagedFile file : planned) {
                tasks.put(file.deduplicationKey(), new DownloadTask(file.relativePath(), file));
                if (file.integrity().hasSize()) {
                    totalBytes += file.integrity().size();
                }
            }

            sink.accept(new InstallProgress(
                    InstallProgress.Phase.DOWNLOADING, 0, totalBytes, 0, tasks.size(), "", "", null, 0L));

            long startNanos = System.nanoTime();
            AtomicLong lastEmit = new AtomicLong(startNanos - 100_000_000L);
            AtomicReference<String> activeFile = new AtomicReference<>("");
            Object speedLock = new Object();
            long[] speedSample = new long[] {startNanos, 0L, 0L};

            logger.info("Downloading " + planned.size() + " " + type.modrinthType()
                    + " file(s) into " + destinationDir);

            DownloadEngine.BatchResult batch = engine.downloadAll(
                    planned, gd, staging, tasks, cancelled, fileName -> {
                        if (fileName != null && !fileName.isBlank()) {
                            activeFile.set(fileName);
                        }
                        long now = System.nanoTime();
                        long prev = lastEmit.get();
                        if (now - prev >= 100_000_000L && lastEmit.compareAndSet(prev, now)) {
                            long bps;
                            synchronized (speedLock) {
                                long netBytes = engine.activeTransferredBytes();
                                long elapsed = now - speedSample[0];
                                if (elapsed >= 250_000_000L) {
                                    long delta = Math.max(0L, netBytes - speedSample[1]);
                                    long instant = (long) (delta * 1_000_000_000.0 / elapsed);
                                    long prevBps = speedSample[2];
                                    speedSample[2] = prevBps <= 0L
                                            ? instant
                                            : Math.round(prevBps * 0.65 + instant * 0.35);
                                    speedSample[0] = now;
                                    speedSample[1] = netBytes;
                                }
                                bps = speedSample[2];
                            }
                            sink.accept(InstallProgress.idle()
                                    .withPhase(InstallProgress.Phase.DOWNLOADING)
                                    .withTasks(tasks.values())
                                    .withCurrentFile(activeFile.get())
                                    .withBytesPerSecond(bps));
                        }
                    });

            InstallProgress after = InstallProgress.idle()
                    .withPhase(InstallProgress.Phase.DOWNLOADING)
                    .withTasks(tasks.values());
            sink.accept(after);

            if (cancelled.get()) {
                return Outcome.failure(destinationDir, new AppError(
                        ErrorType.CANCELLED, "err.install.cancelled", "cancelled by user"), manual);
            }
            if (!batch.ok()) {
                Map.Entry<String, AppError> first = batch.failures().entrySet().iterator().next();
                AppError error = first.getValue();
                AppError combined = batch.failures().size() == 1
                        ? new AppError(error.type(), error.messageKey(), error.args(),
                                first.getKey() + ": " + error.detail(), error.cause())
                        : new AppError(error.type(), "err.install.failedFiles",
                                List.of(batch.failures().size()),
                                first.getKey() + ": " + error.describe(Messages.ENGLISH), error.cause());
                return Outcome.failure(destinationDir, combined, manual);
            }

            sink.accept(new InstallProgress(
                    InstallProgress.Phase.DONE,
                    after.bytesDone(), after.bytesTotal(),
                    after.filesDone(), after.filesTotal(), "", "", null, 0L));
            logger.info("Resource download complete: " + batch.completed().size()
                    + " downloaded, " + batch.skipped().size() + " skipped -> " + destinationDir);
            return Outcome.success(destinationDir, batch.completed().size(), batch.skipped().size(), manual);
        } finally {
            if (staging != null) {
                staging.cleanup();
            }
        }
    }

    /** Validates a single bare filename with no directory separators or traversal. */
    static String sanitizeFileName(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || ".".equals(trimmed) || "..".equals(trimmed)
                || trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("..")) {
            return null;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch < 0x20 || ch == '<' || ch == '>' || ch == ':' || ch == '"'
                    || ch == '|' || ch == '?' || ch == '*') {
                return null;
            }
        }
        return trimmed;
    }
}
