package io.github.mcxz.app.application;

import io.github.mcxz.app.download.DownloadEngine;
import io.github.mcxz.app.download.HttpClients;
import io.github.mcxz.app.download.HttpFetcher;
import io.github.mcxz.app.loader.BinaryFetcher;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderRegistry;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.loader.fabric.FabricLoaderProvider;
import io.github.mcxz.app.loader.forge.ForgeLoaderProvider;
import io.github.mcxz.app.loader.neoforge.NeoForgeLoaderProvider;
import io.github.mcxz.app.loader.quilt.QuiltLoaderProvider;
import io.github.mcxz.app.loader.vanilla.VanillaLoaderProvider;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.logging.RedactingLogger;
import io.github.mcxz.app.metadata.MetadataService;
import io.github.mcxz.app.modpack.ModpackInstaller;
import io.github.mcxz.app.resource.CurseForgePlatform;
import io.github.mcxz.app.resource.DependencyResolver;
import io.github.mcxz.app.resource.ModrinthPlatform;
import io.github.mcxz.app.resource.PlatformId;
import io.github.mcxz.app.resource.ResourceInstaller;
import io.github.mcxz.app.resource.ResourcePlatform;
import io.github.mcxz.app.runtime.ProcessRunner;
import io.github.mcxz.app.source.DefaultSourceResolver;
import io.github.mcxz.app.source.SourceResolver;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Wires the layers together.
 *
 * <p>This is the only place that knows which concrete implementation of each
 * interface to use. Everything else takes its collaborators as constructor
 * arguments, which is what makes the whole application testable with substitutes.
 *
 * <p>The composition root is deliberately hand-written rather than reflection
 * based: there are about a dozen objects, and being able to read the wiring in one
 * screen is worth more than the ceremony a container would save.
 */
public final class AppContext {

    /** The user agent sent with every request. Launchers do the same. */
    public static final String USER_AGENT = "MCXZ/" + version();

    private final AppLogger logger;
    private final SourceResolver resolver;
    private final MetadataService metadata;
    private final LoaderRegistry loaders;
    private final DownloadEngine downloadEngine;
    private final AppService service;

    private AppContext(
            AppLogger logger,
            SourceResolver resolver,
            MetadataService metadata,
            LoaderRegistry loaders,
            DownloadEngine downloadEngine,
            AppService service) {
        this.logger = logger;
        this.resolver = resolver;
        this.metadata = metadata;
        this.loaders = loaders;
        this.downloadEngine = downloadEngine;
        this.service = service;
    }

    /**
     * Builds a context with a single log sink.
     *
     * <p>A convenience overload kept because a lambda does not convert to a
     * {@code Consumer<String>[]} — callers that pass one sink inline (the tests)
     * would not compile against the varargs form alone.
     */
    public static AppContext create(
            io.github.mcxz.app.domain.SourceMode sourceMode,
            java.util.function.Consumer<String> logSink) {
        java.util.function.Consumer<String> only = logSink;
        return build(sourceMode, List.of(only == null ? line -> { } : only));
    }

    /**
     * Builds the default application context.
     *
     * @param sourceMode how to order mirrors against the vendor's own hosts
     * @param logSinks receives every formatted log line; typically the log pane and
     *     the log file, which must show the identical text
     */
    @SafeVarargs
    public static AppContext create(
            io.github.mcxz.app.domain.SourceMode sourceMode,
            java.util.function.Consumer<String>... logSinks) {
        List<java.util.function.Consumer<String>> sinks = new ArrayList<>();
        if (logSinks != null) {
            for (java.util.function.Consumer<String> sink : logSinks) {
                if (sink != null) {
                    sinks.add(sink);
                }
            }
        }
        return build(sourceMode, sinks);
    }

    private static AppContext build(
            io.github.mcxz.app.domain.SourceMode sourceMode,
            List<java.util.function.Consumer<String>> sinks) {
        io.github.mcxz.app.domain.SourceMode mode = sourceMode == null
                ? io.github.mcxz.app.domain.SourceMode.AUTO
                : sourceMode;
        AppLogger logger = RedactingLogger.create(AppLogger.Level.INFO, redactions(), sinks);

        SourceResolver resolver = DefaultSourceResolver.forMode(mode);

        HttpFetcher fetcher = HttpFetcher.create(USER_AGENT);
        MetadataService metadata = new MetadataService(resolver, fetcher, logger);
        MetadataFetcher.Caching metadataFetcher = MetadataFetcher.caching(fetcher);

        LoaderRegistry loaders = new LoaderRegistry();
        loaders.register(new VanillaLoaderProvider());
        LoaderMetaSource fabricMeta = metaSource(resolver, "fabric/meta", "v2/versions/loader");
        // Fabric API and Quilted Fabric API are plain Maven artifacts, so they get a
        // Maven endpoint builder rather than a metadata one. Fabric API is mirrored by
        // creeperhost; Quilted Fabric API is not mirrored at all, so its source list has
        // exactly one entry and the fetcher has nothing to fall back to.
        loaders.register(new FabricLoaderProvider(
                metadataFetcher,
                fabricMeta,
                mavenSource(resolver, io.github.mcxz.app.domain.ResourceKind.LIBRARY, "fabric/maven")));
        LoaderMetaSource quiltMeta = metaSource(resolver, "quilt/meta", "v3/versions/loader");
        loaders.register(new QuiltLoaderProvider(
                metadataFetcher,
                quiltMeta,
                mavenSource(resolver, io.github.mcxz.app.domain.ResourceKind.LIBRARY, "quilt/maven")));

        // Forge and NeoForge read both documents out of the installer jar, and both
        // resolve Maven artifacts through the same source layer, so they share one
        // binary fetcher and one Maven endpoint builder.
        BinaryFetcher binaries = BinaryFetcher.of(fetcher);
        loaders.register(new ForgeLoaderProvider(
                metadataFetcher,
                mavenSource(
                        resolver, io.github.mcxz.app.domain.ResourceKind.LOADER_INSTALLER, "forge/maven"),
                binaries));
        loaders.register(new NeoForgeLoaderProvider(
                metadataFetcher,
                mavenSource(
                        resolver,
                        io.github.mcxz.app.domain.ResourceKind.LOADER_INSTALLER,
                        "neoforge/maven"),
                binaries));

        InstallPlanner planner = new InstallPlanner();
        DownloadEngine engine = DownloadEngine.create(
                resolver, logger, defaultConcurrency(), USER_AGENT);
        ProcessRunner processRunner = new ProcessRunner(logger);
        Installer installer = new Installer(engine, processRunner, logger);

        Map<PlatformId, ResourcePlatform> platforms = new EnumMap<>(PlatformId.class);
        ModrinthPlatform modrinth = new ModrinthPlatform(fetcher, logger);
        CurseForgePlatform curseForge = new CurseForgePlatform();
        platforms.put(PlatformId.MODRINTH, modrinth);
        platforms.put(PlatformId.CURSEFORGE, curseForge);

        DependencyResolver dependencyResolver = new DependencyResolver();
        ResourceInstaller resourceInstaller = new ResourceInstaller(engine, logger);
        ModpackInstaller modpackInstaller = new ModpackInstaller(engine, logger);

        AppService service = new AppService(
                metadata,
                loaders,
                planner,
                installer,
                logger,
                () -> {
                    metadataFetcher.invalidate();
                    platforms.values().forEach(ResourcePlatform::invalidateCache);
                },
                platforms,
                dependencyResolver,
                resourceInstaller,
                modpackInstaller,
                engine);
        logger.info("MCXZ starting, download source mode: " + mode.name());
        return new AppContext(logger, resolver, metadata, loaders, engine, service);
    }

    /**
     * Substrings that must never appear in a log line the user can copy.
     *
     * <p>The only sensitive value this application handles is the account name
     * embedded in absolute paths: logs and crash reports get pasted into issues,
     * and a home directory reveals the user's login name on every platform. There
     * are no tokens or passwords to redact — authentication is a launcher's job,
     * not an installer's — but listing the home path here also covers paths in
     * stack traces, which is where it usually leaks.
     */
    private static List<String> redactions() {
        List<String> values = new ArrayList<>();
        String home = System.getProperty("user.home");
        if (home != null && !home.isBlank() && home.length() > 3) {
            values.add(home);
            // Windows path separators are also logged with forward slashes once a
            // Path is stringified against another Path.
            if (home.indexOf('\\') >= 0) {
                values.add(home.replace('\\', '/'));
            }
        }
        String user = System.getProperty("user.name");
        if (user != null && user.length() > 2 && !"root".equals(user) && !"user".equals(user)) {
            values.add(user);
        }
        return List.copyOf(values);
    }

    /**
     * The sources registered for a kind, ordered the way the user asked for.
     *
     * <p>The catalogue is registered official-first, which is right for
     * "official first", but the other two modes read metadata from the mirror
     * first. This list is only used for metadata reads: the provider asks one
     * candidate at a time and waits, so the ordering decides how long the user
     * stares at "fetching versions". Measured on a blocked network,
     * {@code meta.fabricmc.net} took 61.6s through {@code AUTO} because the
     * official host was tried first, versus 4.9s once the mirror led. Actual
     * payload downloads are ordered by {@link DownloadEngine}, which keeps the
     * finer per-route preference in
     * {@link SourceResolver#preferOfficialFirst}.
     */
    static List<io.github.mcxz.app.domain.DownloadSource> orderedSources(
            SourceResolver resolver, io.github.mcxz.app.domain.ResourceKind kind) {
        List<io.github.mcxz.app.domain.DownloadSource> sources =
                new ArrayList<>(resolver.sourcesFor(kind));
        if (resolver.mode().prefersMirrorMetadata()) {
            List<io.github.mcxz.app.domain.DownloadSource> mirrors = new ArrayList<>();
            List<io.github.mcxz.app.domain.DownloadSource> official = new ArrayList<>();
            for (io.github.mcxz.app.domain.DownloadSource source : sources) {
                (source.isOfficial() ? official : mirrors).add(source);
            }
            mirrors.sort(java.util.Comparator.comparingInt(
                    io.github.mcxz.app.domain.DownloadSource::priority));
            mirrors.addAll(official);
            return mirrors;
        }
        return sources;
    }

    /**
     * Builds the metadata source for a loader.
     *
     * <p>The provider only receives a list of candidate roots; the decision of
     * which mirrors exist lives in the source layer. That is what stops mirror
     * knowledge from leaking into loader code.
     */
    private static LoaderMetaSource metaSource(
            SourceResolver resolver, String group, String prefix) {
        return relativePath -> {
            List<URI> endpoints = new ArrayList<>();
            for (io.github.mcxz.app.domain.DownloadSource source
                    : orderedSources(resolver, io.github.mcxz.app.domain.ResourceKind.LOADER_METADATA)) {
                resolver.resolve(
                                io.github.mcxz.app.domain.ResourceKind.LOADER_METADATA,
                                source,
                                new SourceResolver.ResourceRequest(group, relativePath, ""))
                        .ifPresent(endpoints::add);
            }
            if (endpoints.isEmpty()) {
                // No source claimed that path; the provider will report a clean
                // metadata error rather than a null pointer.
                return List.of();
            }
            return List.copyOf(endpoints);
        };
    }

    /**
     * Builds the Maven root candidates for a loader family.
     *
     * <p>Each candidate is the full URL of the requested path, not a bare root, so
     * a provider can hand it straight to a fetcher and never has to concatenate.
     *
     * <p>The kind has to be passed in rather than hard-coded. Forge and NeoForge
     * publish installers, so they belong to {@link ResourceKind#LOADER_INSTALLER};
     * the loader companion APIs (Fabric API, Quilted Fabric API) are ordinary
     * artifacts published to ordinary Maven repositories, and those repositories
     * only registered themselves for {@link ResourceKind#LIBRARY}. Using the
     * installer catalogue for them silently produced an empty candidate list, and
     * the caller then reported "no usable download source" for a file that was
     * sitting there in the open on maven.quiltmc.org.
     */
    private static LoaderMetaSource mavenSource(
            SourceResolver resolver,
            io.github.mcxz.app.domain.ResourceKind kind,
            String group) {
        return relativePath -> {
            List<URI> endpoints = new ArrayList<>();
            for (io.github.mcxz.app.domain.DownloadSource source : orderedSources(resolver, kind)) {
                resolver.resolve(
                                kind,
                                source,
                                new SourceResolver.ResourceRequest(group, relativePath, ""))
                        .ifPresent(endpoints::add);
            }
            return List.copyOf(endpoints);
        };
    }

    public AppService service() {
        return service;
    }

    public AppLogger logger() {
        return logger;
    }

    /**
     * Re-points the shared resolver at a new mode.
     *
     * <p>Every layer holds this same instance, so one call changes metadata
     * fetching, payload downloads and loader Maven lookups together. Doing it any
     * other way would leave one of the three on the previous policy.
     */
    public void setSourceMode(io.github.mcxz.app.domain.SourceMode mode) {
        if (resolver instanceof DefaultSourceResolver standard) {
            standard.setMode(mode);
        }
        logger.info("Download source mode is now " + mode.name());
    }

    /** The resolver in use, for layers that need its policy rather than a URL. */
    public SourceResolver resolver() {
        return resolver;
    }

    public MetadataService metadata() {
        return metadata;
    }

    public LoaderRegistry loaders() {
        return loaders;
    }

    /** Updates the download concurrency used for subsequent installs. */
    public void setConcurrency(int threads) {
        downloadEngine.setConcurrency(threads);
        logger.info("Download concurrency is now " + downloadEngine.concurrency());
    }

    /** Current download concurrency. */
    public int concurrency() {
        return downloadEngine.concurrency();
    }

    /** Default concurrent download threads. */
    public static int defaultConcurrency() {
        return 16;
    }

    /** Supported preset concurrency levels offered in the settings UI. */
    public static List<Integer> supportedConcurrencies() {
        return List.of(8, 16, 32, 64);
    }

    private static String version() {
        String version = AppContext.class.getPackage().getImplementationVersion();
        return version == null || version.isBlank() ? "dev" : version;
    }
}
