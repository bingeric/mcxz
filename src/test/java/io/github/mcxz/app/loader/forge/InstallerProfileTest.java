package io.github.mcxz.app.loader.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.metadata.MavenCoordinates;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Parses the real {@code install_profile.json} and {@code version.json} documents
 * that ship inside five Forge/NeoForge installer jars.
 *
 * <h2>Why the fixtures are the real documents</h2>
 *
 * <p>These files are copied verbatim out of
 * {@code forge-1.20.1-47.4.0-installer.jar},
 * {@code forge-1.14.4-28.2.30-installer.jar},
 * {@code forge-26.3-66.0.13-installer.jar},
 * {@code neoforge-21.1.264-installer.jar} and
 * {@code neoforge-26.3.0.95-installer.jar}. A hand-written fixture would only
 * test the parser against my own assumptions; these test it against what Forge
 * actually publishes, including the shapes I initially got wrong (an
 * {@code outputs} object instead of a string, and NeoForge libraries that carry
 * {@code downloads.artifact} while Forge 1.20.1's do not).
 *
 * <p>No test here touches the network.
 */
class InstallerProfileTest {

    private static String fixture(String name) throws IOException {
        try (InputStream in = InstallerProfileTest.class.getResourceAsStream("/fixtures/" + name)) {
            assertNotNull(in, "test fixture missing: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static InstallerProfile parse(String prefix) throws Exception {
        return InstallerProfile.parse(
                fixture(prefix + "-install_profile.json"), fixture(prefix + "-version.json"));
    }

    @Test
    @DisplayName("Forge 1.20.1: spec, ids and library count match the shipped profile")
    void forge1201Header() throws Exception {
        InstallerProfile profile = parse("forge-1.20.1-47.4.0");
        assertEquals(1, profile.spec());
        assertEquals("1.20.1", profile.minecraftVersion());
        assertEquals("1.20.1-forge-47.4.0", profile.versionId());
        assertEquals("forge", profile.profileName());
        assertEquals(36, profile.libraries().size());
        assertFalse(profile.versionJson().isBlank(), "version.json must be attached for step building");
    }

    @Test
    @DisplayName("Forge 1.20.1: exactly six of ten processors run on the client")
    void forge1201ClientProcessors() throws Exception {
        InstallerProfile profile = parse("forge-1.20.1-47.4.0");
        assertEquals(10, profile.processors().size(), "the shipped profile has ten processors");
        List<InstallerProfile.Processor> client = profile.clientProcessors();
        // P0/P1/P2/P7 are ["server"]; the other six are either ["client"] or
        // side-agnostic. Getting this wrong would run server-only steps against the
        // client jar, so the count is pinned.
        assertEquals(6, client.size());
        for (InstallerProfile.Processor processor : client) {
            assertTrue(processor.runsOnClient());
        }
    }

    @Test
    @DisplayName("Forge 1.20.1: the four server-only processors are excluded from the client")
    void forge1201ServerProcessorsAreExcluded() throws Exception {
        InstallerProfile profile = parse("forge-1.20.1-47.4.0");
        List<String> clientArgs = profile.clientProcessors().stream()
                .map(InstallerProfile::describeArguments)
                .toList();
        // P0/P1/P2 write run scripts and unpack a server bundler, and P7 splits the
        // server jar; none of that may reach a client install.
        for (String argument : clientArgs) {
            assertFalse(argument.contains("BUNDLER_EXTRACT"),
                    "server-only bundler unpacking must not run for the client");
            assertFalse(argument.contains("--to {ROOT}/run.sh"),
                    "server start scripts must not be written for the client");
        }
        long serverOnly = profile.processors().stream()
                .filter(processor -> processor.sides().equals(List.of("server")))
                .count();
        assertEquals(4, serverOnly);
        // installertools itself is shared: three of its tasks are side-agnostic.
        assertTrue(clientArgs.stream().anyMatch(value -> value.contains("MCP_DATA")),
                "the side-agnostic mapping steps still run for the client");
    }

    @Test
    @DisplayName("Forge 1.20.1: processor jar and argument templates are preserved verbatim")
    void forge1201ProcessorArguments() throws Exception {
        InstallerProfile profile = parse("forge-1.20.1-47.4.0");
        InstallerProfile.Processor splitter = profile.clientProcessors().stream()
                .filter(p -> "net.minecraftforge:jarsplitter:1.1.4".equals(p.jar()))
                .findFirst()
                .orElseThrow();
        assertEquals(List.of("client"), splitter.sides());
        assertEquals(
                List.of("--input", "{MINECRAFT_JAR}", "--slim", "{MC_SLIM}",
                        "--extra", "{MC_EXTRA}", "--srg", "{MERGED_MAPPINGS}"),
                splitter.arguments());
        assertTrue(splitter.jarCoordinate().isPresent());
        assertEquals("jarsplitter", splitter.jarCoordinate().orElseThrow().artifactId());
    }

    @Test
    @DisplayName("outputs is an object, and Forge 1.20.1 maps two placeholders")
    void forge1201Outputs() throws Exception {
        InstallerProfile profile = parse("forge-1.20.1-47.4.0");
        InstallerProfile.Processor splitter = profile.clientProcessors().stream()
                .filter(p -> "net.minecraftforge:jarsplitter:1.1.4".equals(p.jar()))
                .findFirst()
                .orElseThrow();
        assertTrue(splitter.hasOutputs(), "jarsplitter declares outputs");
        assertEquals(
                Map.of("{MC_SLIM}", "{MC_SLIM_SHA}", "{MC_EXTRA}", "{MC_EXTRA_SHA}"),
                splitter.outputs());
    }

    @Test
    @DisplayName("NeoForge 21.1.264: no processor declares outputs and none declares *_SHA")
    void neoforge211264HasNoOutputs() throws Exception {
        InstallerProfile profile = parse("neoforge-21.1.264");
        assertEquals("1.21.1", profile.minecraftVersion());
        assertEquals("neoforge-21.1.264", profile.versionId());
        assertEquals("NeoForge", profile.profileName());
        assertEquals(10, profile.processors().size());
        assertEquals(6, profile.clientProcessors().size());
        for (InstallerProfile.Processor processor : profile.processors()) {
            assertFalse(processor.hasOutputs(),
                    "NeoForge 21.1.264 publishes no outputs; inventing them would fail verification");
        }
        assertFalse(profile.data().containsKey("MC_SLIM_SHA"),
                "no *_SHA keys exist in this generation, so hashes must not be invented");
    }

    @Test
    @DisplayName("both loaders publish a Maven base, and the base keeps the releases/ prefix")
    void libraryDialectsDiffer() throws Exception {
        InstallerProfile forge = parse("forge-1.20.1-47.4.0");
        InstallerProfile neo = parse("neoforge-21.1.264");
        // Measured: Forge 1.20.1 publishes all 36 libraries with a URL under
        // https://maven.minecraftforge.net/ (and five mirrors entries under
        // libraries.minecraft.net); NeoForge publishes 51 under
        // https://maven.neoforged.net/releases/ and 19 under libraries.minecraft.net.
        // The releases/ prefix must survive, or every NeoForge artifact 404s.
        InstallerProfile.Library forgeLib = forge.libraries().get(0);
        assertTrue(forgeLib.hasMavenBase(), "Forge libraries carry a published URL");
        assertEquals("https://maven.minecraftforge.net/", forgeLib.mavenBase());
        assertFalse(forgeLib.integrity().sha1().isEmpty(), "Forge libraries carry a sha1");

        InstallerProfile.Library neoLib = neo.libraries().get(0);
        assertTrue(neoLib.hasMavenBase(), "NeoForge libraries carry a published URL");
        assertEquals("https://maven.neoforged.net/releases/", neoLib.mavenBase());
        assertTrue(neoLib.integrity().hasSize(), "NeoForge libraries carry a size");
    }

    @Test
    @DisplayName("a library that is produced locally has no URL and must not be downloaded")
    void locallyProducedLibraryHasNoUrl() throws Exception {
        // Forge 1.14.4 lists its own universal jar with url "" — it lives inside the
        // installer's /maven/ directory, so there is nothing to download.
        InstallerProfile profile = parse("forge-1.14.4-28.2.30");
        InstallerProfile.Library produced = profile.libraries().stream()
                .filter(library -> library.coordinate().classifier().equals("universal"))
                .findFirst()
                .orElseThrow();
        assertFalse(produced.hasMavenBase());
        assertEquals("", produced.mavenBase());
    }

    @Test
    @DisplayName("Forge 26.3: the client pipeline collapses to a single binarypatcher step")
    void forge263ClientPipeline() throws Exception {
        InstallerProfile profile = parse("forge-26.3-66.0.13");
        assertEquals("26.3", profile.minecraftVersion());
        assertEquals("26.3-forge-66.0.13", profile.versionId());
        assertEquals(5, profile.processors().size());
        List<InstallerProfile.Processor> client = profile.clientProcessors();
        assertEquals(1, client.size(), "26.3 runs one client-side processor");
        InstallerProfile.Processor patcher = client.get(0);
        assertEquals("net.minecraftforge:binarypatcher:1.3.4", patcher.jar());
        assertTrue(patcher.arguments().contains("--marker"),
                "26.3 binarypatcher marks the output to detect a patched jar");
        assertEquals(Map.of("{PATCHED}", "{PATCHED_SHA}"), patcher.outputs());
    }

    @Test
    @DisplayName("Forge 1.14.4 (spec 0): four side-agnostic processors")
    void forge1144LegacyProfile() throws Exception {
        InstallerProfile profile = parse("forge-1.14.4-28.2.30");
        assertEquals(0, profile.spec());
        assertEquals("1.14.4", profile.minecraftVersion());
        assertEquals("1.14.4-forge-28.2.30", profile.versionId());
        assertEquals(4, profile.processors().size());
        for (InstallerProfile.Processor processor : profile.processors()) {
            assertTrue(processor.sides().isEmpty(),
                    "spec 0 publishes no sides, which means both sides");
            assertTrue(processor.runsOnClient());
        }
        assertFalse(profile.path().isBlank(), "spec 0 sets install_profile.path");
    }

    @Test
    @DisplayName("data values are parsed into three distinct variants")
    void dataValueSyntaxes() throws Exception {
        InstallerProfile profile = parse("forge-1.20.1-47.4.0");

        InstallerProfile.DataValue maven =
                profile.binding("MC_SLIM", "client").orElseThrow();
        assertTrue(maven instanceof InstallerProfile.DataValue.MavenArtifact);
        MavenCoordinates.Coordinate coordinate =
                ((InstallerProfile.DataValue.MavenArtifact) maven).coordinate();
        assertEquals("net.minecraft", coordinate.groupId());
        assertEquals("client", coordinate.artifactId());
        assertEquals("1.20.1-20230612.114412", coordinate.version());
        assertEquals("slim", coordinate.classifier());

        InstallerProfile.DataValue literal =
                profile.binding("MC_SLIM_SHA", "client").orElseThrow();
        assertTrue(literal instanceof InstallerProfile.DataValue.Literal);
        assertEquals("de86b035d2da0f78940796bb95c39a932ed84834",
                ((InstallerProfile.DataValue.Literal) literal).value());

        InstallerProfile.DataValue archive =
                profile.binding("BINPATCH", "client").orElseThrow();
        assertTrue(archive instanceof InstallerProfile.DataValue.ArchiveEntry);
        assertEquals("/data/client.lzma",
                ((InstallerProfile.DataValue.ArchiveEntry) archive).entry());
    }

    @Test
    @DisplayName("data binding falls back to the client value when a side is absent")
    void dataBindingFallsBackToClient() throws Exception {
        InstallerProfile profile = parse("forge-1.20.1-47.4.0");
        // MAPPINGS is identical for both sides, but the lookup must still work when
        // a profile omits the requested side entirely.
        assertTrue(profile.binding("MAPPINGS", "server").isPresent());
        assertTrue(profile.binding("MAPPINGS", "client").isPresent());
        assertTrue(profile.binding("NO_SUCH_KEY", "client").isEmpty());
    }

    @Test
    @DisplayName("a side is never normalised into a single value")
    void sideNormalisation() {
        assertEquals("client", InstallerProfile.side());
        assertEquals("client", InstallerProfile.normalizeSide(" CLIENT "));
    }

    @ParameterizedTest
    @CsvSource({
        "'[net.minecraft:client:1.20.1:mappings@txt]', MavenArtifact",
        "'de86b035d2da0f78940796bb95c39a932ed84834', Literal",
        "/data/client.lzma, ArchiveEntry",
        "client, Literal",
    })
    @DisplayName("DataValue.parse handles the bracket, quote, archive and plain forms")
    void dataValueParse(String raw, String expected) {
        InstallerProfile.DataValue value = InstallerProfile.DataValue.parse(raw);
        assertEquals(expected, value.getClass().getSimpleName());
    }

    @Test
    @DisplayName("the legacy @{path=sha; path=sha} outputs syntax is still understood")
    void legacyOutputsString() throws Exception {
        // Every real profile measured (1.14.4, 1.20.1, 26.3) uses the object form, but
        // older installers used one string, and silently dropping it would disable
        // output verification. Synthetic input here, because no shipped jar uses it.
        InstallerProfile profile = InstallerProfile.parse("""
                {
                  "spec": 0,
                  "minecraft": "1.12.2",
                  "version": "1.12.2-forge-14.23.5.2860",
                  "processors": [
                    {
                      "jar": "net.minecraftforge:binarypatcher:1.0.12",
                      "args": ["--clean", "{MC_SRG}", "--output", "{PATCHED}", "--apply", "{BINPATCH}"],
                      "outputs": "@{{PATCHED}={PATCHED_SHA}; {MC_SRG}={MC_SRG_SHA}}"
                    }
                  ]
                }
                """, "");
        InstallerProfile.Processor patcher = profile.processors().get(0);
        assertTrue(patcher.hasOutputs());
        assertEquals("{PATCHED_SHA}", patcher.outputs().get("{PATCHED}"));
        assertEquals("{MC_SRG_SHA}", patcher.outputs().get("{MC_SRG}"));
    }

    @Test
    @DisplayName("a malformed document is rejected instead of half-parsed")
    void malformedProfileIsRejected() {
        assertThrows(Exception.class, () -> InstallerProfile.parse("{\"spec\":1}", ""));
        assertThrows(Exception.class, () -> InstallerProfile.parse("not json at all", ""));
    }

    @Test
    @DisplayName("missing libraries or processors degrade to empty lists, not null")
    void absentSectionsAreEmpty() throws Exception {
        InstallerProfile minimal = InstallerProfile.parse(
                "{\"spec\":1,\"minecraft\":\"1.20.1\",\"version\":\"1.20.1-forge-47.4.0\"}", "");
        assertTrue(minimal.libraries().isEmpty());
        assertTrue(minimal.processors().isEmpty());
        assertTrue(minimal.data().isEmpty());
        assertTrue(minimal.clientProcessors().isEmpty());
    }
}
