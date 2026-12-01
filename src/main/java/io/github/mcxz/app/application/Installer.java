package io.github.mcxz.app.application;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadTask;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.domain.Progress;
import io.github.mcxz.app.domain.TaskState;
import io.github.mcxz.app.download.DownloadEngine;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.StagingArea;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.runtime.JavaRuntimes;
import io.github.mcxz.app.runtime.ProcessRunner;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs an {@link InstallPlan}: download everything, then execute the steps.
 *
 * <h2>Order matters</h2>
 *
 * <ol>
 *   <li>All downloads happen first, before any step runs. Loader steps read files
 *       that downloads produce, and a processor that starts before its inputs are
 *       on disk fails in a way that looks like a corrupt download.
 *   <li>Steps run in plan order. The planner puts the vanilla version JSON first
 *       and loader steps after, so a loader never writes a version JSON that a
 *       later vanilla step would overwrite.
 *   <li>Nothing is reported as success until every expected output exists and,
 *       where a hash was published, matches.
 * </ol>
 *
 * <h2>Cancellation</h2>
 *
 * <p>Cancelling is cooperative. The flag is checked between downloads and between
 * steps; a running processor is allowed to finish rather than being killed
 * mid-write, because a half-written jar in the game directory is worse than a few
 * wasted seconds.
 */
public final class Installer {

    /** How long one processor may run before it is considered hung. */
    private static final long PROCESSOR_TIMEOUT_SECONDS = 600;

    private final DownloadEngine engine;
    private final ProcessRunner processRunner;
    private final AppLogger logger;

    public Installer(DownloadEngine engine, ProcessRunner processRunner, AppLogger logger) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.processRunner = Objects.requireNonNull(processRunner, "processRunner");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * The outcome of running a plan.
     *
     * @param ok whether the install fully succeeded
     * @param gameDirectory the directory that was installed into
     * @param warnings non-fatal observations worth showing
     * @param error the failure, when {@code ok} is false
     * @param installedFiles files confirmed present after the run
     */
    public record Outcome(
            boolean ok,
            Path gameDirectory,
            List<Note> warnings,
            AppError error,
            int installedFiles) {

        public Outcome {
            warnings = List.copyOf(warnings);
        }

        static Outcome success(Path dir, List<Note> warnings, int files) {
            return new Outcome(true, dir, warnings, null, files);
        }

        static Outcome failure(Path dir, List<Note> warnings, AppError error, int files) {
            return new Outcome(false, dir, warnings, error, files);
        }
    }

    /**
     * Executes a plan.
     *
     * @param plan the plan to run
     * @param progress receives aggregate progress snapshots
     * @param cancelled set by the UI to request cancellation
     * @return the outcome; never throws for an install-level failure
     */
    public Outcome execute(
            InstallPlan plan,
            java.util.function.Consumer<InstallProgress> progress,
            AtomicBoolean cancelled) {

        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(cancelled, "cancelled");
        java.util.function.Consumer<InstallProgress> sink =
                progress == null ? ignored -> { } : progress;

        Path root = plan.gameDirectory();
        List<Note> warnings = new ArrayList<>();
        GameDirectory gameDirectory;
        try {
            gameDirectory = GameDirectory.open(root);
        } catch (IOException e) {
            return Outcome.failure(root, warnings,
                    new AppError(ErrorType.INVALID_TARGET_DIRECTORY,
                            "err.install.gameDirectoryUnusable",
                            e.getClass().getSimpleName() + ": " + e.getMessage(), e), 0);
        } catch (IllegalArgumentException e) {
            return Outcome.failure(root, warnings,
                    new AppError(ErrorType.INVALID_TARGET_DIRECTORY,
                            "err.install.gameDirectoryUnusable", e.getMessage(), e), 0);
        }

        StagingArea staging = null;
        try {
            Files.createDirectories(root);
            staging = StagingArea.create(root);
        } catch (StagingArea.InstallBusyException e) {
            // Not a disk failure: another install owns this directory, and retrying
            // now would fail identically. Reported as a conflict the user can resolve.
            logger.error("Another install process is already using " + root);
            return Outcome.failure(root, warnings,
                    new AppError(ErrorType.TARGET_CONFLICT,
                            "err.install.directoryBusy",
                            Messages.english("err.install.directoryBusyHint") + " " + root, e), 0);
        } catch (IOException e) {
            return Outcome.failure(root, warnings, StagingArea.ioError("err.io.createTempDirectory", e), 0);
        }

        try {
            if (JavaRuntimes.checkInstallerRuntime(plan.requiredJavaMajor()).isPresent()) {
                return Outcome.failure(root, warnings,
                        JavaRuntimes.checkInstallerRuntime(plan.requiredJavaMajor()).orElseThrow(), 0);
            }
            JavaRuntimes.gameRuntimeWarning(plan.requiredJavaMajor()).ifPresent(warnings::add);

            // 1. Downloads.
            List<ManagedFile> downloadable = plan.files().stream()
                    .filter(ManagedFile::isDownloadable)
                    .toList();
            Map<String, DownloadTask> tasks = createTasks(downloadable);
            sink.accept(new InstallProgress(InstallProgress.Phase.DOWNLOADING, 0,
                    plan.totalDownloadBytes(), 0, tasks.size(), "", "", null));

            long startNanos = System.nanoTime();
            var lastProgressEmit = new java.util.concurrent.atomic.AtomicLong(
                    startNanos - 100_000_000L);
            var activeFile = new java.util.concurrent.atomic.AtomicReference<>("");
            Object speedLock = new Object();
            long[] speedSample = new long[] {startNanos, 0L, 0L}; // [lastSampleNanos, lastNetBytes, smoothedBps]
            DownloadEngine.BatchResult batch = engine.downloadAll(
                    downloadable, gameDirectory, staging, tasks, cancelled, fileName -> {
                        if (fileName != null && !fileName.isBlank()) {
                            activeFile.set(fileName);
                        }
                        long now = System.nanoTime();
                        long prev = lastProgressEmit.get();
                        if (now - prev >= 100_000_000L && lastProgressEmit.compareAndSet(prev, now)) {
                            long bps;
                            synchronized (speedLock) {
                                long netBytes = engine.activeTransferredBytes();
                                long elapsedNanos = now - speedSample[0];
                                if (elapsedNanos >= 250_000_000L) {
                                    long delta = Math.max(0L, netBytes - speedSample[1]);
                                    long instant = (long) (delta * 1_000_000_000.0 / elapsedNanos);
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

            InstallProgress afterDownloads = InstallProgress.idle()
                    .withPhase(InstallProgress.Phase.DOWNLOADING)
                    .withTasks(tasks.values());
            sink.accept(afterDownloads);

            if (cancelled.get()) {
                return Outcome.failure(root, warnings,
                        new AppError(ErrorType.CANCELLED, "err.install.cancelled", "the operation was cancelled"),
                        batch.completed().size() + batch.skipped().size());
            }
            if (!batch.failures().isEmpty()) {
                Map.Entry<String, AppError> first = batch.failures().entrySet().iterator().next();
                AppError error = first.getValue();
                // The first failure is reported verbatim; the rest only as a count,
                // because a wall of near-identical timeouts hides the useful one.
                AppError failure = batch.failures().size() == 1
                        ? new AppError(error.type(), error.messageKey(), error.args(),
                                first.getKey() + ": " + error.detail(), error.cause())
                        : new AppError(error.type(), "err.install.failedFiles",
                                List.of(batch.failures().size()),
                                first.getKey() + ": "
                                        + error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH),
                                error.cause());
                logger.error(batch.failures().size() + " files failed to download; aborting the install");
                return Outcome.failure(root, warnings, failure,
                        batch.completed().size() + batch.skipped().size());
            }

            // 2. Steps.
            int stepIndex = 0;
            for (InstallPlan.InstallStep step : plan.steps()) {
                if (cancelled.get()) {
                    return Outcome.failure(root, warnings,
                            new AppError(ErrorType.CANCELLED, "err.install.cancelled", "the operation was cancelled"),
                            plan.files().size());
                }
                stepIndex++;
                InstallProgress.Phase phase = step instanceof InstallPlan.ProcessorStep
                        ? InstallProgress.Phase.POST_PROCESSING
                        : InstallProgress.Phase.VERIFYING;
                String stepLabel = "(" + stepIndex + "/" + plan.steps().size() + ") " + step.describe();
                sink.accept(afterDownloads.withPhase(phase).withCurrentStep(stepLabel));
                logger.info("Step " + stepIndex + "/" + plan.steps().size() + ": " + step.describeEnglish());

                AppError stepError = runStep(step, gameDirectory, staging, plan);
                if (stepError != null) {
                    return Outcome.failure(root, warnings, stepError, plan.files().size());
                }
            }

            // Initialize standard .minecraft directory layout, isolation folders,
            // and non-destructive launcher_profiles.json for external launchers.
            try {
                io.github.mcxz.app.filesystem.MinecraftLayout.ensureBaseStructure(
                        root, plan.versionId(), plan.isolated());
                io.github.mcxz.app.filesystem.MinecraftLayout.ensureLauncherProfiles(
                        root, plan.versionId(), plan.isolated(), staging);
            } catch (IOException e) {
                return Outcome.failure(root, warnings,
                        StagingArea.ioError("err.io.write", "launcher_profiles.json", e),
                        plan.files().size());
            }

            // 3. Verification. Nothing above proves the install is usable; only
            // this does.
            sink.accept(afterDownloads.withPhase(InstallProgress.Phase.VERIFYING)
                    .withCurrentStep(Messages.get("step.verify")));
            AppError verifyError = InstallVerifier.verify(plan, gameDirectory);
            if (verifyError != null) {
                return Outcome.failure(root, warnings, verifyError, plan.files().size());
            }

            sink.accept(new InstallProgress(InstallProgress.Phase.DONE,
                    afterDownloads.bytesDone(), afterDownloads.bytesTotal(),
                    afterDownloads.filesDone(), afterDownloads.filesTotal(), "", "", null));
            logger.info("Install complete: " + plan.versionId() + " -> " + root);
            return Outcome.success(root, warnings, plan.files().size());
        } finally {
            if (staging != null) {
                staging.cleanup();
            }
        }
    }

    private Map<String, DownloadTask> createTasks(List<ManagedFile> files) {
        Map<String, DownloadTask> tasks = new ConcurrentHashMap<>();
        for (ManagedFile file : files) {
            tasks.put(file.deduplicationKey(), new DownloadTask(file.relativePath(), file));
        }
        return tasks;
    }

    /**
     * Runs one plan step.
     *
     * @return an error when the step failed, otherwise {@code null}
     */
    private AppError runStep(
            InstallPlan.InstallStep step,
            GameDirectory gameDirectory,
            StagingArea staging,
            InstallPlan plan) {

        if (step instanceof InstallPlan.WriteTextStep write) {
            Path target = gameDirectory.resolve(write.relativePath());
            try {
                // When installing a mod loader into a shared multi-version .minecraft,
                // keep an already-valid vanilla version JSON intact instead of clobbering
                // launcher-specific metadata fields.
                String vanillaJson = "versions/" + plan.minecraftVersion() + "/"
                        + plan.minecraftVersion() + ".json";
                if (plan.loader().isModLoader()
                        && write.relativePath().equals(vanillaJson)
                        && Files.isRegularFile(target)
                        && plan.minecraftVersion().equals(InstallVerifier.readVersionId(target))) {
                    return null;
                }
                Files.createDirectories(target.getParent());
                byte[] bytes = write.content().getBytes(StandardCharsets.UTF_8);
                Path temp = staging.tempFileFor(write.relativePath());
                Files.write(temp, bytes);
                StagingArea.commit(temp, target);
                return null;
            } catch (IOException e) {
                return StagingArea.ioError("err.io.write", write.relativePath(), e);
            }
        }

        if (step instanceof InstallPlan.VerifyStep verify) {
            List<String> missing = new ArrayList<>();
            for (ManagedFile file : verify.required()) {
                if (!Files.isRegularFile(gameDirectory.resolve(file.relativePath()))) {
                    missing.add(file.relativePath());
                }
            }
            if (missing.isEmpty()) {
                return null;
            }
            return new AppError(ErrorType.VERIFICATION_FAILED,
                    "err.install.missingFile",
                    String.join(", ", missing));
        }

        if (step instanceof InstallPlan.ProcessorStep processor) {
            return runProcessor(processor, gameDirectory, staging);
        }

        if (step instanceof InstallPlan.MaterializeAssetsStep materialize) {
            return runMaterializeAssets(materialize, gameDirectory);
        }

        // A new step type was added without teaching the executor about it. Fail
        // loudly rather than silently skipping part of an install.
        return new AppError(ErrorType.INTERNAL_ERROR,
                "err.install.unknownStep",
                step.getClass().getName() + " / " + step.describe());
    }

    /**
     * Runs the legacy asset copy step.
     *
     * <p>The copying itself lives in {@link io.github.mcxz.app.filesystem.LegacyAssets}
     * so it can be tested without a download layer.
     *
     * @param materialize the step
     * @param gameDirectory the target directory
     * @return an error if any object could not be placed, otherwise {@code null}
     */
    private AppError runMaterializeAssets(
            InstallPlan.MaterializeAssetsStep materialize,
            GameDirectory gameDirectory) {

        io.github.mcxz.app.filesystem.LegacyAssets.Summary summary =
                new io.github.mcxz.app.filesystem.LegacyAssets(logger)
                        .materialize(materialize, gameDirectory.root());
        if (summary.ok()) {
            return null;
        }
        List<String> failures = summary.failures();
        return new AppError(ErrorType.LOCAL_IO_ERROR,
                "err.install.materializeAssets",
                String.join(", ", failures.subList(0, Math.min(failures.size(), 6)))
                        + (failures.size() > 6 ? ", ..." : ""));
    }

    private AppError runProcessor(
            InstallPlan.ProcessorStep processor,
            GameDirectory gameDirectory,
            StagingArea staging) {

        Path workingDirectory = gameDirectory.root();
        Path mainJar = gameDirectory.resolve(processor.mainJarPath());
        if (!Files.isRegularFile(mainJar)) {
            return new AppError(ErrorType.VERIFICATION_FAILED,
                    "err.install.componentMissing",
                    Messages.english("err.install.componentNotFound", processor.mainJarPath()));
        }

        String mainClass;
        try {
            mainClass = readMainClass(mainJar);
        } catch (IOException e) {
            return StagingArea.ioError("err.io.readManifest", processor.mainJarPath(), e);
        }
        if (mainClass == null || mainClass.isBlank()) {
            return new AppError(ErrorType.LOADER_INSTALL_FAILED,
                    "err.install.componentNoMainClass",
                    Messages.english("err.install.componentNoMainClassDetail", processor.mainJarPath()));
        }

        List<Path> classpath = new ArrayList<>();
        classpath.add(mainJar);
        for (String entry : processor.classpath()) {
            Path jar = gameDirectory.resolve(entry);
            if (Files.isRegularFile(jar)) {
                classpath.add(jar);
            }
        }

        Path extracted = null;
        try {
            List<String> arguments = new ArrayList<>();
            boolean needsPatch = processor.needsArchiveExtraction();
            if (needsPatch) {
                InstallPlan.JarEntryExtraction extraction = processor.archiveExtraction();
                if (extraction == null) {
                    return new AppError(ErrorType.INTERNAL_ERROR,
                            "err.install.missingDataEntry",
                            Messages.english("err.install.noArchiveEntry", processor.processorName(),
                                    InstallPlan.ProcArg.BinPatch.class.getSimpleName()));
                }
                Path archive = gameDirectory.resolve(extraction.archiveRelativePath());
                if (!Files.isRegularFile(archive)) {
                    return new AppError(ErrorType.VERIFICATION_FAILED,
                            "err.install.installerMissing",
                            Messages.english("err.install.installerNotFound", extraction.archiveRelativePath()));
                }
                extracted = staging.directory().resolve(extraction.fileName());
                try (InputStream in = openEntry(archive, extraction.entry())) {
                    if (in == null) {
                        return new AppError(ErrorType.LOADER_INSTALL_FAILED,
                                "err.install.installerIncomplete",
                                Messages.english("err.install.installerEntryMissing",
                                        extraction.archiveRelativePath(), extraction.entry()));
                    }
                    Files.createDirectories(extracted.getParent());
                    Files.copy(in, extracted, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }

            for (InstallPlan.ProcArg argument : processor.arguments()) {
                if (argument instanceof InstallPlan.ProcArg.Literal literal) {
                    arguments.add(literal.value());
                } else if (argument instanceof InstallPlan.ProcArg.GameFile file) {
                    arguments.add(gameDirectory.resolve(file.relativePath()).toAbsolutePath().toString());
                } else if (argument instanceof InstallPlan.ProcArg.BinPatch) {
                    if (extracted == null) {
                        return new AppError(ErrorType.INTERNAL_ERROR,
                                "err.install.missingDataEntry",
                                Messages.english("err.install.binPatchNotExtracted", processor.processorName()));
                    }
                    arguments.add(extracted.toAbsolutePath().toString());
                }
            }

            ProcessRunner.Result result = processRunner.runJava(
                    processor.processorName(),
                    JavaRuntimes.currentJavaExecutable(),
                    workingDirectory,
                    classpath,
                    mainClass,
                    arguments,
                    PROCESSOR_TIMEOUT_SECONDS);
            if (result == null) {
                return new AppError(ErrorType.LOADER_INSTALL_FAILED,
                        "err.install.spawnFailed",
                        Messages.english("err.install.spawnFailed", processor.processorName())
                                + ": the java process could not be created");
            }
            if (result.timedOut() || result.exitCode() != 0) {
                return ProcessRunner.failure(processor.processorName(), result);
            }
            return null;
        } catch (IOException e) {
            return StagingArea.ioError("err.io.runProcessor", processor.processorName(), e);
        } finally {
            if (extracted != null) {
                try {
                    Files.deleteIfExists(extracted);
                } catch (IOException ignored) {
                    // The staging directory is cleaned up wholesale afterwards.
                }
            }
        }
    }

    /** Reads {@code Main-Class} from a jar manifest. */
    private static String readMainClass(Path jar) throws IOException {
        try (java.util.jar.JarFile file = new java.util.jar.JarFile(jar.toFile())) {
            java.util.jar.Manifest manifest = file.getManifest();
            if (manifest == null) {
                return null;
            }
            return manifest.getMainAttributes().getValue("Main-Class");
        }
    }

    /** Opens a jar entry, tolerating the leading slash Forge profiles use. */
    private static InputStream openEntry(Path archive, String entryName)
            throws IOException {
        java.util.jar.JarFile file = new java.util.jar.JarFile(archive.toFile());
        String name = entryName.startsWith("/") ? entryName.substring(1) : entryName;
        java.util.jar.JarEntry entry = file.getJarEntry(name);
        if (entry == null) {
            file.close();
            return null;
        }
        // The stream must outlive the jar file; wrap it so both close together.
        return new java.io.FilterInputStream(file.getInputStream(entry)) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    file.close();
                }
            }
        };
    }
}
