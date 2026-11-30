package io.github.mcxz.app.loader.fabric;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.loader.CompanionApi;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderOptions;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.util.List;

/**
 * Installs Fabric.
 *
 * <h2>How Fabric installs</h2>
 *
 * <p>Fabric has no installer program. The metadata service publishes a ready-made
 * launcher profile at
 * {@code /v2/versions/loader/<mc>/<loader>/profile/json}, which is a version JSON
 * with {@code inheritsFrom} pointing at the vanilla version. "Installing Fabric"
 * therefore means two things: write that profile to
 * {@code versions/<id>/<id>.json}, and make sure its libraries exist. No
 * subprocess, no patching of the vanilla jar.
 *
 * <p>That also means an existing vanilla installation is a hard prerequisite:
 * without {@code versions/<mc>/<mc>.jar}, the launcher will fail at start-up
 * because {@code inheritsFrom} cannot be resolved.
 *
 * <h2>Version id</h2>
 *
 * <p>Fabric's own convention is {@code fabric-loader-<loader>-<mc>}. It is used
 * verbatim rather than invented, because launchers and users recognise it and
 * because Fabric's profile embeds it in the JSON.
 */
public final class FabricLoaderProvider implements LoaderProvider {

    private final MetadataFetcher fetcher;
    private final LoaderMetaSource metaSource;
    private final LoaderMetaSource apiSource;

    /**
     * @param fetcher fetches metadata documents
     * @param metaSource where this loader's metadata lives; supplied by the
     *     application layer, because choosing between the official host and a
     *     mirror is source policy and must not live in a loader
     */
    public FabricLoaderProvider(MetadataFetcher fetcher, LoaderMetaSource metaSource) {
        this(fetcher, metaSource, null);
    }

    /**
     * @param fetcher fetches metadata documents
     * @param metaSource where this loader's metadata lives
     * @param apiSource where Fabric API is published, or {@code null} when the
     *     companion API cannot be offered at all
     */
    public FabricLoaderProvider(
            MetadataFetcher fetcher, LoaderMetaSource metaSource, LoaderMetaSource apiSource) {
        this.fetcher = java.util.Objects.requireNonNull(fetcher, "fetcher");
        this.metaSource = java.util.Objects.requireNonNull(metaSource, "metaSource");
        this.apiSource = apiSource;
    }

    /** The official metadata root; the application layer decides what to prefer. */
    public static String officialMetaRoot() {
        return "https://meta.fabricmc.net/";
    }

    /**
     * The path prefix the official root serves this API under.
     *
     * <p>Fabric's own host publishes at {@code /v2/...} while the mirror serves the
     * same API below {@code /fabric-meta/}; a source adapter that knows both
     * shapes is built in the source layer rather than here.
     */
    public static String apiPrefix() {
        return "v2/";
    }

    @Override
    public LoaderId loaderId() {
        return LoaderId.FABRIC;
    }

    @Override
    public String resultingVersionId(String minecraftVersion, String loaderVersion) {
        return "fabric-loader-" + loaderVersion + "-" + minecraftVersion;
    }

    @Override
    public List<LoaderVersion> listVersions(String minecraftVersion) throws IOException {
        return io.github.mcxz.app.loader.JsonLoaderSupport.listVersions(
                LoaderId.FABRIC,
                "Fabric",
                fetcher,
                metaSource,
                apiPrefix(),
                minecraftVersion,
                (loader, version) -> MetadataMapper.optionalBoolean(loader, "stable", false));
    }

    @Override
    public boolean hasCompanionApi() {
        return apiSource != null;
    }

    @Override
    public boolean hasCompanionApiFor(String minecraftVersion) {
        return io.github.mcxz.app.loader.JsonLoaderSupport.hasCompanionApiFor(
                CompanionApi.Kind.FABRIC_API, fetcher, apiSource, minecraftVersion);
    }

    @Override
    public LoaderAddition prepare(String minecraftVersion, String loaderVersion) throws IOException {
        return prepare(minecraftVersion, loaderVersion, LoaderOptions.none());
    }

    @Override
    public LoaderAddition prepare(
            String minecraftVersion, String loaderVersion, LoaderOptions options) throws IOException {
        return io.github.mcxz.app.loader.JsonLoaderSupport.prepareProfile(
                "Fabric",
                CompanionApi.Kind.FABRIC_API,
                fetcher,
                metaSource,
                apiSource,
                apiPrefix(),
                minecraftVersion,
                loaderVersion,
                resultingVersionId(minecraftVersion, loaderVersion),
                options);
    }

    /** Percent-encodes one path segment so a version string cannot escape the path. */
    static String urlSegment(String value) {
        return io.github.mcxz.app.loader.JsonLoaderSupport.urlSegment(value);
    }
}
