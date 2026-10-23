package io.github.mcxz.app.loader.fabric;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.loader.CompanionApi;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderOptions;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderSupport;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.loader.ProfileLibraries;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.util.ArrayList;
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
        String path = "v2/versions/loader/" + urlSegment(minecraftVersion);
        String body = fetcher.fetchFirst(metaSource, path);
        JsonNode root;
        try {
            root = MetadataMapper.readTree(body, "Fabric loader list");
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.versionsNotJson", "Fabric"), e);
        }
        if (!root.isArray()) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.versionsNotArray", "Fabric"));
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
            boolean stable = MetadataMapper.optionalBoolean(loader, "stable", false);
            List<String> gameVersions = new ArrayList<>();
            gameVersions.add(minecraftVersion);
            versions.add(new LoaderVersion(
                    LoaderId.FABRIC, version, version, stable, gameVersions));
        }
        return versions;
    }

    @Override
    public boolean hasCompanionApi() {
        return apiSource != null;
    }

    /**
     * Fabric API is published for every game version Fabric itself supports, so the
     * index is asked rather than assumed: an empty result means the checkbox would
     * promise a mod that does not exist for that version.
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
                            CompanionApi.Kind.FABRIC_API, fetcher, apiSource)
                    .stream()
                    .anyMatch(version -> CompanionApi.targets(
                            CompanionApi.Kind.FABRIC_API, version, minecraftVersion));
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
        String path = "v2/versions/loader/" + urlSegment(minecraftVersion)
                + "/" + urlSegment(loaderVersion) + "/profile/json";
        String body = fetcher.fetchFirst(metaSource, path);

        JsonNode root;
        try {
            root = MetadataMapper.readTree(body, "Fabric profile");
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.notJson", "Fabric"), e);
        }
        if (!root.isObject()) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.notObject", "Fabric"));
        }
        String inherits = MetadataMapper.optionalText(root, "inheritsFrom", "");
        if (inherits.isBlank()) {
            // Without inheritsFrom the profile cannot be layered on the vanilla
            // version; installing it anyway would produce a version that starts
            // but has no game code.
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.noInheritsFrom", "Fabric"));
        }
        if (!inherits.equals(minecraftVersion)) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.mcMismatch", "Fabric", inherits, minecraftVersion));
        }
        String mainClass = MetadataMapper.optionalText(root, "mainClass", "");
        if (mainClass.isBlank()) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.noMainClass", "Fabric"));
        }

        ProfileLibraries.Result libraries =
                ProfileLibraries.read(root.get("libraries"), "the Fabric launch configuration");
        List<ManagedFile> files = new ArrayList<>(libraries.files());
        if (options != null && options.includeApi() && apiSource != null) {
            files.addAll(CompanionApi.resolve(
                    CompanionApi.Kind.FABRIC_API, minecraftVersion, fetcher, apiSource));
        }

        // The profile is written verbatim so that Fabric's own arguments survive
        // intact; only the id is normalised to the directory it lands in.
        String profileText = LoaderSupport.withNormalizedProfileId(body, versionId);
        List<InstallPlan.InstallStep> steps = List.of(new InstallPlan.WriteTextStep(
                "versions/" + versionId + "/" + versionId + ".json",
                profileText,
                io.github.mcxz.app.domain.Note.of("step.writeLoaderJson", "Fabric")));

        return new LoaderAddition(files, steps, 0);
    }

    /** Percent-encodes one path segment so a version string cannot escape the path. */
    static String urlSegment(String value) {
        return java.net.URLEncoder.encode(
                value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }
}
