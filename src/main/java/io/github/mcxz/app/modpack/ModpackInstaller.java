package io.github.mcxz.app.modpack;

import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.application.Installer;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadTask;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.download.DownloadEngine;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.MinecraftLayout;
import io.github.mcxz.app.filesystem.SafeZipExtractor;
import io.github.mcxz.app.filesystem.StagingArea;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.resource.ManualDownloadItem;
import java.io.IOException;
import java.net.URI;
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
 * Orchestrates end-to-end installation of a Modrinth ({@code .mrpack}) or
 * CurseForge ({@code .zip}) modpack into a standalone, version-isolated directory
 * under {@code .minecraft/versions/<versionId>/}.
 *
 * <h2>Fail-safe &amp; resumable semantics</h2>
 *
 * <p>If any modpack file fails across all candidate URLs, installation fails
 * honestly and lists the failed items. Verified files that already finished
 * remain on disk so retrying skips them immediately via hash verification.
 */
public final class ModpackInstaller {

    /**
     * Seam for installing the underlying Minecraft + mod loader version, injected
     * by {@code AppService} in production and stubbed in offline unit tests.
     */
    @FunctionalInterface
    public interface BaseVersionInstaller {
        Installer.Outcome installBase(
                Path gameDirectory,
                String minecraftVersion,
                LoaderId loader,
                String loaderVersion,
                String versionId,
                boolean preferMirror,
                Consumer<InstallProgress> progress,
                AtomicBoolean cancelled);
    }

    public record Outcome(
            boolean ok,
            String versionId,
            Path versionDirectory,
            int downloadedFiles,
            int skippedFiles,
            int extractedOverrides,
            List<ManualDownloadItem> manualDownloads,
            AppError error) {

        public Outcome {
            manualDownloads = manualDownloads == null ? List.of() : List.copyOf(manualDownloads);
        }

        public static Outcome success(
                String versionId,
                Path versionDir,
                int downloaded,
                int skipped,
                int overrides,
                List<ManualDownloadItem> manual) {
            return new Outcome(true, versionId, versionDir, downloaded, skipped, overrides, manual, null);
        }

        public static Outcome failure(
                String versionId,
                Path versionDir,
                int downloaded,
                int skipped,
                List<ManualDownloadItem> manual,
                AppError error) {
            return new Outcome(false, versionId, versionDir, downloaded, skipped, 0, manual, error);
        }
    }

    private final DownloadEngine engine;
    private final SafeZipExtractor zipExtractor;
    private final AppLogger logger;

    public ModpackInstaller(DownloadEngine engine, AppLogger logger) {
        this(engine, new SafeZipExtractor(), logger);
    }

    public ModpackInstaller(DownloadEngine engine, SafeZipExtractor zipExtractor, AppLogger logger) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.zipExtractor = Objects.requireNonNull(zipExtractor, "zipExtractor");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public Outcome install(
            Path gameDirectory,
            Path archivePath,
            String requestedVersionId,
            boolean preferMirror,
            BaseVersionInstaller baseInstaller,
            Consumer<InstallProgress> progress,
            AtomicBoolean cancelled) {

        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(archivePath, "archivePath");
        Objects.requireNonNull(baseInstaller, "baseInstaller");
        Objects.requireNonNull(cancelled, "cancelled");
        Consumer<InstallProgress> sink = progress == null ? ignored -> { } : progress;

        Path root = gameDirectory.toAbsolutePath().normalize();
        sink.accept(InstallProgress.idle()
                .withPhase(InstallProgress.Phase.PLANNING)
                .withCurrentStep(Messages.get("step.modpack.parse")));

        ModpackManifest manifest;
        try {
            manifest = ModpackParser.inspect(archivePath);
        } catch (ModpackParser.ModpackException e) {
            return Outcome.failure("", root, 0, 0, List.of(), e.error());
        }

        String versionId = (requestedVersionId == null || requestedVersionId.isBlank())
                ? manifest.suggestedVersionId()
                : requestedVersionId.trim();
        if (!GameDirectory.isValidVersionId(versionId)) {
            return Outcome.failure(versionId, root, 0, 0, List.of(), new AppError(
                    ErrorType.INVALID_TARGET_DIRECTORY,
                    "err.install.invalidVersionName",
                    List.of(versionId),
                    "invalid version name: " + versionId));
        }

        Path versionDir = root.resolve("versions").resolve(versionId).normalize();
        List<ManualDownloadItem> manualItems = resolveManualItems(manifest, versionDir);

        logger.info("Installing modpack '" + manifest.name() + "' (" + manifest.format().englishName()
                + ") as version '" + versionId + "' (MC " + manifest.minecraftVersion()
                + ", loader " + manifest.loader().id() + " " + manifest.loaderVersion() + ")");

        // Stage 1: Install base Minecraft + mod loader as an isolated standalone version.
        if (cancelled.get()) {
            return Outcome.failure(versionId, versionDir, 0, 0, manualItems,
                    new AppError(ErrorType.CANCELLED, "err.install.cancelled", "cancelled"));
        }
        Installer.Outcome baseOutcome = baseInstaller.installBase(
                root,
                manifest.minecraftVersion(),
                manifest.loader(),
                manifest.loaderVersion(),
                versionId,
                preferMirror,
                sink,
                cancelled);
        if (!baseOutcome.ok()) {
            return Outcome.failure(versionId, versionDir, 0, 0, manualItems, baseOutcome.error());
        }

        // Stage 2: Download modpack files into versions/<versionId>/...
        int downloaded = 0;
        int skipped = 0;
        if (!manifest.files().isEmpty()) {
            List<ManagedFile> plannedFiles = new ArrayList<>(manifest.files().size());
            Map<String, List<URI>> urlsByPath = new ConcurrentHashMap<>();
            for (ModpackManifest.FileEntry entry : manifest.files()) {
                URI primary = entry.downloadUrls().get(0);
                List<URI> fallbacks = entry.downloadUrls().size() > 1
                        ? entry.downloadUrls().subList(1, entry.downloadUrls().size())
                        : List.of();
                plannedFiles.add(new ManagedFile(
                        entry.relativePath(), entry.integrity(), primary, false, fallbacks));
                urlsByPath.put(entry.relativePath(), entry.downloadUrls());
            }

            GameDirectory versionGd;
            StagingArea staging = null;
            try {
                Files.createDirectories(versionDir);
                versionGd = GameDirectory.open(versionDir);
                staging = StagingArea.create(root);
            } catch (StagingArea.InstallBusyException e) {
                return Outcome.failure(versionId, versionDir, 0, 0, manualItems, new AppError(
                        ErrorType.TARGET_CONFLICT,
                        "err.install.directoryBusy",
                        Messages.english("err.install.directoryBusyHint") + " " + root, e));
            } catch (IOException e) {
                return Outcome.failure(versionId, versionDir, 0, 0, manualItems,
                        StagingArea.ioError("err.io.createTempDirectory", e));
            }

            try {
                Map<String, DownloadTask> tasks = new ConcurrentHashMap<>();
                long totalBytes = 0L;
                for (ManagedFile f : plannedFiles) {
                    tasks.put(f.deduplicationKey(), new DownloadTask(f.relativePath(), f));
                    if (f.integrity().hasSize()) {
                        totalBytes += f.integrity().size();
                    }
                }
                sink.accept(new InstallProgress(
                        InstallProgress.Phase.DOWNLOADING, 0, totalBytes, 0, tasks.size(),
                        "", Messages.get("step.modpack.downloadFiles", plannedFiles.size()), null, 0L));

                long startNanos = System.nanoTime();
                AtomicLong lastEmit = new AtomicLong(startNanos - 100_000_000L);
                AtomicReference<String> activeFile = new AtomicReference<>("");
                Object speedLock = new Object();
                long[] speedSample = new long[] {startNanos, 0L, 0L};

                DownloadEngine.BatchResult batch = engine.downloadAll(
                        plannedFiles, versionGd, staging, tasks, cancelled, fileName -> {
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

                downloaded = batch.completed().size();
                skipped = batch.skipped().size();

                if (cancelled.get()) {
                    return Outcome.failure(versionId, versionDir, downloaded, skipped, manualItems,
                            new AppError(ErrorType.CANCELLED, "err.install.cancelled", "cancelled"));
                }
                if (!batch.ok()) {
                    // Fail-safe: never claim success if any modpack file failed.
                    // Keep verified files on disk so retry resumes cleanly, and surface failed URLs.
                    List<ManualDownloadItem> failedLinks = new ArrayList<>(manualItems);
                    StringBuilder detail = new StringBuilder();
                    for (Map.Entry<String, AppError> fail : batch.failures().entrySet()) {
                        String rel = fail.getKey();
                        detail.append(rel).append(": ")
                                .append(fail.getValue().describe(Messages.ENGLISH)).append('\n');
                        List<URI> urls = urlsByPath.getOrDefault(rel, List.of());
                        String webUrl = urls.isEmpty() ? "" : urls.get(0).toString();
                        Path destDir = versionDir.resolve(rel).getParent();
                        failedLinks.add(new ManualDownloadItem(
                                Path.of(rel).getFileName().toString(),
                                Path.of(rel).getFileName().toString(),
                                webUrl,
                                destDir == null ? versionDir : destDir));
                    }
                    AppError error = new AppError(
                            ErrorType.NETWORK_UNREACHABLE,
                            "err.modpack.downloadIncomplete",
                            List.of(batch.failures().size()),
                            detail.toString().trim());
                    return Outcome.failure(versionId, versionDir, downloaded, skipped, failedLinks, error);
                }
            } finally {
                if (staging != null) {
                    staging.cleanup();
                }
            }
        }

        // Stage 3: Extract overrides/ and client-overrides/ safely into versions/<versionId>/.
        int extractedOverrides = 0;
        if (!manifest.overridePrefixes().isEmpty()) {
            if (cancelled.get()) {
                return Outcome.failure(versionId, versionDir, downloaded, skipped, manualItems,
                        new AppError(ErrorType.CANCELLED, "err.install.cancelled", "cancelled"));
            }
            sink.accept(InstallProgress.idle()
                    .withPhase(InstallProgress.Phase.POST_PROCESSING)
                    .withCurrentStep(Messages.get("step.modpack.extractOverrides")));
            try {
                SafeZipExtractor.ExtractionSummary summary = zipExtractor.extractPrefixes(
                        archivePath,
                        versionDir,
                        manifest.overridePrefixes(),
                        cancelled,
                        file -> sink.accept(InstallProgress.idle()
                                .withPhase(InstallProgress.Phase.POST_PROCESSING)
                                .withCurrentStep(Messages.get("step.modpack.extractOverrides"))
                                .withCurrentFile(file)));
                if (summary.cancelled() || cancelled.get()) {
                    return Outcome.failure(versionId, versionDir, downloaded, skipped, manualItems,
                            new AppError(ErrorType.CANCELLED, "err.install.cancelled", "cancelled"));
                }
                extractedOverrides = summary.filesExtracted();
            } catch (IOException e) {
                return Outcome.failure(versionId, versionDir, downloaded, skipped, manualItems,
                        StagingArea.ioError("err.modpack.extractFailed", archivePath.getFileName().toString(), e));
            }
        }

        // Stage 4: Ensure isolated folders and launcher_profiles.json are up to date.
        try {
            MinecraftLayout.ensureBaseStructure(root, versionId, true);
        } catch (IOException e) {
            return Outcome.failure(versionId, versionDir, downloaded, skipped, manualItems,
                    StagingArea.ioError("err.io.write", versionId, e));
        }

        sink.accept(new InstallProgress(
                InstallProgress.Phase.DONE, 0, 0,
                downloaded + skipped, downloaded + skipped, "", "", null, 0L));
        logger.info("Modpack install complete: " + versionId + " (downloaded=" + downloaded
                + ", skipped=" + skipped + ", overrides=" + extractedOverrides
                + ", manual=" + manualItems.size() + ")");
        return Outcome.success(versionId, versionDir, downloaded, skipped, extractedOverrides, manualItems);
    }

    private static List<ManualDownloadItem> resolveManualItems(
            ModpackManifest manifest, Path versionDir) {
        if (manifest.manualFiles().isEmpty()) {
            return List.of();
        }
        List<ManualDownloadItem> items = new ArrayList<>(manifest.manualFiles().size());
        for (ModpackManifest.ManualEntry entry : manifest.manualFiles()) {
            Path target = versionDir.resolve(entry.relativeFolder()).toAbsolutePath().normalize();
            items.add(new ManualDownloadItem(entry.displayName(), "", entry.webUrl(), target));
        }
        return List.copyOf(items);
    }
}
