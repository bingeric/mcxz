package io.github.mcxz.app.application;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.download.DownloadEngine;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.filesystem.StagingArea;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.MinecraftVersion;
import io.github.mcxz.app.domain.VersionType;
import io.github.mcxz.app.loader.LoaderOptions;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderRegistry;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.UnsupportedVersionException;
import io.github.mcxz.app.metadata.AssetIndexFile;
import io.github.mcxz.app.metadata.MetadataService;
import io.github.mcxz.app.metadata.VersionJson;
import io.github.mcxz.app.metadata.VersionManifest;
import io.github.mcxz.app.modpack.ModpackInstaller;
import io.github.mcxz.app.modpack.ModpackManifest;
import io.github.mcxz.app.modpack.ModpackParser;
import io.github.mcxz.app.resource.DependencyResolver;
import io.github.mcxz.app.resource.PlatformId;
import io.github.mcxz.app.resource.ResourceInstaller;
import io.github.mcxz.app.resource.ResourcePlatform;
import io.github.mcxz.app.resource.ResourceType;
import io.github.mcxz.app.resource.ResourceVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The use cases the UI is allowed to call.
 *
 * <p>This is the seam between the GUI and everything else. The UI asks questions
 * ("which versions exist?", "what would installing this do?") and issues one
 * command ("install it"). It never reaches into the metadata, download or loader
 * layers directly, which is what keeps the HTTP client, the mirror rules and the
 * loader quirks out of the JavaFX code.
 *
 * <p>Every method here is safe to call from a background thread. The UI wraps
 * them in a {@link java.util.concurrent.ExecutorService}; nothing here touches
 * JavaFX.
 */
public final class AppService {

    private final MetadataService metadata;
    private final LoaderRegistry loaders;
    private final InstallPlanner planner;
    private final Installer installer;
    private final io.github.mcxz.app.logging.AppLogger logger;
    private final Runnable extraCacheInvalidator;
    private final Map<PlatformId, ResourcePlatform> resourcePlatforms;
    private final DependencyResolver dependencyResolver;
    private final ResourceInstaller resourceInstaller;
    private final ModpackInstaller modpackInstaller;
    private final DownloadEngine downloadEngine;

    public AppService(
            MetadataService metadata,
            LoaderRegistry loaders,
            InstallPlanner planner,
            Installer installer,
            io.github.mcxz.app.logging.AppLogger logger) {
        this(metadata, loaders, planner, installer, logger, () -> { });
    }

    public AppService(
            MetadataService metadata,
            LoaderRegistry loaders,
            InstallPlanner planner,
            Installer installer,
            io.github.mcxz.app.logging.AppLogger logger,
            Runnable extraCacheInvalidator) {
        this(metadata, loaders, planner, installer, logger, extraCacheInvalidator,
                Map.of(), new DependencyResolver(), null, null, null);
    }

    public AppService(
            MetadataService metadata,
            LoaderRegistry loaders,
            InstallPlanner planner,
            Installer installer,
            io.github.mcxz.app.logging.AppLogger logger,
            Runnable extraCacheInvalidator,
            Map<PlatformId, ResourcePlatform> resourcePlatforms,
            DependencyResolver dependencyResolver,
            ResourceInstaller resourceInstaller,
            ModpackInstaller modpackInstaller,
            DownloadEngine downloadEngine) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.loaders = Objects.requireNonNull(loaders, "loaders");
        this.planner = Objects.requireNonNull(planner, "planner");
        this.installer = Objects.requireNonNull(installer, "installer");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.extraCacheInvalidator = extraCacheInvalidator == null ? () -> { } : extraCacheInvalidator;
        this.resourcePlatforms = resourcePlatforms == null ? Map.of() : Map.copyOf(resourcePlatforms);
        this.dependencyResolver = dependencyResolver == null ? new DependencyResolver() : dependencyResolver;
        this.resourceInstaller = resourceInstaller;
        this.modpackInstaller = modpackInstaller;
        this.downloadEngine = downloadEngine;
    }

    /**
     * Lists Minecraft versions.
     *
     * @param includeSnapshots whether snapshots and old builds are included
     * @param preferMirror whether to try the mirror first
     * @return the versions, newest first
     * @throws MetadataService.MetadataFetchException when the manifest is unreachable
     */
    public List<MinecraftVersion> listMinecraftVersions(
            boolean includeSnapshots, boolean preferMirror)
            throws MetadataService.MetadataFetchException {
        VersionManifest manifest = metadata.loadManifest(preferMirror);
        List<MinecraftVersion> result = new ArrayList<>();
        for (MinecraftVersion version : manifest.versions()) {
            if (includeSnapshots || version.type() == VersionType.RELEASE) {
                result.add(version);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Lists loader versions that can be installed on a Minecraft version.
     *
     * <p>A loader with no builds for that game version is not an error: it
     * returns an empty list, which the UI shows as "unavailable".
     *
     * @param loader the loader; {@link LoaderId#VANILLA} yields an empty list
     * @throws AppServiceException when the loader's metadata cannot be reached
     */
    public List<LoaderVersion> listLoaderVersions(LoaderId loader, String minecraftVersion)
            throws AppServiceException {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        if (!loader.isModLoader()) {
            return List.of();
        }
        LoaderProvider provider = loaders.find(loader).orElseThrow(() ->
                new AppServiceException(new AppError(
                        ErrorType.NOT_FOUND,
                        "err.loader.unsupported", loader.id() + " is not registered")));
        try {
            return provider.listVersions(minecraftVersion);
        } catch (IOException e) {
            throw new AppServiceException(loaderError(loader, e));
        }
    }

    /**
     * Builds an install plan without touching the target directory.
     *
     * <p>This is what the confirm dialog shows: the user sees the version id, the
     * number of files and the download size before anything is written.
     *
     * @param gameDirectory absolute target directory
     * @param minecraftVersion the base game version
     * @param loader the loader, or {@link LoaderId#VANILLA}
     * @param loaderVersion the loader version, empty for vanilla
     * @param preferMirror whether to prefer the mirror
     * @throws AppServiceException on metadata failure or an unsupported combination
     */
    public InstallPlanner.Planned plan(
            Path gameDirectory,
            String minecraftVersion,
            LoaderId loader,
            String loaderVersion,
            boolean preferMirror)
            throws AppServiceException {
        return plan(gameDirectory, minecraftVersion, loader, loaderVersion, preferMirror,
                LoaderOptions.none());
    }

    /**
     * Builds an installation plan that also carries the user's optional loader choices.
     *
     * <p>Same contract as the five-argument form; the extra parameter only reaches the
     * loader provider, which decides whether it can honour it. A loader with no
     * companion API ignores it.
     *
     * @param gameDirectory absolute target directory
     * @param minecraftVersion the base game version
     * @param loader the loader, or {@link LoaderId#VANILLA}
     * @param loaderVersion the loader version, empty for vanilla
     * @param preferMirror whether to prefer the mirror
     * @param options the user's optional loader choices; {@code null} means none
     * @throws AppServiceException on metadata failure or an unsupported combination
     */
    public InstallPlanner.Planned plan(
            Path gameDirectory,
            String minecraftVersion,
            LoaderId loader,
            String loaderVersion,
            boolean preferMirror,
            LoaderOptions options)
            throws AppServiceException {

        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        Objects.requireNonNull(loader, "loader");
        LoaderOptions effective = options == null ? LoaderOptions.none() : options;

        try {
            MinecraftVersion version = findVersion(minecraftVersion, preferMirror);
            VersionJson versionJson = metadata.loadVersionJson(version, preferMirror);
            AssetIndexFile assetIndex = null;
            if (versionJson.assetIndex() != null && versionJson.assetIndex().hasUrl()) {
                assetIndex = metadata.loadAssetIndex(versionJson.assetIndex(), preferMirror);
            } else {
                logger.warn("Version " + minecraftVersion
                + " has no asset index; in-game sound may be missing");
            }

            LoaderProvider provider = null;
            LoaderProvider.LoaderAddition addition = null;
            if (loader.isModLoader()) {
                provider = loaders.find(loader).orElseThrow(() -> new AppServiceException(
                        new AppError(ErrorType.NOT_FOUND, "err.loader.unsupported",
                                loader.id() + " is not registered")));
                List<LoaderVersion> available = provider.listVersions(minecraftVersion);
                String chosen = requireAvailableVersion(loader, minecraftVersion,
                        loaderVersion, available);
                addition = provider.prepare(minecraftVersion, chosen, effective);
                loaderVersion = chosen;
            }

            String customId = effective.customVersionId();
            if (!customId.isEmpty() && !io.github.mcxz.app.filesystem.GameDirectory.isValidVersionId(customId)) {
                throw new AppServiceException(new AppError(
                        ErrorType.INVALID_TARGET_DIRECTORY,
                        "err.install.invalidVersionName",
                        List.of(customId),
                        "invalid custom version id: " + customId));
            }

            return planner.plan(gameDirectory, minecraftVersion, versionJson,
                    rawJsonOf(versionJson), assetIndex, loader, provider, loaderVersion,
                    addition, effective.versionIsolation(), customId);
        } catch (MetadataService.MetadataFetchException e) {
            throw new AppServiceException(e.error());
        } catch (UnsupportedVersionException e) {
            throw new AppServiceException(AppError.translated(
                    ErrorType.INCOMPATIBLE_VERSION,
                    "err.loader.versionNotSupported",
                    loader.displayName(),
                    loaderVersion == null ? "" : loaderVersion,
                    minecraftVersion));
        } catch (IOException e) {
            throw new AppServiceException(loaderError(loader, e));
        }
    }

    /**
     * Whether the chosen loader offers a companion API mod for that game version.
     *
     * <p>Exposed so the UI can decide whether to show the checkbox at all: offering a
     * checked box for an artifact that does not exist would promise the user something
     * the resulting plan cannot deliver.
     *
     * @param loader the loader
     * @param minecraftVersion the base game version
     * @return whether a companion API mod can be installed with it
     */
    public boolean hasCompanionApi(LoaderId loader, String minecraftVersion) {
        if (loader == null || minecraftVersion == null || !loader.isModLoader()) {
            return false;
        }
        return loaders.find(loader)
                .filter(LoaderProvider::hasCompanionApi)
                .map(provider -> provider.hasCompanionApiFor(minecraftVersion))
                .orElse(false);
    }

    /**
     * Confirms a loader version is installable, so a typo in the UI is caught
     * before a plan is built from it.
     */
    private String requireAvailableVersion(
            LoaderId loader,
            String minecraftVersion,
            String requested,
            List<LoaderVersion> available) throws UnsupportedVersionException {

        if (available.isEmpty()) {
            throw new UnsupportedVersionException(loader.id(), minecraftVersion,
                    requested == null ? "" : requested,
                    Messages.english("err.loader.noVersionFor", loader.displayName(), minecraftVersion));
        }
        String wanted = requested == null ? "" : requested.trim();
        if (wanted.isEmpty()) {
            // The caller did not choose; the provider's list is ordered by
            // preference, so the first entry is the documented default.
            return available.get(0).version();
        }
        for (LoaderVersion candidate : available) {
            if (candidate.version().equals(wanted)) {
                return candidate.version();
            }
        }
        throw new UnsupportedVersionException(loader.id(), minecraftVersion, wanted,
                Messages.english("err.loader.versionNotSupported", loader.displayName(), wanted, minecraftVersion));
    }

    private MinecraftVersion findVersion(String id, boolean preferMirror)
            throws MetadataService.MetadataFetchException, AppServiceException {
        VersionManifest manifest = metadata.loadManifest(preferMirror);
        for (MinecraftVersion version : manifest.versions()) {
            if (version.id().equals(id)) {
                return version;
            }
        }
        throw new AppServiceException(new AppError(
                ErrorType.NOT_FOUND,
                "err.loader.unknownVersion",
                List.of(id),
                "not present in the version manifest"));
    }

    private String rawJsonOf(VersionJson json) {
        // MetadataService caches the exact text it parsed; the version JSON is
        // written to disk byte-for-byte so a launcher sees no difference between
        // this install and an official one.
        return metadata.cachedVersionJsonText(json);
    }

    /**
     * Executes a plan.
     *
     * @param plan the plan from {@link #plan}
     * @param progress receives progress snapshots from arbitrary threads
     * @param cancelled set to request cancellation
     * @return the outcome
     */
    public Installer.Outcome install(
            InstallPlan plan,
            java.util.function.Consumer<InstallProgress> progress,
            java.util.concurrent.atomic.AtomicBoolean cancelled) {
        logger.info("Starting install of " + plan.versionId() + " into " + plan.gameDirectory());
        return installer.execute(plan, progress, cancelled);
    }

    /** Drops cached metadata, e.g. after a network failure and a retry. */
    public void resetMetadataCache() {
        metadata.invalidate();
        extraCacheInvalidator.run();
    }

    /**
     * Returns the standard version ID that will be generated when the user leaves
     * the custom version name blank.
     */
    public String defaultVersionId(String minecraftVersion, LoaderId loader, String loaderVersion) {
        if (minecraftVersion == null || minecraftVersion.isBlank()) {
            return "";
        }
        if (loader == null || !loader.isModLoader()) {
            return minecraftVersion;
        }
        if (loaderVersion == null || loaderVersion.isBlank()) {
            return "";
        }
        return loaders.find(loader)
                .map(provider -> provider.resultingVersionId(minecraftVersion, loaderVersion))
                .orElse(minecraftVersion);
    }

    /** Lists installed versions under {@code gameDirectory/versions/} with parsed metadata. */
    public List<io.github.mcxz.app.filesystem.InstalledVersion> listInstalledVersions(Path gameDirectory) {
        return io.github.mcxz.app.filesystem.MinecraftLayout.listInstalledVersionDetails(gameDirectory);
    }

    /** Deletes one installed version directory and removes its launcher profile entry. */
    public void deleteInstalledVersion(Path gameDirectory, String versionId) throws AppServiceException {
        try {
            io.github.mcxz.app.filesystem.MinecraftLayout.deleteInstalledVersion(gameDirectory, versionId);
            logger.info("Deleted installed version: " + versionId + " from " + gameDirectory);
        } catch (IllegalArgumentException e) {
            throw new AppServiceException(new AppError(
                    ErrorType.INVALID_TARGET_DIRECTORY,
                    "err.install.invalidVersionName",
                    List.of(versionId == null ? "" : versionId),
                    e.getMessage(), e));
        } catch (IOException e) {
            throw new AppServiceException(
                    io.github.mcxz.app.filesystem.StagingArea.ioError("err.io.deleteVersion", versionId, e));
        }
    }

    // ------------------------------------------------------------------
    // Community resources (Modrinth / CurseForge) & Modpacks
    // ------------------------------------------------------------------

    public boolean isResourcePlatformAvailable(PlatformId id) {
        ResourcePlatform platform = resourcePlatforms.get(id);
        return platform != null && platform.isAvailable();
    }

    public String resourcePlatformUnavailableReasonKey(PlatformId id) {
        ResourcePlatform platform = resourcePlatforms.get(id);
        if (platform == null) {
            return "resource.curseforge.unavailable";
        }
        return platform.unavailableReasonKey();
    }

    public ResourcePlatform.SearchResult searchResources(
            PlatformId platformId, ResourcePlatform.SearchQuery query) throws AppServiceException {
        ResourcePlatform platform = requirePlatform(platformId);
        try {
            return platform.search(query);
        } catch (ResourcePlatform.PlatformException e) {
            throw new AppServiceException(e.error());
        }
    }

    public List<ResourceVersion> listResourceVersions(
            PlatformId platformId, String projectId, String minecraftVersion, LoaderId loader)
            throws AppServiceException {
        ResourcePlatform platform = requirePlatform(platformId);
        try {
            return platform.listVersions(projectId, minecraftVersion, loader);
        } catch (ResourcePlatform.PlatformException e) {
            throw new AppServiceException(e.error());
        }
    }

    public DependencyResolver.ResolutionResult resolveResourceDependencies(
            PlatformId platformId,
            ResourceVersion version,
            String minecraftVersion,
            LoaderId loader) throws AppServiceException {
        ResourcePlatform platform = requirePlatform(platformId);
        return dependencyResolver.resolve(platform, version, minecraftVersion, loader);
    }

    public ResourceInstaller.Outcome installResources(
            Path gameDirectory,
            InstalledVersion targetVersion,
            ResourceType type,
            List<ResourceVersion.FileEntry> files,
            Consumer<InstallProgress> progress,
            AtomicBoolean cancelled) {
        if (resourceInstaller == null) {
            return ResourceInstaller.Outcome.failure(
                    gameDirectory,
                    new AppError(ErrorType.INTERNAL_ERROR, "err.internal", "ResourceInstaller not wired"),
                    List.of());
        }
        return resourceInstaller.install(gameDirectory, targetVersion, type, files, progress, cancelled);
    }

    public ModpackManifest inspectModpack(Path archiveFile) throws AppServiceException {
        try {
            return ModpackParser.inspect(archiveFile);
        } catch (ModpackParser.ModpackException e) {
            throw new AppServiceException(e.error());
        }
    }

    public ModpackInstaller.Outcome installLocalModpack(
            Path gameDirectory,
            Path archiveFile,
            String customVersionId,
            boolean preferMirror,
            Consumer<InstallProgress> progress,
            AtomicBoolean cancelled) {
        if (modpackInstaller == null) {
            return ModpackInstaller.Outcome.failure(
                    "", gameDirectory, 0, 0, List.of(),
                    new AppError(ErrorType.INTERNAL_ERROR, "err.internal", "ModpackInstaller not wired"));
        }
        return modpackInstaller.install(
                gameDirectory,
                archiveFile,
                customVersionId,
                preferMirror,
                (dir, mcVersion, loader, loaderVer, verId, mirror, sink, cancel) -> {
                    try {
                        InstallPlanner.Planned planned = plan(
                                dir,
                                mcVersion,
                                loader,
                                loaderVer,
                                mirror,
                                new LoaderOptions(false, true, verId));
                        return install(planned.plan(), sink, cancel);
                    } catch (AppServiceException e) {
                        return new Installer.Outcome(false, dir, List.of(), e.error(), 0);
                    }
                },
                progress,
                cancelled);
    }

    /**
     * Downloads an online modpack archive (e.g. from Modrinth) into a temporary
     * directory, installs it via {@link #installLocalModpack}, and cleans up the archive.
     */
    public ModpackInstaller.Outcome installOnlineModpack(
            Path gameDirectory,
            ResourceVersion modpackVersion,
            String customVersionId,
            boolean preferMirror,
            Consumer<InstallProgress> progress,
            AtomicBoolean cancelled) {
        if (modpackInstaller == null || downloadEngine == null) {
            return ModpackInstaller.Outcome.failure(
                    "", gameDirectory, 0, 0, List.of(),
                    new AppError(ErrorType.INTERNAL_ERROR, "err.internal", "ModpackInstaller not wired"));
        }
        Optional<ResourceVersion.FileEntry> primaryOpt = modpackVersion.primaryFile();
        if (primaryOpt.isEmpty() || !primaryOpt.get().hasDirectDownload()) {
            return ModpackInstaller.Outcome.failure(
                    "", gameDirectory, 0, 0, List.of(),
                    new AppError(ErrorType.NOT_FOUND, "err.resource.noFiles",
                            "modpack version has no direct download file"));
        }
        ResourceVersion.FileEntry archiveEntry = primaryOpt.get();
        String safeArchiveName = archiveEntry.fileName().replaceAll("[^A-Za-z0-9._-]", "_");
        if (safeArchiveName.isBlank()) {
            safeArchiveName = "modpack.mrpack";
        }

        Path tempRoot = null;
        StagingArea staging = null;
        try {
            tempRoot = Files.createTempDirectory("mcxz-modpack-");
            GameDirectory tempGd = GameDirectory.open(tempRoot);
            staging = StagingArea.create(tempRoot);
            ManagedFile archiveFile = new ManagedFile(
                    safeArchiveName, archiveEntry.integrity(), archiveEntry.downloadUrl(), false);
            if (progress != null) {
                progress.accept(InstallProgress.idle()
                        .withPhase(InstallProgress.Phase.DOWNLOADING)
                        .withCurrentStep(Messages.get("step.modpack.downloadArchive", archiveEntry.fileName())));
            }
            DownloadEngine.BatchResult batch = downloadEngine.downloadAll(
                    List.of(archiveFile), tempGd, staging, null, cancelled);
            staging.cleanup();
            staging = null;

            if (cancelled.get()) {
                return ModpackInstaller.Outcome.failure(
                        "", gameDirectory, 0, 0, List.of(),
                        new AppError(ErrorType.CANCELLED, "err.install.cancelled", "cancelled"));
            }
            if (!batch.ok()) {
                AppError err = batch.failures().values().iterator().next();
                return ModpackInstaller.Outcome.failure("", gameDirectory, 0, 0, List.of(), err);
            }
            Path downloadedArchive = tempRoot.resolve(safeArchiveName);
            return installLocalModpack(
                    gameDirectory, downloadedArchive, customVersionId, preferMirror, progress, cancelled);
        } catch (IOException e) {
            return ModpackInstaller.Outcome.failure(
                    "", gameDirectory, 0, 0, List.of(),
                    StagingArea.ioError("err.io.createTempDirectory", e));
        } finally {
            if (staging != null) {
                staging.cleanup();
            }
            if (tempRoot != null) {
                try (var walk = Files.walk(tempRoot)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                            // Best-effort temp cleanup.
                        }
                    });
                } catch (IOException ignored) {
                    // Best-effort temp cleanup.
                }
            }
        }
    }

    private ResourcePlatform requirePlatform(PlatformId platformId) throws AppServiceException {
        ResourcePlatform platform = resourcePlatforms.get(platformId);
        if (platform == null) {
            throw new AppServiceException(new AppError(
                    ErrorType.NOT_FOUND,
                    "resource.curseforge.unavailable",
                    "platform not registered: " + platformId));
        }
        return platform;
    }

    /** Which loaders this build can offer. */
    public List<LoaderId> supportedLoaders() {
        List<LoaderId> ids = new ArrayList<>();
        ids.add(LoaderId.VANILLA);
        for (LoaderProvider provider : loaders.all()) {
            if (provider.loaderId() != LoaderId.VANILLA) {
                ids.add(provider.loaderId());
            }
        }
        ids.sort(java.util.Comparator.comparingInt(Enum::ordinal));
        return List.copyOf(ids);
    }

    private static AppError loaderError(LoaderId loader, IOException cause) {
        AppError carried = cause instanceof io.github.mcxz.app.loader.MetadataFetcher.MetadataIOException io
                ? io.error()
                : null;
        if (carried != null) {
            return carried;
        }
        return new AppError(
                ErrorType.NETWORK_UNREACHABLE,
                "err.loader.fetchFailed",
                List.of(loader.displayName()),
                cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                cause);
    }

    /** A failure with a typed error the UI can render without inspecting messages. */
    public static final class AppServiceException extends Exception {
        private final AppError error;

        AppServiceException(AppError error) {
            super(error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH));
            this.error = Objects.requireNonNull(error, "error");
        }

        public AppError error() {
            return error;
        }
    }
}
