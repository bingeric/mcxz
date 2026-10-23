package io.github.mcxz.app.loader.quilt;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.loader.CompanionApi;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderOptions;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.loader.ProfileLibraries;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.util.ArrayList;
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
        String path = "v3/versions/loader/" + urlSegment(minecraftVersion);
        String body = fetcher.fetchFirst(metaSource, path);
        JsonNode root;
        try {
            root = MetadataMapper.readTree(body, "Quilt loader list");
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.versionsNotJson", "Quilt"), e);
        }
        if (!root.isArray()) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.versionsNotArray", "Quilt"));
        }
        List<LoaderVersion> versions = new ArrayList<>();
        for (JsonNode entry : root) {
            JsonNode loader = entry.get("loader");
            if (loader == null || !loader.isObject()) {
                continue;
            }
            String version = MetadataMapper.optionalText(loader, "version", "");
            if (version.isBlank()) {
                continue;
            }
            // Quilt does not tag builds stable/unstable in this list; a build
            // carrying a pre-release qualifier is the only signal available.
            boolean stable = !version.contains("-");
            List<String> gameVersions = new ArrayList<>();
            gameVersions.add(minecraftVersion);
            versions.add(new LoaderVersion(
                    LoaderId.QUILT, version, version, stable, gameVersions));
        }
        return versions;
    }

    @Override
    public boolean hasCompanionApi() {
        return apiSource != null;
    }

    /**
     * Quilted Fabric API is published for 1.14 through 1.20.4 only; nothing exists for
     * 1.21 or the newer version scheme. Rather than hard-code that end date, the
     * published index is the authority: an empty result means the checkbox would
     * promise a mod that does not exist.
     *
     * <p>Failures are swallowed and reported as "no companion API": this only decides
     * whether a checkbox is shown, and a transient repository error must not break the
     * loader list the way it would if it propagated.
     */
    @Override
    public boolean hasCompanionApiFor(String minecraftVersion) {
        if (apiSource == null) {
            return false;
        }
        try {
            return CompanionApi.fetchPublishedVersions(
                            CompanionApi.Kind.QUILTED_FABRIC_API, fetcher, apiSource)
                    .stream()
                    .anyMatch(version -> CompanionApi.targets(
                            CompanionApi.Kind.QUILTED_FABRIC_API, version, minecraftVersion));
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public LoaderAddition prepare(String minecraftVersion, String loaderVersion) throws IOException {
        return prepare(minecraftVersion, loaderVersion, LoaderOptions.none());
    }

    @Override
    public LoaderAddition prepare(
            String minecraftVersion, String loaderVersion, LoaderOptions options) throws IOException {
        String versionId = resultingVersionId(minecraftVersion, loaderVersion);
        String path = "v3/versions/loader/" + urlSegment(minecraftVersion)
                + "/" + urlSegment(loaderVersion) + "/profile/json";
        String body = fetcher.fetchFirst(metaSource, path);

        JsonNode root;
        try {
            root = MetadataMapper.readTree(body, "Quilt profile");
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.notJson", "Quilt"), e);
        }
        if (!root.isObject()) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.notObject", "Quilt"));
        }
        String inherits = MetadataMapper.optionalText(root, "inheritsFrom", "");
        if (inherits.isBlank()) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.noInheritsFrom", "Quilt"));
        }
        if (!inherits.equals(minecraftVersion)) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.mcMismatch", "Quilt", inherits, minecraftVersion));
        }
        String mainClass = MetadataMapper.optionalText(root, "mainClass", "");
        if (mainClass.isBlank()) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.noMainClass", "Quilt"));
        }

        ProfileLibraries.Result libraries =
                ProfileLibraries.read(root.get("libraries"), "the Quilt launch configuration");
        List<ManagedFile> files = new ArrayList<>(libraries.files());
        if (options != null && options.includeApi() && apiSource != null) {
            files.addAll(CompanionApi.resolve(
                    CompanionApi.Kind.QUILTED_FABRIC_API, minecraftVersion, fetcher, apiSource));
        }

        String profileText = io.github.mcxz.app.loader.LoaderSupport
                .withNormalizedProfileId(body, versionId);
        List<InstallPlan.InstallStep> steps = List.of(new InstallPlan.WriteTextStep(
                "versions/" + versionId + "/" + versionId + ".json",
                profileText,
                io.github.mcxz.app.domain.Note.of("step.writeLoaderJson", "Quilt")));

        return new LoaderAddition(files, steps, 0);
    }

    /** Percent-encodes one path segment so a version string cannot escape the path. */
    static String urlSegment(String value) {
        return java.net.URLEncoder.encode(
                value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }
}
