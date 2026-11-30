package io.github.mcxz.app.loader.forge;

import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.loader.BinaryFetcher;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderSupport;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.metadata.Library;
import io.github.mcxz.app.metadata.MavenCoordinates;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Installs Forge from its official installer jar.
 *
 * <h2>What a Forge client install actually needs</h2>
 *
 * <p>Forge publishes two documents inside a signed installer jar and nowhere
 * else: {@code version.json} (the launch profile that becomes
 * {@code versions/<id>/<id>.json}) and {@code install_profile.json} (the
 * recipe — libraries plus post-processing steps). Measured: both documents and
 * their installer-side variants return HTTP 404 on the Maven mirror, while the
 * jar and its {@code .sha1} sidecar return 200. So the jar is read as bytes here
 * (through {@link BinaryFetcher}), verified against that sidecar, parsed, and
 * then re-emitted as a normal {@link ManagedFile} so the download layer fetches
 * it to disk with its usual progress, retry and checksum handling. The processor
 * steps later read {@code data/client.lzma} and, for some versions,
 * {@code /maven/*} entries back out of that same jar.
 *
 * <h2>Why the processors cannot be skipped</h2>
 *
 * <p>Verified by launching a Forge 1.20.1 client without them: the game dies in
 * {@code FMLLoader.beginModScan} with
 * {@code Invalid paths argument, contained no existing paths} naming
 * {@code client-1.20.1-20230612.114412-srg.jar},
 * {@code client-...-extra.jar} and {@code forge-1.20.1-47.4.0-client.jar} — all
 * three are processor outputs and none of them is on Maven. The same holds for
 * NeoForge, which fails with {@code NoClassDefFoundError:
 * net/minecraft/client/gui/screens/LoadingOverlay}. So the steps emitted here are
 * mandatory, not optional hardening.
 *
 * <p>Instances are stateless and safe to share.
 */
public final class ForgeLoaderProvider implements LoaderProvider {

    /** Maven root Forge publishes under. Vendor URL: the mirror layer retargets it. */
    public static final String FORGE_MAVEN_ROOT = "https://maven.minecraftforge.net/";

    /** Path segment below the Maven root where Forge's version index lives. */
    public static final String MAVEN_METADATA_PATH = "net/minecraftforge/forge/maven-metadata.xml";

    /** Sidecar suffix every Maven artifact carries. */
    private static final String SHA1_SUFFIX = ".sha1";

    /** Version of Minecraft whose Java requirement is used when nothing else is known. */
    private static final int JAVA_8 = 8;
    private static final int JAVA_16 = 16;
    private static final int JAVA_17 = 17;
    private static final int JAVA_21 = 21;
    private static final int JAVA_25 = 25;

    private final MetadataFetcher metadata;
    private final LoaderMetaSource mavenMeta;
    private final BinaryFetcher binaries;
    private final ForgeVersionDiscovery discovery;

    /**
     * @param metadata text fetcher for the Maven version index and the
     *     {@code .sha1} sidecars
     * @param mavenMeta candidate Maven roots for this loader, so the provider
     *     never names a mirror itself
     * @param binaries reads the installer jar, which carries the metadata
     */
    public ForgeLoaderProvider(
            MetadataFetcher metadata, LoaderMetaSource mavenMeta, BinaryFetcher binaries) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.mavenMeta = Objects.requireNonNull(mavenMeta, "mavenMeta");
        this.binaries = Objects.requireNonNull(binaries, "binaries");
        this.discovery = new ForgeVersionDiscovery(metadata, mavenMeta, LoaderId.FORGE);
    }

    @Override
    public LoaderId loaderId() {
        return LoaderId.FORGE;
    }

    @Override
    public List<LoaderVersion> listVersions(String minecraftVersion) throws IOException {
        return discovery.listVersions(minecraftVersion);
    }

    @Override
    public String resultingVersionId(String minecraftVersion, String loaderVersion) {
        return minecraftVersion.trim() + "-forge-" + loaderVersion.trim();
    }

    @Override
    public LoaderAddition prepare(String minecraftVersion, String loaderVersion) throws IOException {
        String mc = ForgeInstallerSupport.requireText(minecraftVersion, "minecraftVersion");
        String loader = ForgeInstallerSupport.requireText(loaderVersion, "loaderVersion");
        String published = mc + "-" + loader;
        String versionId = resultingVersionId(mc, loader);

        MavenCoordinates.Coordinate installer = MavenCoordinates.parse(
                "net.minecraftforge:forge:" + published + ":installer");
        return ForgeInstallerSupport.prepareFromInstaller(
                "Forge",
                mc,
                versionId,
                installer,
                FORGE_MAVEN_ROOT,
                true,
                metadata,
                mavenMeta,
                binaries);
    }

    /**
     * Builds the client-side processor steps for a parsed profile.
     *
     * <p>Shared with {@code NeoForgeLoaderProvider} on purpose: both loaders use
     * the same recipe format and the same placeholder vocabulary, and duplicating
     * this mapping would mean two places to get {@code {BINPATCH}} wrong.
     *
     * @param profile the parsed recipe, with {@code libraries} already extended by
     *     the launch profile's libraries
     * @param minecraftVersion base game version, used for {@code {MINECRAFT_JAR}}
     * @param installerRelativePath game-directory-relative installer jar path
     * @param supportsSkipIfExists whether the loader's tooling accepts
     *     {@code --skipIfExists} on {@code DOWNLOAD_MOJMAPS}
     */
    public static List<InstallPlan.InstallStep> processorSteps(
            InstallerProfile profile,
            String minecraftVersion,
            String installerRelativePath,
            boolean supportsSkipIfExists) {
        List<InstallPlan.InstallStep> steps = new ArrayList<>();
        for (InstallerProfile.Processor processor : profile.clientProcessors()) {
            Optional<MavenCoordinates.Coordinate> jar = processor.jarCoordinate();
            if (jar.isEmpty()) {
                // A processor with unusable coordinates cannot be run; skipping is
                // honest, its outputs will be reported missing at verification.
                continue;
            }
            List<String> rawArguments = new ArrayList<>(processor.arguments());
            if (supportsSkipIfExists && isDownloadMojmaps(rawArguments)) {
                // Measured: Forge's installertools 1.4.1 supports --skipIfExists but
                // the shipped args never pass it, so a pre-seeded mappings file is
                // re-downloaded. Adding it keeps re-installs idempotent and offline
                // runs possible.
                rawArguments.add("--skipIfExists");
            }
            List<InstallPlan.ProcArg> arguments = mapArguments(
                    rawArguments, profile, minecraftVersion, installerRelativePath);
            List<InstallPlan.ProcessedOutput> outputs = mapOutputs(processor, profile);
            InstallPlan.JarEntryExtraction extraction = needsBinaryPatch(arguments)
                    ? new InstallPlan.JarEntryExtraction(installerRelativePath, "/data/client.lzma", "client.lzma")
                    : null;
            steps.add(new InstallPlan.ProcessorStep(
                    processorName(processor),
                    "libraries/" + jar.get().mavenPath(),
                    classpath(processor),
                    arguments,
                    outputs,
                    extraction));
        }
        return List.copyOf(steps);
    }

    /**
     * Collects the download entries for a list of profile libraries.
     *
     * @param libraries the libraries, with or without published checksums
     * @param defaultMavenRoot root used when the profile omitted the URL
     */
    public static List<ManagedFile> libraryFiles(List<InstallerProfile.Library> libraries, String defaultMavenRoot) {
        List<ManagedFile> files = new ArrayList<>(libraries.size());
        for (InstallerProfile.Library library : libraries) {
            String base = library.hasMavenBase() ? library.mavenBase() : defaultMavenRoot;
            files.add(LoaderSupport.libraryFile(library.coordinate(), base, library.integrity()));
        }
        return List.copyOf(files);
    }

    /**
     * Reads the launch profile's own library list out of the attached
     * {@code version.json}.
     *
     * <p>These are separate from {@code install_profile.libraries}: the launch
     * profile lists what the game needs at run time (bootstraplauncher, ASM,
     * Mixin), the install profile lists what the processors need. Both must be
     * downloaded or the client fails at startup.
     */
    public static List<Library> parseVersionLibraries(InstallerProfile profile) throws IOException {
        if (profile.versionJson().isBlank()) {
            return List.of();
        }
        List<Library> libraries = new ArrayList<>();
        try {
            var root = MetadataMapper.readTree(profile.versionJson(), "Forge version.json");
            var node = root.get("libraries");
            if (node == null || !node.isArray()) {
                return List.of();
            }
            for (var entry : node) {
                libraries.add(Library.parse(entry));
            }
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.libraryListFailed", "Forge", String.valueOf(e.getMessage())), e);
        }
        return List.copyOf(libraries);
    }

    /**
     * Converts the launch profile's libraries into download entries.
     *
     * <p>Artifacts the profile lists without a URL are produced by processors (the
     * patched game jar, for example) — they are not downloadable and are skipped
     * here; their presence is enforced through {@link InstallPlan.ProcessedOutput}s.
     */
    public static List<ManagedFile> versionLibraryFiles(List<Library> libraries) {
        List<ManagedFile> files = new ArrayList<>(libraries.size());
        for (Library library : libraries) {
            Library.Artifact artifact = library.downloads().artifact();
            if (artifact == null || !artifact.hasUrl()) {
                continue;
            }
            files.add(new ManagedFile(
                    "libraries/" + artifact.path(),
                    artifact.integrity(),
                    URI.create(artifact.url()),
                    false));
        }
        return List.copyOf(files);
    }

    /** Maps one processor's raw argument templates to typed arguments. */
    static List<InstallPlan.ProcArg> mapArguments(
            List<String> rawArguments,
            InstallerProfile profile,
            String minecraftVersion,
            String installerRelativePath) {
        List<InstallPlan.ProcArg> arguments = new ArrayList<>(rawArguments.size());
        for (String raw : rawArguments) {
            arguments.add(mapArgument(raw, profile, minecraftVersion, installerRelativePath));
        }
        return List.copyOf(arguments);
    }

    private static InstallPlan.ProcArg mapArgument(
            String raw,
            InstallerProfile profile,
            String minecraftVersion,
            String installerRelativePath) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return new InstallPlan.ProcArg.Literal("");
        }
        if ("{BINPATCH}".equals(value)) {
            return new InstallPlan.ProcArg.BinPatch();
        }
        if ("{MINECRAFT_JAR}".equals(value)) {
            return new InstallPlan.ProcArg.GameFile(versionJarPath(minecraftVersion));
        }
        if ("{INSTALLER}".equals(value)) {
            return new InstallPlan.ProcArg.GameFile(installerRelativePath);
        }
        if ("{SIDE}".equals(value)) {
            return new InstallPlan.ProcArg.Literal("client");
        }
        if (value.startsWith("{ROOT}/")) {
            return new InstallPlan.ProcArg.GameFile(value.substring("{ROOT}/".length()));
        }
        if (value.startsWith("{LIBRARY_DIR}/")) {
            return new InstallPlan.ProcArg.GameFile(
                    "libraries/" + value.substring("{LIBRARY_DIR}/".length()));
        }
        if (value.length() >= 2 && value.startsWith("[") && value.endsWith("]")) {
            // The installer's own `[group:artifact:version:classifier@ext]` syntax
            // marks an argument that must be resolved to a library file.
            String inner = value.substring(1, value.length() - 1).trim();
            Optional<MavenCoordinates.Coordinate> coordinate = parseCoordinate(inner);
            if (coordinate.isPresent()) {
                return new InstallPlan.ProcArg.GameFile(
                        "libraries/" + coordinate.get().mavenPath());
            }
            return new InstallPlan.ProcArg.Literal(inner);
        }
        if (value.startsWith("{") && value.endsWith("}") && value.indexOf('}') == value.length() - 1) {
            String key = value.substring(1, value.length() - 1);
            Optional<InstallerProfile.DataValue> bound = profile.binding(key, "client");
            if (bound.isPresent()) {
                return toArgument(bound.get(), key);
            }
        }
        return new InstallPlan.ProcArg.Literal(value);
    }

    /** Turns one resolved {@code data} binding into an argument. */
    private static InstallPlan.ProcArg toArgument(InstallerProfile.DataValue bound, String key) {
        if (bound instanceof InstallerProfile.DataValue.MavenArtifact artifact) {
            return new InstallPlan.ProcArg.GameFile("libraries/" + artifact.coordinate().mavenPath());
        }
        if (bound instanceof InstallerProfile.DataValue.ArchiveEntry entry) {
            // Only the binary patch is extracted from the installer jar; every other
            // archive-relative binding would need a second extraction mechanism.
            return "BINPATCH".equals(key)
                    ? new InstallPlan.ProcArg.BinPatch()
                    : new InstallPlan.ProcArg.Literal(entry.entry());
        }
        String literal = ((InstallerProfile.DataValue.Literal) bound).value();
        return new InstallPlan.ProcArg.Literal(literal);
    }

    /**
     * Maps a processor's {@code outputs} block to expected files.
     *
     * <p>The published value is a placeholder ({@code {MC_SLIM_SHA}}) that must be
     * resolved through {@code data}; when it does not resolve to a SHA-1 the output
     * is still listed so existence is checked, but without an invented hash.
     */
    public static List<InstallPlan.ProcessedOutput> mapOutputs(
            InstallerProfile.Processor processor, InstallerProfile profile) {
        if (!processor.hasOutputs()) {
            return List.of();
        }
        Map<String, String> resolved = new LinkedHashMap<>();
        processor.outputs().forEach((key, hint) -> {
            String path = resolveOutputPath(key, profile);
            if (path == null) {
                return;
            }
            resolved.put(path, resolveSha1(hint, profile));
        });
        List<InstallPlan.ProcessedOutput> outputs = new ArrayList<>(resolved.size());
        resolved.forEach((path, sha1) -> outputs.add(new InstallPlan.ProcessedOutput(path, sha1)));
        return List.copyOf(outputs);
    }

    /** Resolves one output key (a placeholder or a bare path) to a relative path. */
    private static String resolveOutputPath(String key, InstallerProfile profile) {
        String value = key == null ? "" : key.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.startsWith("{") && value.endsWith("}")) {
            Optional<InstallerProfile.DataValue> bound =
                    profile.binding(value.substring(1, value.length() - 1), "client");
            if (bound.isEmpty()) {
                return null;
            }
            InstallerProfile.DataValue data = bound.get();
            if (data instanceof InstallerProfile.DataValue.MavenArtifact artifact) {
                return "libraries/" + artifact.coordinate().mavenPath();
            }
            if (data instanceof InstallerProfile.DataValue.Literal literal) {
                return normalizeRelative(literal.value());
            }
            return null;
        }
        return normalizeRelative(value);
    }

    /** Resolves a checksum hint; returns empty when it is not a SHA-1. */
    private static String resolveSha1(String hint, InstallerProfile profile) {
        String value = hint == null ? "" : hint.trim();
        if (value.isEmpty()) {
            return "";
        }
        if (value.startsWith("{") && value.endsWith("}")) {
            Optional<InstallerProfile.DataValue> bound =
                    profile.binding(value.substring(1, value.length() - 1), "client");
            if (bound.isPresent()
                    && bound.get() instanceof InstallerProfile.DataValue.Literal literal) {
                value = literal.value().trim();
            } else {
                return "";
            }
        }
        String normalized = MetadataMapper.normalizeHex(value);
        return normalized.matches("[0-9a-f]{40}") ? normalized : "";
    }

    private static String normalizeRelative(String path) {
        String value = path == null ? "" : path.replace('\\', '/').trim();
        while (value.startsWith("/")) {
            value = value.substring(1);
        }
        return value.isEmpty() ? null : value;
    }

    /** Whether this processor is the Mojang mappings download step. */
    private static boolean isDownloadMojmaps(List<String> arguments) {
        for (String argument : arguments) {
            if (argument != null && "DOWNLOAD_MOJMAPS".equals(argument.trim())) {
                return true;
            }
        }
        return false;
    }

    private static boolean needsBinaryPatch(List<InstallPlan.ProcArg> arguments) {
        for (InstallPlan.ProcArg argument : arguments) {
            if (argument instanceof InstallPlan.ProcArg.BinPatch) {
                return true;
            }
        }
        return false;
    }

    /** The processor jars plus their declared dependencies, as library paths. */
    private static List<String> classpath(InstallerProfile.Processor processor) {
        List<String> classpath = new ArrayList<>(processor.classpath().size());
        for (String dependency : processor.classpath()) {
            Optional<MavenCoordinates.Coordinate> coordinate = parseCoordinate(dependency);
            coordinate.ifPresent(value -> classpath.add("libraries/" + value.mavenPath()));
        }
        return List.copyOf(classpath);
    }

    /** A short, stable label for logs and the UI. */
    private static String processorName(InstallerProfile.Processor processor) {
        String jar = processor.jar() == null ? "" : processor.jar();
        int lastColon = jar.lastIndexOf(':');
        String artifact = lastColon < 0 ? jar : jar.substring(0, lastColon);
        return artifact.isBlank() ? io.github.mcxz.app.i18n.Messages.english("phase.forgePostProcess") : artifact;
    }

    /**
     * The Java release a game version needs, used when the metadata omits it.
     *
     * <p>Neither Forge's nor NeoForge's {@code version.json} carries
     * {@code javaVersion} (measured on 1.14.4, 1.20.1, 1.21.1 and 26.3 build 66),
     * so the requirement has to come from the game version. The boundaries are the
     * ones the game itself uses: 1.17 raised it to 16, 1.18 to 17, 1.20.5 to 21,
     * and the 26.x generation to 25.
     */
    static int inferJavaMajor(String minecraftVersion) {
        String mc = minecraftVersion == null ? "" : minecraftVersion.trim();
        if (mc.isEmpty()) {
            return 0;
        }
        if (!mc.startsWith("1.")) {
            // The 26.x+ scheme.
            return JAVA_25;
        }
        String rest = mc.substring(2);
        int dot = rest.indexOf('.');
        String minorText = dot < 0 ? rest : rest.substring(0, dot);
        int minor;
        try {
            minor = Integer.parseInt(minorText);
        } catch (NumberFormatException e) {
            return 0;
        }
        if (minor <= 16) {
            return JAVA_8;
        }
        if (minor == 17) {
            return JAVA_16;
        }
        if (minor <= 20) {
            // 1.20.5 and later need 21; the .x part decides.
            int patch = patchOf(rest, dot);
            return patch >= 5 ? JAVA_21 : JAVA_17;
        }
        return JAVA_21;
    }

    private static int patchOf(String rest, int dot) {
        if (dot < 0) {
            return 0;
        }
        String tail = rest.substring(dot + 1);
        int end = 0;
        while (end < tail.length() && Character.isDigit(tail.charAt(end))) {
            end++;
        }
        try {
            return Integer.parseInt(tail.substring(0, end));
        } catch (NumberFormatException | StringIndexOutOfBoundsException e) {
            return 0;
        }
    }

    /**
     * Reads {@code javaVersion.majorVersion} from the launch profile, falling back
     * to the game version.
     */
    public static int requiredJavaMajor(String versionJson, String minecraftVersion) {
        int fromJson = majorFromVersionJson(versionJson);
        return fromJson > 0 ? fromJson : inferJavaMajor(minecraftVersion);
    }

    private static int majorFromVersionJson(String versionJson) {
        if (versionJson == null || versionJson.isBlank()) {
            return 0;
        }
        try {
            var root = MetadataMapper.readTree(versionJson, "loader version.json");
            var javaNode = root.get("javaVersion");
            if (javaNode == null || !javaNode.isObject()) {
                return 0;
            }
            long major = MetadataMapper.optionalLong(javaNode, "majorVersion", 0L);
            return major > 0 ? (int) major : 0;
        } catch (MetadataMapper.MetadataException | RuntimeException e) {
            return 0;
        }
    }

    /** Game-directory-relative path of the vanilla client jar. */
    static String versionJarPath(String minecraftVersion) {
        String mc = minecraftVersion.trim();
        return "versions/" + mc + "/" + mc + ".jar";
    }

    /**
     * Ensures the written profile's {@code id} matches the directory it lives in.
     *
     * <p>The integration test asserts this equality, and launchers key their
     * lookups on it, so a profile that kept the vendor id would be silently
     * unusable.
     */
    public static String normalizedProfile(String versionJson, String versionId) {
        try {
            String current = MetadataMapper.optionalText(
                    MetadataMapper.readTree(versionJson, "loader version.json"), "id", "");
            if (versionId.equals(current)) {
                return versionJson;
            }
            return LoaderSupport.withNormalizedProfileId(versionJson, versionId);
        } catch (MetadataMapper.MetadataException | IOException e) {
            return versionJson;
        }
    }

    /** Attaches the launch profile's libraries to the recipe, for placeholder lookups. */
    public static InstallerProfile withLibraries(InstallerProfile profile, List<Library> versionLibraries) {
        if (versionLibraries.isEmpty()) {
            return profile;
        }
        List<InstallerProfile.Library> extra = new ArrayList<>();
        for (Library library : versionLibraries) {
            Library.Artifact artifact = library.downloads().artifact();
            if (artifact == null || !artifact.hasUrl()) {
                continue;
            }
            Optional<MavenCoordinates.Coordinate> coordinate = parseCoordinate(library.name());
            if (coordinate.isEmpty()) {
                continue;
            }
            extra.add(new InstallerProfile.Library(coordinate.get(), artifact.integrity(),
                    baseOf(artifact.url(), coordinate.get())));
        }
        List<InstallerProfile.Library> merged = new ArrayList<>(profile.libraries());
        merged.addAll(extra);
        return new InstallerProfile(
                profile.spec(),
                profile.minecraftVersion(),
                profile.versionId(),
                profile.profileName(),
                profile.path(),
                profile.versionJson(),
                merged,
                profile.processors(),
                profile.data());
    }

    private static String baseOf(String url, MavenCoordinates.Coordinate coordinate) {
        String path = coordinate.mavenPath();
        int index = url.lastIndexOf('/' + path);
        return index < 0 ? "" : url.substring(0, index + 1);
    }

    static Optional<MavenCoordinates.Coordinate> parseCoordinate(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(MavenCoordinates.parse(name.trim()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** SHA-1 of a UTF-8 string, used by tests to build fixtures. */
    static String sha1Of(String text) {
        return ForgeInstallerSupport.sha1Of(text);
    }
}
