package io.github.mcxz.app.loader.forge;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * End-to-end tests of {@link ForgeLoaderProvider#prepare} with both network
 * capabilities stubbed out.
 *
 * <h2>What is real and what is fake</h2>
 *
 * <p>The {@code install_profile.json} and {@code version.json} payloads are the
 * documents shipped inside {@code forge-1.20.1-47.4.0-installer.jar}; they are
 * packed into a synthetic jar in memory so the whole path (jar bytes, SHA-1
 * sidecar check, entry extraction, plan building) runs without a socket. Only
 * the HTTP responses are invented.
 *
 * <p>The tests therefore lock down the behaviour the application layer relies on:
 * the installer jar appears as a download, every processor dependency appears as
 * a download, the profile is written under the exact version id, and a tampered
 * jar is refused before it can become instructions.
 */
class ForgeLoaderProviderTest {

    private static final String MC = "1.20.1";
    private static final String LOADER = "47.4.0";
    private static final String VERSION_ID = "1.20.1-forge-47.4.0";
    private static final String MAVEN_ROOT = "https://maven.minecraftforge.net/";
    private static final String INSTALLER_PATH =
            "libraries/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar";
    private static final String INSTALLER_URI =
            MAVEN_ROOT + "net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar";

    private static final String METADATA_URL =
            MAVEN_ROOT + "net/minecraftforge/forge/maven-metadata.xml";

    private static final String MIRROR_METADATA_URL =
            "https://maven.creeperhost.net/net/minecraftforge/forge/maven-metadata.xml";

    private static final String METADATA = """
            <?xml version="1.0" encoding="UTF-8"?>
            <metadata><groupId>net.minecraftforge</groupId><artifactId>forge</artifactId>
            <versioning><versions>
              <version>1.20.1-47.4.0</version>
              <version>1.20.1-47.4.28</version>
            </versions></versioning></metadata>
            """;

    private static String fixture(String name) throws IOException {
        try (InputStream in = ForgeLoaderProviderTest.class.getResourceAsStream("/fixtures/" + name)) {
            assertNotNull(in, "test fixture missing: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Packs the two real documents into an installer-shaped jar. */
    private static byte[] installerJar() throws IOException {
        String installProfile = fixture("forge-1.20.1-47.4.0-install_profile.json");
        String versionJson = fixture("forge-1.20.1-47.4.0-version.json");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(200_000);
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

    /** Serves fixed text per URL and records every request. */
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

    private static ForgeLoaderProvider provider(StubMetadata metadata, StubBinaries binaries) {
        return new ForgeLoaderProvider(
                metadata,
                LoaderMetaSource.single(URI.create(MAVEN_ROOT)),
                binaries);
    }

    /** A provider whose jar and sidecar agree. */
    private static ForgeLoaderProvider healthy(StubMetadata metadata, StubBinaries binaries)
            throws IOException {
        byte[] jar = installerJar();
        binaries.responses.put(INSTALLER_URI, jar);
        metadata.responses.put(METADATA_URL, METADATA);
        metadata.responses.put(INSTALLER_URI + ".sha1", sha1(jar) + "  forge-installer.jar\n");
        return provider(metadata, binaries);
    }

    @Test
    @DisplayName("prepare returns downloads, a profile write and six processor steps")
    void prepareBuildsPlan() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);

        assertFalse(addition.files().isEmpty());
        assertTrue(addition.files().stream().anyMatch(file -> file.relativePath().equals(INSTALLER_PATH)));
        assertTrue(addition.steps().stream().anyMatch(step -> step instanceof InstallPlan.WriteTextStep));
        long processorSteps = addition.steps().stream()
                .filter(step -> step instanceof InstallPlan.ProcessorStep)
                .count();
        assertEquals(6, processorSteps);
        assertEquals(17, addition.requiredJavaMajor());
    }

    @Test
    @DisplayName("the installer jar is listed with the verified size and sha1")
    void installerIsVerifiedDownload() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        LoaderProvider.LoaderAddition addition = healthy(metadata, binaries).prepare(MC, LOADER);
        ManagedFile installer = addition.files().stream()
                .filter(file -> file.relativePath().equals(INSTALLER_PATH))
                .findFirst()
                .orElseThrow();
        assertTrue(installer.isDownloadable());
        assertEquals(INSTALLER_URI, installer.urlToDownload().toString());
        // The sha1 came from the publisher's .sha1 sidecar and was checked against
        // the bytes; FileIntegrity.UNKNOWN would mean an unverified download.
        assertEquals(40, installer.integrity().sha1().length());
        assertTrue(installer.integrity().isVerifiable());
        assertTrue(installer.integrity().hasSize());
        assertFalse(installer.executable());
    }

    @Test
    @DisplayName("the profile is written under the version id the loader reports")
    void profilePathMatchesVersionId() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        ForgeLoaderProvider provider = healthy(metadata, binaries);
        String versionId = provider.resultingVersionId(MC, LOADER);
        assertEquals(VERSION_ID, versionId);

        LoaderProvider.LoaderAddition addition = provider.prepare(MC, LOADER);
        InstallPlan.WriteTextStep write = addition.steps().stream()
                .filter(step -> step instanceof InstallPlan.WriteTextStep)
                .map(step -> (InstallPlan.WriteTextStep) step)
                .findFirst()
                .orElseThrow();
        assertEquals("versions/" + versionId + "/" + versionId + ".json", write.relativePath());
        // Launchers and RealInstallTest key on this equality. Parsed rather than
        // string-matched, because the shipped document is pretty-printed.
        com.fasterxml.jackson.databind.JsonNode parsed =
                io.github.mcxz.app.metadata.MetadataMapper.mapper().readTree(write.content());
        assertEquals(versionId, parsed.get("id").asText(),
                "written profile id must equal the directory name");
        assertEquals("1.20.1", parsed.get("inheritsFrom").asText(),
                "the profile must still inherit from the vanilla version");
        assertEquals("cpw.mods.bootstraplauncher.BootstrapLauncher",
                parsed.get("mainClass").asText());
    }

    @Test
    @DisplayName("the profile is written first so processors can rely on it")
    void profileIsWrittenBeforeProcessors() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        List<InstallPlan.InstallStep> steps = healthy(metadata, binaries).prepare(MC, LOADER).steps();
        assertInstanceOf(InstallPlan.WriteTextStep.class, steps.get(0));
        for (int index = 1; index < steps.size(); index++) {
            assertInstanceOf(InstallPlan.ProcessorStep.class, steps.get(index),
                    "only the first step writes text; the rest are processors");
        }
    }

    @Test
    @DisplayName("every file the plan downloads has an https URL")
    void everyDownloadIsSecure() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        List<ManagedFile> files = healthy(metadata, binaries).prepare(MC, LOADER).files();
        for (ManagedFile file : files) {
            assertTrue(file.isDownloadable(), "nothing in the Forge plan is produced without a URL: "
                    + file.relativePath());
            assertTrue(file.urlToDownload().toString().startsWith("https://"),
                    "insecure url for " + file.relativePath());
        }
    }

    @Test
    @DisplayName("both the install profile and the launch profile contribute downloads")
    void bothLibrarySetsAreDownloaded() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        List<String> paths = healthy(metadata, binaries).prepare(MC, LOADER).files().stream()
                .map(ManagedFile::relativePath)
                .toList();
        // install_profile libraries: the tooling the processors need.
        assertTrue(paths.contains(
                        "libraries/net/minecraftforge/jarsplitter/1.1.4/jarsplitter-1.1.4.jar"),
                "processor tooling must be downloaded");
        // version.json libraries: what the launcher needs at run time.
        assertTrue(paths.contains(
                        "libraries/cpw/mods/bootstraplauncher/1.1.2/bootstraplauncher-1.1.2.jar"),
                "launch-time libraries must be downloaded");
        assertTrue(paths.contains(
                        "libraries/net/minecraftforge/forge/1.20.1-47.4.0/"
                                + "forge-1.20.1-47.4.0-universal.jar"),
                "the Forge universal jar is a launch-time mod, not a processor output");
    }

    @Test
    @DisplayName("no download duplicates another once de-duplicated")
    void noDuplicateDownloads() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        List<ManagedFile> files = healthy(metadata, binaries).prepare(MC, LOADER).files();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (ManagedFile file : files) {
            seen.merge(file.deduplicationKey(), 1, Integer::sum);
        }
        seen.forEach((path, count) -> assertEquals(1, count, "duplicate download: " + path));
    }

    @Test
    @DisplayName("the sha1 sidecar is looked up across all candidates, not only the vendor host")
    void sidecarFailsOverToMirror() throws Exception {
        // Regression: the sidecar used to be fetched from the vendor URI alone. On a
        // network where that host accepts the connection but never finishes the TLS
        // exchange, the plan waited out the full stall window even though the jar
        // itself had already arrived from a mirror in about a second. Checksum and
        // payload must travel over the same candidate set.
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        byte[] jar = installerJar();
        String path = "net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar";
        URI mirrorUri = URI.create("https://maven.creeperhost.net/" + path);

        // The mirror answers for both the jar and its sidecar; the vendor host
        // answers for neither, which is what its stall looks like to the caller.
        binaries.responses.put(mirrorUri.toString(), jar);
        metadata.responses.put(MIRROR_METADATA_URL, METADATA);
        metadata.responses.put(mirrorUri + ".sha1", sha1(jar) + "  forge-installer.jar\n");

        ForgeLoaderProvider provider = new ForgeLoaderProvider(
                metadata,
                relativePath -> List.of(
                        URI.create(MAVEN_ROOT + relativePath),
                        URI.create("https://maven.creeperhost.net/" + relativePath)),
                binaries);

        LoaderProvider.LoaderAddition addition = provider.prepare(MC, LOADER);

        assertAll(
                () -> assertFalse(addition.files().isEmpty(),
                        "the mirror must be able to satisfy the whole plan"),
                () -> assertTrue(
                        metadata.requested.stream().anyMatch(uri -> uri.toString().startsWith(
                                "https://maven.creeperhost.net/")),
                        "the sidecar must have been tried against the mirror host"),
                () -> assertEquals(40,
                        addition.files().stream()
                                .filter(file -> file.relativePath().equals(INSTALLER_PATH))
                                .findFirst().orElseThrow().integrity().sha1().length(),
                        "a mirror-sourced sidecar must still produce a verified download"));
    }

    @Test
    @DisplayName("a jar whose bytes do not match the published sha1 is rejected")
    void tamperedJarIsRejected() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        byte[] jar = installerJar();
        binaries.responses.put(INSTALLER_URI, jar);
        metadata.responses.put(METADATA_URL, METADATA);
        metadata.responses.put(INSTALLER_URI + ".sha1",
                "0000000000000000000000000000000000000000\n");

        MetadataFetcher.MetadataIOException failure = assertThrows(
                MetadataFetcher.MetadataIOException.class,
                () -> provider(metadata, binaries).prepare(MC, LOADER));
        assertEquals(ErrorType.CHECKSUM_MISMATCH, failure.error().type());
    }

    @Test
    @DisplayName("a missing or empty sha1 sidecar blocks the install instead of trusting bytes")
    void missingSidecarIsFatal() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        binaries.responses.put(INSTALLER_URI, installerJar());
        metadata.responses.put(METADATA_URL, METADATA);

        MetadataFetcher.MetadataIOException failure = assertThrows(
                MetadataFetcher.MetadataIOException.class,
                () -> provider(metadata, binaries).prepare(MC, LOADER));
        assertEquals(ErrorType.METADATA_INVALID, failure.error().type());

        metadata.responses.put(INSTALLER_URI + ".sha1", "   \n");
        failure = assertThrows(MetadataFetcher.MetadataIOException.class,
                () -> provider(metadata, binaries).prepare(MC, LOADER));
        assertEquals(ErrorType.METADATA_INVALID, failure.error().type());
    }

    @Test
    @DisplayName("a jar missing install_profile.json fails with a readable message")
    void jarWithoutProfileIsRejected() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(buffer)) {
            jar.putNextEntry(new JarEntry(InstallerProfileReader.VERSION_JSON_ENTRY));
            jar.write(fixture("forge-1.20.1-47.4.0-version.json").getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        byte[] broken = buffer.toByteArray();

        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        binaries.responses.put(INSTALLER_URI, broken);
        metadata.responses.put(INSTALLER_URI + ".sha1", sha1(broken));

        MetadataFetcher.MetadataIOException failure = assertThrows(
                MetadataFetcher.MetadataIOException.class,
                () -> provider(metadata, binaries).prepare(MC, LOADER));
        assertEquals(ErrorType.METADATA_INVALID, failure.error().type());
        assertTrue(failure.getMessage().contains("install_profile.json")
                        || failure.getMessage().contains("元数据"),
                failure.getMessage());
    }

    @Test
    @DisplayName("an empty jar is refused rather than parsed")
    void emptyJarIsRefused() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        binaries.responses.put(INSTALLER_URI, new byte[0]);
        metadata.responses.put(INSTALLER_URI + ".sha1", sha1(new byte[0]));
        MetadataFetcher.MetadataIOException failure = assertThrows(
                MetadataFetcher.MetadataIOException.class,
                () -> provider(metadata, binaries).prepare(MC, LOADER));
        assertEquals(ErrorType.METADATA_INVALID, failure.error().type());
    }

    @Test
    @DisplayName("listVersions exposes the loader builds from Maven metadata")
    void listVersions() throws Exception {
        StubMetadata metadata = new StubMetadata();
        metadata.responses.put(METADATA_URL, METADATA);
        List<LoaderVersion> versions = provider(metadata, new StubBinaries()).listVersions(MC);
        assertEquals(2, versions.size());
        assertEquals("47.4.28", versions.get(0).version());
        assertEquals("47.4.0", versions.get(1).version());
        assertEquals(LoaderId.FORGE, versions.get(0).loader());
    }

    @Test
    @DisplayName("blank inputs fail before any request is made")
    void blankInputsAreRejected() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        ForgeLoaderProvider provider = healthy(metadata, binaries);
        int before = metadata.requested.size() + binaries.requested.size();
        assertThrows(IOException.class, () -> provider.prepare("", LOADER));
        assertThrows(IOException.class, () -> provider.prepare(MC, " "));
        assertEquals(before, metadata.requested.size() + binaries.requested.size(),
                "a blank argument must not trigger network work");
    }

    @Test
    @DisplayName("the provider declares itself stateless by behaving identically twice")
    void prepareIsRepeatable() throws Exception {
        StubMetadata metadata = new StubMetadata();
        StubBinaries binaries = new StubBinaries();
        ForgeLoaderProvider provider = healthy(metadata, binaries);
        LoaderProvider.LoaderAddition first = provider.prepare(MC, LOADER);
        LoaderProvider.LoaderAddition second = provider.prepare(MC, LOADER);
        assertEquals(first.files().size(), second.files().size());
        assertEquals(first.steps().size(), second.steps().size());
        assertEquals(first.requiredJavaMajor(), second.requiredJavaMajor());
    }

    @Test
    @DisplayName("the loader id and version id conventions are stable")
    void identifiers() {
        ForgeLoaderProvider provider = new ForgeLoaderProvider(
                uri -> "", LoaderMetaSource.single(URI.create(MAVEN_ROOT)), uri -> new byte[0]);
        assertEquals(LoaderId.FORGE, provider.loaderId());
        assertEquals("1.20.1-forge-47.4.0", provider.resultingVersionId("1.20.1", "47.4.0"));
        assertEquals("26.3-forge-66.0.13", provider.resultingVersionId(" 26.3 ", " 66.0.13 "));
    }
}
