package io.github.mcxz.app.loader.fabric;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.loader.LoaderMetaSource;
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

    /**
     * @param fetcher fetches metadata documents
     * @param metaSource where this loader's metadata lives; supplied by the
     *     application layer, because choosing between the official host and a
     *     mirror is source policy and must not live in a loader
     */
    public FabricLoaderProvider(MetadataFetcher fetcher, LoaderMetaSource metaSource) {
        this.fetcher = java.util.Objects.requireNonNull(fetcher, "fetcher");
        this.metaSource = java.util.Objects.requireNonNull(metaSource, "metaSource");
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
            throw new IOException("Fabric 加载器版本列表不是合法 JSON", e);
        }
        if (!root.isArray()) {
            throw new IOException("Fabric 加载器版本列表格式异常：期望数组");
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
    public LoaderAddition prepare(String minecraftVersion, String loaderVersion) throws IOException {
        String versionId = resultingVersionId(minecraftVersion, loaderVersion);
        String path = "v2/versions/loader/" + urlSegment(minecraftVersion)
                + "/" + urlSegment(loaderVersion) + "/profile/json";
        String body = fetcher.fetchFirst(metaSource, path);

        JsonNode root;
        try {
            root = MetadataMapper.readTree(body, "Fabric profile");
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException("Fabric 启动配置不是合法 JSON", e);
        }
        if (!root.isObject()) {
            throw new IOException("Fabric 启动配置格式异常：期望对象");
        }
        String inherits = MetadataMapper.optionalText(root, "inheritsFrom", "");
        if (inherits.isBlank()) {
            // Without inheritsFrom the profile cannot be layered on the vanilla
            // version; installing it anyway would produce a version that starts
            // but has no game code.
            throw new IOException("Fabric 启动配置缺少 inheritsFrom，无法叠加到原版");
        }
        if (!inherits.equals(minecraftVersion)) {
            throw new IOException("Fabric 启动配置针对的是 " + inherits
                    + "，与请求的 " + minecraftVersion + " 不一致");
        }
        String mainClass = MetadataMapper.optionalText(root, "mainClass", "");
        if (mainClass.isBlank()) {
            throw new IOException("Fabric 启动配置缺少 mainClass");
        }

        ProfileLibraries.Result libraries =
                ProfileLibraries.read(root.get("libraries"), "Fabric 启动配置");
        List<ManagedFile> files = new ArrayList<>(libraries.files());

        // The profile is written verbatim so that Fabric's own arguments survive
        // intact; only the id is normalised to the directory it lands in.
        String profileText = LoaderSupport.withNormalizedProfileId(body, versionId);
        List<InstallPlan.InstallStep> steps = List.of(new InstallPlan.WriteTextStep(
                "versions/" + versionId + "/" + versionId + ".json",
                profileText,
                "写入 Fabric 启动配置"));

        return new LoaderAddition(files, steps, 0);
    }

    /** Percent-encodes one path segment so a version string cannot escape the path. */
    static String urlSegment(String value) {
        return java.net.URLEncoder.encode(
                value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }
}
