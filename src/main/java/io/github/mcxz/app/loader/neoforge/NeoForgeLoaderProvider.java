package io.github.mcxz.app.loader.neoforge;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.loader.BinaryFetcher;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderSupport;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.loader.forge.ForgeLoaderProvider;
import io.github.mcxz.app.loader.forge.ForgeVersionDiscovery;
import io.github.mcxz.app.loader.forge.InstallerProfile;
import io.github.mcxz.app.loader.forge.InstallerProfileReader;
import io.github.mcxz.app.metadata.Library;
import io.github.mcxz.app.metadata.MavenCoordinates;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Installs NeoForge from its official installer jar.
 *
 * <h2>Same recipe format as Forge, different version scheme</h2>
 *
 * <p>NeoForge kept Forge's {@code install_profile.json} vocabulary — the same
 * {@code processors}, {@code data} placeholders and {@code outputs} map — so the
 * parsing and step-mapping code lives in the {@code forge} package and is shared
 * rather than copied. What differs is everything around it:
 *
 * <ul>
 *   <li><strong>Version numbering.</strong> NeoForge folds the game version into
 *       the build number: {@code 21.1.264} is Minecraft {@code 1.21.1}, and
 *       {@code 26.3.0.95} is {@code 26.3}. Confirmed from the artifacts themselves:
 *       the 21.1.264 installer declares {@code minecraft: 1.21.1} and
 *       {@code inheritsFrom: 1.21.1}; the 26.3.0.95 installer declares
 *       {@code minecraft: 26.3} and {@code inheritsFrom: 26.3}.
 *   <li><strong>Version id.</strong> {@code neoforge-<loader>} — the game version is
 *       not part of it.
 *   <li><strong>No recommender.</strong> There is no NeoForge equivalent of Forge's
 *       {@code promotions_slim.json}; the newest build is the default.
 *   <li><strong>No {@code --skipIfExists}.</strong> Measured: NeoForge's
 *       {@code installertools} 2.1.2 rejects that flag with
 *       {@code UnrecognizedOptionException}, and its {@code DOWNLOAD_MOJMAPS} task
 *       deletes a pre-seeded output before downloading. So unlike Forge, the
 *       mappings step cannot be made idempotent from the outside.
 * </ul>
 *
 * <p>Instances are stateless and safe to share.
 */
public final class NeoForgeLoaderProvider implements LoaderProvider {

    /**
     * Maven root NeoForge publishes under.
     *
     * <p>Vendor URL on purpose: the source layer already retargets it to the
     * CreeperHost mirror, which serves every NeoForge artifact when the
     * {@code releases/} prefix is stripped — measured, because the official
     * {@code maven.neoforged.net} host is unreachable here.
     */
    public static final String NEOFORGE_MAVEN_ROOT = "https://maven.neoforged.net/releases/";

    /** Path segment below the Maven root where NeoForge's version index lives. */
    public static final String MAVEN_METADATA_PATH = "net/neoforged/neoforge/maven-metadata.xml";

    /**
     * NeoForge's tooling has no {@code --skipIfExists}; passing it would abort the
     * processor instead of making it idempotent.
     */
    private static final boolean SUPPORTS_SKIP_IF_EXISTS = false;

    private final MetadataFetcher metadata;
    private final LoaderMetaSource mavenMeta;
    private final BinaryFetcher binaries;
    private final ForgeVersionDiscovery discovery;

    /**
     * @param metadata text fetcher for the Maven version index and the
     *     {@code .sha1} sidecars
     * @param mavenMeta candidate Maven roots, so the provider never names a mirror
     * @param binaries reads the installer jar, which carries the metadata
     */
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
        String mc = requireText(minecraftVersion, "minecraftVersion");
        String loader = requireText(loaderVersion, "loaderVersion");
        String versionId = resultingVersionId(mc, loader);

        MavenCoordinates.Coordinate installer =
                MavenCoordinates.parse("net.neoforged:neoforge:" + loader + ":installer");
        String installerPath = "libraries/" + installer.mavenPath();
        URI installerUri = URI.create(MavenCoordinates.artifactUrl(NEOFORGE_MAVEN_ROOT, installer));

        List<URI> candidates = candidates(installerUri, installer.mavenPath());
        byte[] jar = binaries.fetchFirst(candidates);
        if (jar.length == 0) {
            throw new MetadataFetcher.MetadataIOException(
                    "empty installer jar for " + installerPath,
                    new AppError(ErrorType.METADATA_INVALID, "err.installer.empty", installerUri.toString()));
        }
        String published = publishedSha1(candidates);
        String actual = sha1(jar);
        if (!actual.equals(published)) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer sha1 mismatch: expected " + published + " but was " + actual,
                    new AppError(ErrorType.CHECKSUM_MISMATCH,
                            "err.installer.checksumFailed",
                            installerUri + " (expected " + published + ", actual " + actual + ")"));
        }

        InstallerProfile profile;
        try {
            profile = InstallerProfileReader.read(jar);
        } catch (IOException e) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer jar metadata unreadable: " + e.getMessage(),
                    new AppError(ErrorType.METADATA_INVALID,
                            "err.installer.unreadable", e.getMessage(), e));
        }
        if (!profile.minecraftVersion().equalsIgnoreCase(mc)) {
            // Cross-check the folded version scheme against what the artifact says
            // rather than trusting the arithmetic: a wrong pairing here would patch
            // the wrong game version.
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.mcMismatch", profile.minecraftVersion(), mc));
        }

        List<ManagedFile> files = new ArrayList<>();
        files.add(ManagedFile.downloadable(installerPath, jar.length, actual, installerUri));

        List<Library> versionLibraries = ForgeLoaderProvider.parseVersionLibraries(profile);
        // Same overlap as Forge: the launch profile re-lists libraries the install
        // profile already names, so the two sets are merged instead of concatenated.
        files.addAll(LoaderSupport.preferVerified(
                ForgeLoaderProvider.libraryFiles(profile.libraries(), NEOFORGE_MAVEN_ROOT),
                ForgeLoaderProvider.versionLibraryFiles(versionLibraries)));

        InstallerProfile complete = ForgeLoaderProvider.withLibraries(profile, versionLibraries);
        List<InstallPlan.InstallStep> steps = new ArrayList<>();
        steps.add(new InstallPlan.WriteTextStep(
                "versions/" + versionId + "/" + versionId + ".json",
                ForgeLoaderProvider.normalizedProfile(profile.versionJson(), versionId),
                io.github.mcxz.app.domain.Note.of("step.writeLoaderJson", "NeoForge")));
        steps.addAll(ForgeLoaderProvider.processorSteps(
                complete, mc, installerPath, SUPPORTS_SKIP_IF_EXISTS));

        return new LoaderAddition(
                files, steps, ForgeLoaderProvider.requiredJavaMajor(profile.versionJson(), mc));
    }

    /**
     * Candidate URIs for the installer jar: source layer first, vendor URL last.
     *
     * @param vendorUri the vendor Maven URL, used when the source layer offers nothing
     * @param repositoryPath the artifact path relative to a repository root, without
     *     the {@code libraries/} prefix the on-disk destination carries — see the
     *     same note in {@code ForgeLoaderProvider#candidates}
     */
    private List<URI> candidates(URI vendorUri, String repositoryPath) {
        List<URI> candidates = new ArrayList<>(mavenMeta.endpoints(repositoryPath));
        if (!candidates.contains(vendorUri)) {
            candidates.add(vendorUri);
        }
        return List.copyOf(candidates);
    }

    /**
     * Reads the publisher's {@code .sha1} sidecar from the same candidate list as
     * the jar.
     *
     * <p>A single-host lookup here was a real stall shared with the Forge provider:
     * the vendor host completes the TCP handshake but never finishes the TLS
     * exchange, so the plan waited out the full watchdog window even though the jar
     * had arrived from a mirror in about a second. The checksum and the payload
     * have to travel over the same candidate set.
     *
     * @param candidates installer candidates, in preference order
     */
    private String publishedSha1(List<URI> candidates) throws IOException {
        if (candidates.isEmpty()) {
            throw new MetadataFetcher.MetadataIOException(
                    "no candidate for installer sha1 sidecar",
                    new AppError(ErrorType.NOT_FOUND, "err.installer.noSidecar", "", null));
        }
        List<URI> sidecarCandidates = candidates.stream()
                .map(LoaderSupport::sidecarSha1Url)
                .toList();
        URI first = sidecarCandidates.get(0);
        String published;
        try {
            published = LoaderSupport.parseSidecarSha1(fetchFirstText(sidecarCandidates));
        } catch (IOException e) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer sha1 sidecar unavailable: " + first,
                    new AppError(ErrorType.METADATA_INVALID,
                            "err.installer.unverifiable", first.toString(), e));
        }
        if (published.isEmpty()) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer sha1 sidecar empty: " + first,
                    new AppError(ErrorType.METADATA_INVALID, "err.installer.unverifiable", first.toString()));
        }
        return published;
    }

    /** Walks the sidecar candidates; a 40-byte document is cheap to retry serially. */
    private String fetchFirstText(List<URI> candidates) throws IOException {
        IOException last = null;
        for (URI candidate : candidates) {
            try {
                return metadata.fetch(candidate);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null
                ? new MetadataFetcher.MetadataIOException("no sidecar candidate answered",
                        new AppError(ErrorType.NOT_FOUND, "err.installer.noSidecar", "", null))
                : last;
    }

    private static String sha1(byte[] body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(body);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(String.format(Locale.ROOT, "%02x", value));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is required by the JVM specification", e);
        }
    }

    private static String requireText(String value, String what) throws IOException {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) {
            throw new MetadataFetcher.MetadataIOException(
                    "blank " + what,
                    new AppError(ErrorType.INCOMPATIBLE_VERSION, "err.loader.versionRequired", what));
        }
        return trimmed;
    }
}
