package io.github.mcxz.app.loader.neoforge;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.loader.BinaryFetcher;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.loader.forge.ForgeInstallerSupport;
import io.github.mcxz.app.loader.forge.ForgeVersionDiscovery;
import io.github.mcxz.app.metadata.MavenCoordinates;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

/**
 * Installs NeoForge from its official installer jar.
 *
 * <p>Instances are stateless and safe to share.
 */
public final class NeoForgeLoaderProvider implements LoaderProvider {

    public static final String NEOFORGE_MAVEN_ROOT = "https://maven.neoforged.net/releases/";
    public static final String MAVEN_METADATA_PATH = "net/neoforged/neoforge/maven-metadata.xml";
    private static final boolean SUPPORTS_SKIP_IF_EXISTS = false;

    private final MetadataFetcher metadata;
    private final LoaderMetaSource mavenMeta;
    private final BinaryFetcher binaries;
    private final ForgeVersionDiscovery discovery;

    public NeoForgeLoaderProvider(
            MetadataFetcher metadata, LoaderMetaSource mavenMeta, BinaryFetcher binaries) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.mavenMeta = Objects.requireNonNull(mavenMeta, "mavenMeta");
        this.binaries = Objects.requireNonNull(binaries, "binaries");
        this.discovery = new ForgeVersionDiscovery(metadata, mavenMeta, LoaderId.NEOFORGE);
    }

    @Override
    public LoaderId loaderId() {
        return LoaderId.NEOFORGE;
    }

    @Override
    public List<LoaderVersion> listVersions(String minecraftVersion) throws IOException {
        return discovery.listVersions(minecraftVersion);
    }

    @Override
    public String resultingVersionId(String minecraftVersion, String loaderVersion) {
        return "neoforge-" + loaderVersion.trim();
    }

    @Override
    public LoaderAddition prepare(String minecraftVersion, String loaderVersion) throws IOException {
        String mc = ForgeInstallerSupport.requireText(minecraftVersion, "minecraftVersion");
        String loader = ForgeInstallerSupport.requireText(loaderVersion, "loaderVersion");
        String versionId = resultingVersionId(mc, loader);
        MavenCoordinates.Coordinate installer =
                MavenCoordinates.parse("net.neoforged:neoforge:" + loader + ":installer");
        return ForgeInstallerSupport.prepareFromInstaller(
                "NeoForge",
                mc,
                versionId,
                installer,
                NEOFORGE_MAVEN_ROOT,
                SUPPORTS_SKIP_IF_EXISTS,
                metadata,
                mavenMeta,
                binaries);
    }
}
