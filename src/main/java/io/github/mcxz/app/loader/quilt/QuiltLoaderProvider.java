package io.github.mcxz.app.loader.quilt;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.loader.CompanionApi;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderOptions;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import java.io.IOException;
import java.util.List;

/**
 * Installs Quilt.
 *
 * <h2>How Quilt installs</h2>
 *
 * <p>Structurally identical to Fabric: Quilt also publishes a ready-made profile
 * at {@code /v3/versions/loader/<mc>/<loader>/profile/json} with
 * {@code inheritsFrom} pointing at the vanilla version. No installer program is
 * involved, so the same two things happen — write the profile, download the
 * libraries.
 *
 * <h2>Differences from Fabric that matter</h2>
 *
 * <ul>
 *   <li>The metadata host is a different one and has <em>no</em> working mirror
 *       route, so this provider always talks to {@code meta.quiltmc.org}. The
 *       artifact repository under {@code maven.quiltmc.org/repository/release}
 *       <em>is</em> mirrored, which covers the libraries.
 *   <li>Quilt's profile libraries carry {@code name} and {@code url} only — no
 *       hashes and no sizes. They are therefore downloaded unverified, and the
 *       launcher-level check is the one that catches corruption. That is a real
 *       limitation, recorded rather than hidden.
 *   <li>Quilt ships its own {@code hashed} and {@code quilt-loader} artifacts from
 *       its own repository, plus {@code net.fabricmc:intermediary} and
 *       {@code sponge-mixin} from Fabric's — so three different Maven hosts appear
 *       in one profile.
 * </ul>
 */
public final class QuiltLoaderProvider implements LoaderProvider {

    private final MetadataFetcher fetcher;
    private final LoaderMetaSource metaSource;
    private final LoaderMetaSource apiSource;

    /**
     * @param fetcher fetches metadata documents
     * @param metaSource where Quilt's metadata lives
     */
    public QuiltLoaderProvider(MetadataFetcher fetcher, LoaderMetaSource metaSource) {
        this(fetcher, metaSource, null);
    }

    /**
     * @param fetcher fetches metadata documents
     * @param metaSource where Quilt's metadata lives
     * @param apiSource where Quilted Fabric API is published, or {@code null} when the
     *     companion API cannot be offered at all
     */
    public QuiltLoaderProvider(
            MetadataFetcher fetcher, LoaderMetaSource metaSource, LoaderMetaSource apiSource) {
        this.fetcher = java.util.Objects.requireNonNull(fetcher, "fetcher");
        this.metaSource = java.util.Objects.requireNonNull(metaSource, "metaSource");
        this.apiSource = apiSource;
    }

    /** The official metadata root; Quilt has no verified mirror for it. */
    public static String officialMetaRoot() {
        return "https://meta.quiltmc.org/";
    }

    /** The path prefix this API is served under. */
    public static String apiPrefix() {
        return "v3/";
    }

    @Override
    public LoaderId loaderId() {
        return LoaderId.QUILT;
    }

    @Override
    public String resultingVersionId(String minecraftVersion, String loaderVersion) {
        return "quilt-loader-" + loaderVersion + "-" + minecraftVersion;
    }

    @Override
    public List<LoaderVersion> listVersions(String minecraftVersion) throws IOException {
        return io.github.mcxz.app.loader.JsonLoaderSupport.listVersions(
                LoaderId.QUILT,
                "Quilt",
                fetcher,
                metaSource,
                apiPrefix(),
                minecraftVersion,
                (loader, version) -> !version.contains("-"));
    }

    @Override
    public boolean hasCompanionApi() {
        return apiSource != null;
    }

    @Override
    public boolean hasCompanionApiFor(String minecraftVersion) {
        return io.github.mcxz.app.loader.JsonLoaderSupport.hasCompanionApiFor(
                CompanionApi.Kind.QUILTED_FABRIC_API, fetcher, apiSource, minecraftVersion);
    }

    @Override
    public LoaderAddition prepare(String minecraftVersion, String loaderVersion) throws IOException {
        return prepare(minecraftVersion, loaderVersion, LoaderOptions.none());
    }

    @Override
    public LoaderAddition prepare(
            String minecraftVersion, String loaderVersion, LoaderOptions options) throws IOException {
        return io.github.mcxz.app.loader.JsonLoaderSupport.prepareProfile(
                "Quilt",
                CompanionApi.Kind.QUILTED_FABRIC_API,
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
