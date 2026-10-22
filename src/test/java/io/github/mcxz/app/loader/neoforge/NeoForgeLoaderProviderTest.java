package io.github.mcxz.app.loader.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.loader.BinaryFetcher;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.loader.forge.InstallerProfileReader;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Offline tests of {@link NeoForgeLoaderProvider#prepare}.
 *
 * <h2>Same fixtures, different assertions than Forge</h2>
 *
 * <p>The payloads are the documents shipped inside
 * {@code neoforge-21.1.264-installer.jar} and
 * {@code neoforge-26.3.0.95-installer.jar}, packed into a synthetic jar in
 * memory. The assertions deliberately cover the places where NeoForge differs
 * from Forge, because those are the places where sharing code could silently
 * apply the wrong rule:
 *
 * <ul>
 *   <li>the version id omits the game version ({@code neoforge-21.1.264});
 *   <li>the {@code releases/} prefix must survive into every artifact URL, or
 *       each one 404s on the mirror;
 *   <li>{@code --skipIfExists} must never be added — NeoForge's tooling rejects
 *       the flag instead of honouring it;
 *   <li>no processor declares {@code outputs}, so no output may be invented:
 *       a fabricated {@code ProcessedOutput} would fail install verification.
 * </ul>
 */
class NeoForgeLoaderProviderTest {

    private static final String MC = "1.21.1";
    private static final String LOADER = "21.1.264";
    private static final String VERSION_ID = "neoforge-21.1.264";
    private static final String MAVEN_ROOT = "https://maven.neoforged.net/releases/";
    private static final String INSTALLER_PATH =
            "libraries/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-installer.jar";
    private static final String INSTALLER_URI =
            MAVEN_ROOT + "net/neoforged/neoforge/21.1.264/neoforge-21.1.264-installer.jar";
    private static final String METADATA_URL =
            MAVEN_ROOT + "net/neoforged/neoforge/maven-metadata.xml";

    private static final String METADATA_1_21_1 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <metadata><groupId>net.neoforged</groupId><artifactId>neoforge</artifactId>
            <versioning><versions>
              <version>21.1.0</version>
              <version>21.1.264</version>
              <version>21.3.100</version>
            </versions></versioning></metadata>
            """;

    private static final String METADATA_26_3 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <metadata><groupId>net.neoforged</groupId><artifactId>neoforge</artifactId>
            <versioning><versions>
              <version>26.3.0.9</version>
              <version>26.3.0.95</version>
            </versions></versioning></metadata>
            """;

    private static String fixture(String name) throws IOException {
        try (InputStream in =
                NeoForgeLoaderProviderTest.class.getResourceAsStream("/fixtures/" + name)) {
            assertNotNull(in, "test fixture missing: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static byte[] installerJar(String installProfile, String versionJson) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(400_000);
        try (JarOutputStream jar = new JarOutputStream(buffer)) {
            jar.putNextEntry(new JarEntry(InstallerProfileReader.VERSION_JSON_ENTRY));
            jar.write(versionJson.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(new JarEntry(InstallerProfileReader.INSTALL_PROFILE_ENTRY));
            jar.write(installProfile.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return buffer.toByteArray();
    }

    private static byte[] installerJar_21_1_264() throws IOException {
        return installerJar(
                fixture("neoforge-21.1.264-install_profile.json"),
                fixture("neoforge-21.1.264-version.json"));
    }

    private static String sha1(byte[] body) {
        try {
            StringBuilder hex = new StringBuilder(40);
            for (byte value : MessageDigest.getInstance("SHA-1").digest(body)) {
                hex.append(String.format(Locale.ROOT, "%02x", value));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class StubMetadata implements MetadataFetcher {
        private final Map<String, String> responses = new HashMap<>();
        private final List<URI> requested = new ArrayList<>();

        @Override
        public String fetch(URI uri) throws IOException {
            requested.add(uri);
            String body = responses.get(uri.toString());
            if (body == null) {
                throw new IOException("no stub for " + uri);
            }
            return body;
        }
    }

    private static final class StubBinaries implements BinaryFetcher {
        private final Map<String, byte[]> responses = new HashMap<>();
        private final List<URI> requested = new ArrayList<>();

        @Override
        public byte[] fetch(URI uri) throws IOException {
            requested.add(uri);
            byte[] body = responses.get(uri.toString());
            if (body == null) {
                throw new IOException("no stub for " + uri);
            }
            return body;
        }
    }

    private static NeoForgeLoaderProvider provider(StubMetadata metadata, StubBinaries binaries) {
        return new NeoForgeLoaderProvider(
                metadata, LoaderMetaSource.single(URI.create(MAVEN_ROOT)), binaries);
    }

    private static NeoForgeLoaderProvider healthy(StubMetadata metadata, StubBinaries binaries)
            throws IOException {
        byte[] jar = installerJar_21_1_264();
        binaries.responses.put(INSTALLER_URI, jar);
        metadata.responses.put(METADATA_URL, METADATA_1_21_1);
        metadata.responses.put(INSTALLER_URI + ".sha1", sha1(jar) + "  neoforge-installer.jar\n");
        return provider(metadata, binaries);
    }

    @Test
    @DisplayName("the version id omits the game version")
    void versionIdOmitsGameVersion() {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        assertEquals(VERSION_ID, provider(metadata, binaries).resultingVersionId(MC, LOADER));
        // Same loader build, different game version: the id does not move, which is
        // why prepare() must cross-check the game version instead of trusting the id.
        assertEquals(VERSION_ID, provider(metadata, binaries).resultingVersionId("1.21.2", LOADER));
    }

    @Test
    @DisplayName("prepare returns downloads, a profile write and six processor steps")
    void prepareBuildsPlan() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);

        // 1.21.1 needs Java 21 to run; the version json carries no javaVersion field,
        // so this is the inference path.
        assertEquals(21, addition.requiredJavaMajor());

        assertTrue(addition.files().stream()
                .anyMatch(file -> file.relativePath().equals(INSTALLER_PATH)));
        assertEquals(6, addition.steps().stream()
                        .filter(step -> step instanceof InstallPlan.ProcessorStep)
                        .count(),
                "NeoForge 21.1.264 runs five side-agnostic processors plus one client-only");
        InstallPlan.WriteTextStep write = addition.steps().stream()
                .filter(step -> step instanceof InstallPlan.WriteTextStep)
                .map(step -> (InstallPlan.WriteTextStep) step)
                .findFirst()
                .orElseThrow();
        assertEquals(0, addition.steps().indexOf(write), "the profile must be written first");
        assertEquals("versions/" + VERSION_ID + "/" + VERSION_ID + ".json", write.relativePath());
    }

    @Test
    @DisplayName("the written profile inherits from the requested game version")
    void profileInheritsFromRequestedVersion() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);
        String content = addition.steps().stream()
                .filter(step -> step instanceof InstallPlan.WriteTextStep)
                .map(step -> ((InstallPlan.WriteTextStep) step).content())
                .findFirst()
                .orElseThrow();

        var parsed = MetadataMapper.mapper().readTree(content);
        assertEquals(VERSION_ID, parsed.get("id").asText());
        assertEquals("1.21.1", parsed.get("inheritsFrom").asText());
        assertEquals("cpw.mods.bootstraplauncher.BootstrapLauncher",
                parsed.get("mainClass").asText());
    }

    @Test
    @DisplayName("every artifact URL keeps the releases/ prefix")
    void artifactUrlsKeepReleasesPrefix() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);

        int neoHosted = 0;
        for (ManagedFile file : addition.files()) {
            String url = file.urlToDownload().toString();
            // Some NeoForge libraries are hosted by Mojang instead (commons-lang3 and
            // friends); those keep their own host and must not be re-pointed.
            if (!url.contains("maven.neoforged.net")) {
                continue;
            }
            neoHosted++;
            // Dropping "releases/" turns every NeoForge artifact into a 404 on the
            // mirror, so this is a correctness requirement, not cosmetics.
            assertTrue(url.startsWith(MAVEN_ROOT),
                    () -> "NeoForge artifact lost the releases/ prefix: " + url);
        }
        assertTrue(neoHosted > 40,
                "most NeoForge libraries come from the NeoForge maven, but only "
                        + neoHosted + " did");
        assertTrue(addition.files().stream()
                        .anyMatch(file -> file.relativePath()
                                .endsWith("fancymodloader/loader/4.0.45/loader-4.0.45.jar")),
                "a runtime loader jar must be among the downloads");
    }

    @Test
    @DisplayName("no processor declares outputs, so no output is invented")
    void noInventedOutputs() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);
        for (InstallPlan.InstallStep step : addition.steps()) {
            if (step instanceof InstallPlan.ProcessorStep processor) {
                assertTrue(processor.outputs().isEmpty(),
                        () -> "no stated output to verify, so none may be claimed: "
                                + processor.processorName());
            }
        }
    }

    @Test
    @DisplayName("--skipIfExists is never added, because NeoForge rejects it")
    void skipIfExistsIsNeverAdded() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);
        for (InstallPlan.InstallStep step : addition.steps()) {
            if (!(step instanceof InstallPlan.ProcessorStep processor)) {
                continue;
            }
            for (InstallPlan.ProcArg argument : processor.arguments()) {
                if (argument instanceof InstallPlan.ProcArg.Literal literal) {
                    // Passing an option the tool does not know aborts the processor
                    // with UnrecognizedOptionException; measured on installertools 2.1.2.
                    assertFalse(literal.value().equals("--skipIfExists"),
                            () -> "NeoForge tooling has no such flag: " + processor.processorName());
                }
            }
        }
    }

    @Test
    @DisplayName("only client-side and side-agnostic processors are planned")
    void clientSideFiltering() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);

        List<InstallPlan.ProcessorStep> processors = addition.steps().stream()
                .filter(step -> step instanceof InstallPlan.ProcessorStep)
                .map(step -> (InstallPlan.ProcessorStep) step)
                .toList();
        List<String> literals = new ArrayList<>();
        for (InstallPlan.ProcessorStep processor : processors) {
            for (InstallPlan.ProcArg argument : processor.arguments()) {
                if (argument instanceof InstallPlan.ProcArg.Literal literal) {
                    literals.add(literal.value());
                }
            }
        }

        // Measured on the shipped profile: of ten processors, four are server-only
        // (sides=["server"]), one is client-only, five declare no sides and so run
        // for both. Six reach the client plan.
        assertEquals(6, processors.size());

        // The installertools jar is shared by several side-agnostic steps, so its
        // presence proves nothing; the tasks it is asked to run do.
        assertFalse(literals.contains("EXTRACT_FILES"),
                () -> "the server-only script extraction must not run for the client: " + literals);
        assertFalse(literals.contains("BUNDLER_EXTRACT"),
                () -> "the server-only bundler extraction must not run for the client: " + literals);
        assertTrue(literals.contains("MCP_DATA"), "mappings generation is side-agnostic");
        assertTrue(literals.contains("MERGE_MAPPING"), "mapping merge is side-agnostic");
        assertTrue(literals.contains("DOWNLOAD_MOJMAPS"), "mojmaps are needed for the client too");

        // The one client-only processor, by both jar and shape.
        assertTrue(processors.stream()
                        .anyMatch(processor -> processor.mainJarPath().contains("jarsplitter")),
                "the client needs its jarsplitter step");
        assertTrue(processors.stream()
                        .anyMatch(processor -> processor.mainJarPath().contains("AutoRenamingTool")),
                "the srg rename step must be planned");
    }

    @Test
    @DisplayName("a game version the build does not target is refused")
    void mismatchedGameVersionIsRefused() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        NeoForgeLoaderProvider provider = healthy(metadata, binaries);
        // 21.1.264 is Minecraft 1.21.1. Asking for 1.20.1 must fail rather than patch
        // the wrong game version.
        IOException failure = assertThrows(IOException.class, () -> provider.prepare("1.20.1", LOADER));
        assertTrue(failure.getMessage().contains("1.21.1"), failure.getMessage());
    }

    @Test
    @DisplayName("a tampered installer jar is refused before it becomes instructions")
    void tamperedInstallerIsRefused() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        byte[] jar = installerJar_21_1_264();
        binaries.responses.put(INSTALLER_URI, jar);
        metadata.responses.put(INSTALLER_URI + ".sha1", sha1(new byte[] {1, 2, 3}));

        MetadataFetcher.MetadataIOException failure = assertThrows(
                MetadataFetcher.MetadataIOException.class,
                () -> provider(metadata, binaries).prepare(MC, LOADER));
        assertEquals(ErrorType.CHECKSUM_MISMATCH, failure.error().type());
    }

    @Test
    @DisplayName("listVersions exposes only the builds for the requested game version")
    void listVersions() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        metadata.responses.put(METADATA_URL, METADATA_1_21_1);
        List<LoaderVersion> versions = provider(metadata, binaries).listVersions("1.21.1");
        assertEquals(List.of("21.1.264", "21.1.0"),
                versions.stream().map(LoaderVersion::version).toList(),
                "newest first, and the 21.3 family must not leak in");
        assertEquals(LoaderId.NEOFORGE, versions.get(0).loader());

        // NeoForge never shipped for 1.20.1: an empty list is the honest answer.
        metadata.responses.put(METADATA_URL, METADATA_1_21_1);
        assertTrue(provider(metadata, binaries).listVersions("1.20.1").isEmpty());
    }

    @Test
    @DisplayName("the 26.3 generation is discovered through the same folded scheme")
    void discoversNewestGeneration() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        metadata.responses.put(METADATA_URL, METADATA_26_3);
        List<LoaderVersion> versions = provider(metadata, binaries).listVersions("26.3");
        assertEquals(List.of("26.3.0.95", "26.3.0.9"),
                versions.stream().map(LoaderVersion::version).toList());
    }

    @Test
    @DisplayName("the 26.3 installer runs a single side-agnostic patching processor")
    void newestGenerationPipeline() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        String installerUri =
                MAVEN_ROOT + "net/neoforged/neoforge/26.3.0.95/neoforge-26.3.0.95-installer.jar";
        String installerPath =
                "libraries/net/neoforged/neoforge/26.3.0.95/neoforge-26.3.0.95-installer.jar";
        byte[] jar = installerJar(
                fixture("neoforge-26.3.0.95-install_profile.json"),
                fixture("neoforge-26.3.0.95-version.json"));
        binaries.responses.put(installerUri, jar);
        metadata.responses.put(installerUri + ".sha1", sha1(jar));

        LoaderProvider.LoaderAddition addition =
                provider(metadata, binaries).prepare("26.3", "26.3.0.95");

        assertEquals("neoforge-26.3.0.95",
                provider(metadata, binaries).resultingVersionId("26.3", "26.3.0.95"));
        // One 2-processor profile, of which exactly one is side-agnostic and so runs
        // for the client too; the server-side EXTRACT_FILES step is dropped.
        assertEquals(1, addition.steps().stream()
                .filter(step -> step instanceof InstallPlan.ProcessorStep)
                .count());
        InstallPlan.ProcessorStep processor = addition.steps().stream()
                .filter(step -> step instanceof InstallPlan.ProcessorStep)
                .map(step -> (InstallPlan.ProcessorStep) step)
                .findFirst()
                .orElseThrow();
        assertTrue(processor.arguments().stream().anyMatch(argument ->
                        argument instanceof InstallPlan.ProcArg.Literal literal
                                && literal.value().equals("PROCESS_MINECRAFT_JAR")),
                "the modern pipeline patches the game jar in one step");
        assertEquals(25, addition.requiredJavaMajor(),
                "26.3 targets Java 25, so the warning must fire on a Java 21 runtime");
    }
}
