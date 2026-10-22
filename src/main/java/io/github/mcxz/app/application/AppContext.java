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
import io.github.mcxz.app.runtime.ProcessRunner;
import io.github.mcxz.app.source.DefaultSourceResolver;
import io.github.mcxz.app.source.SourceResolver;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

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
    private final AppService service;

    private AppContext(
            AppLogger logger,
            SourceResolver resolver,
            MetadataService metadata,
            LoaderRegistry loaders,
            AppService service) {
        this.logger = logger;
        this.resolver = resolver;
        this.metadata = metadata;
        this.loaders = loaders;
        this.service = service;
    }

    /**
     * Builds the default application context.
     *
     * @param mirrorEnabled whether to prefer the mirror for verified routes
     * @param logSink receives every formatted log line
     */
    public static AppContext create(boolean mirrorEnabled, java.util.function.Consumer<String> logSink) {
        List<java.util.function.Consumer<String>> sinks = new ArrayList<>();
        if (logSink != null) {
            sinks.add(logSink);
        }
        AppLogger logger = RedactingLogger.create(AppLogger.Level.INFO, redactions(), sinks);

        SourceResolver resolver = mirrorEnabled
                ? DefaultSourceResolver.withMirror()
                : DefaultSourceResolver.officialOnly();

        HttpFetcher fetcher = HttpFetcher.create(USER_AGENT);
        MetadataService metadata = new MetadataService(resolver, fetcher, logger);
        MetadataFetcher metadataFetcher = MetadataFetcher.of(fetcher);

        LoaderRegistry loaders = new LoaderRegistry();
        loaders.register(new VanillaLoaderProvider());
        LoaderMetaSource fabricMeta = metaSource(resolver, "fabric/meta", "v2/versions/loader");
        loaders.register(new FabricLoaderProvider(metadataFetcher, fabricMeta));
        LoaderMetaSource quiltMeta = metaSource(resolver, "quilt/meta", "v3/versions/loader");
        loaders.register(new QuiltLoaderProvider(metadataFetcher, quiltMeta));

        // Forge and NeoForge read both documents out of the installer jar, and both
        // resolve Maven artifacts through the same source layer, so they share one
        // binary fetcher and one Maven endpoint builder.
        BinaryFetcher binaries = BinaryFetcher.of(fetcher);
        loaders.register(new ForgeLoaderProvider(
                metadataFetcher, mavenSource(resolver, "forge/maven"), binaries));
        loaders.register(new NeoForgeLoaderProvider(
                metadataFetcher, mavenSource(resolver, "neoforge/maven"), binaries));

        InstallPlanner planner = new InstallPlanner();
        DownloadEngine engine = DownloadEngine.create(resolver, logger, 8, USER_AGENT);
        ProcessRunner processRunner = new ProcessRunner(logger);
        Installer installer = new Installer(engine, processRunner, logger);

        AppService service = new AppService(metadata, loaders, planner, installer, logger);
        logger.info("MCXZ 启动，下载源：" + (mirrorEnabled ? "官方 + 已校验镜像" : "仅官方"));
        return new AppContext(logger, resolver, metadata, loaders, service);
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
                    : resolver.sourcesFor(io.github.mcxz.app.domain.ResourceKind.LOADER_METADATA)) {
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
     * Only sources that registered for {@link ResourceKind#LOADER_INSTALLER} are
     * consulted, which is exactly the set known to serve loader artifacts.
     */
    private static LoaderMetaSource mavenSource(SourceResolver resolver, String group) {
        return relativePath -> {
            List<URI> endpoints = new ArrayList<>();
            for (io.github.mcxz.app.domain.DownloadSource source
                    : resolver.sourcesFor(io.github.mcxz.app.domain.ResourceKind.LOADER_INSTALLER)) {
                resolver.resolve(
                                io.github.mcxz.app.domain.ResourceKind.LOADER_INSTALLER,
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

    public SourceResolver resolver() {
        return resolver;
    }

    public MetadataService metadata() {
        return metadata;
    }

    public LoaderRegistry loaders() {
        return loaders;
    }

    /** Maximum concurrent downloads, for the settings UI. */
    public static int defaultConcurrency() {
        return 8;
    }

    private static String version() {
        String version = AppContext.class.getPackage().getImplementationVersion();
        return version == null || version.isBlank() ? "dev" : version;
    }
}
