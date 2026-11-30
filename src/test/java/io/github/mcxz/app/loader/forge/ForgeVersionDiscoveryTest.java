package io.github.mcxz.app.loader.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Exercises version discovery against Maven metadata, with no network access.
 *
 * <h2>Why the fixture XML is trimmed</h2>
 *
 * <p>Forge's real {@code maven-metadata.xml} is 213 KB / 5094 versions and
 * NeoForge's is 68 KB. Committing those would test the same three code paths
 * thousands of times over. The samples below keep the real entries that matter —
 * the newest 1.20.1, 1.21.1 and 26.3 builds, and NeoForge's 21.1 and 26.3
 * families — and include the awkward ones measured in the real documents: a
 * missing {@code 66.0.1}, a lexically-larger {@code 66.0.9}-vs-{@code 66.0.13}
 * pair, and NeoForge's fourth version component.
 *
 * <p>{@link MetadataFetcher} is a functional interface, so the tests substitute a
 * lambda that serves the sample document and records the endpoints asked for.
 */
class ForgeVersionDiscoveryTest {

    private static final String FORGE_METADATA = """
            <?xml version="1.0" encoding="UTF-8"?>
            <metadata>
              <groupId>net.minecraftforge</groupId>
              <artifactId>forge</artifactId>
              <versioning>
                <latest>26.3-66.1.0</latest>
                <release>26.3-66.1.0</release>
                <versions>
                  <version>1.14.4-28.2.0</version>
                  <version>1.14.4-28.2.26</version>
                  <version>1.14.4-28.2.30</version>
                  <version>1.20.1-47.4.0</version>
                  <version>1.20.1-47.4.9</version>
                  <version>1.20.1-47.4.10</version>
                  <version>1.20.1-47.4.28</version>
                  <version>1.21.1-52.1.0</version>
                  <version>1.21.1-52.1.20</version>
                  <version>26.3-66.0.0</version>
                  <version>26.3-66.0.9</version>
                  <version>26.3-66.0.13</version>
                  <version>26.3-66.1.0</version>
                  <version>1.20.1-47.4.28-sources</version>
                  <version>1.20.1-47.4.28-javadoc</version>
                </versions>
              </versioning>
            </metadata>
            """;

    private static final String NEOFORGE_METADATA = """
            <?xml version="1.0" encoding="UTF-8"?>
            <metadata>
              <groupId>net.neoforged</groupId>
              <artifactId>neoforge</artifactId>
              <versioning>
                <latest>26.3.0.95</latest>
                <release>26.3.0.95</release>
                <versions>
                  <version>20.2.93</version>
                  <version>20.4.253</version>
                  <version>21.0.167</version>
                  <version>21.1.0</version>
                  <version>21.1.264</version>
                  <version>21.3.100</version>
                  <version>26.1.2.122</version>
                  <version>26.2.0.93</version>
                  <version>26.3.0.9</version>
                  <version>26.3.0.95</version>
                </versions>
              </versioning>
            </metadata>
            """;

    private static ForgeVersionDiscovery discovery(String xml, LoaderId loader, List<URI> asked) {
        MetadataFetcher fetcher = uri -> {
            asked.add(uri);
            return xml;
        };
        LoaderMetaSource source = LoaderMetaSource.single(URI.create("https://example.invalid/maven/"));
        return new ForgeVersionDiscovery(fetcher, source, loader);
    }

    private static List<String> versionsFor(ForgeVersionDiscovery discovery, String mc)
            throws IOException {
        List<String> versions = new ArrayList<>();
        for (LoaderVersion version : discovery.listVersions(mc)) {
            versions.add(version.version());
        }
        return versions;
    }

    @Test
    @DisplayName("Forge lists only the requested game version, newest first")
    void forgeListVersions() throws IOException {
        List<String> versions = versionsFor(discovery(FORGE_METADATA, LoaderId.FORGE, new ArrayList<>()), "1.20.1");
        assertEquals(List.of("47.4.28", "47.4.10", "47.4.9", "47.4.0"), versions);
    }

    @Test
    @DisplayName("build numbers are ordered numerically, not as text")
    void numericOrdering() throws IOException {
        List<String> versions = versionsFor(discovery(FORGE_METADATA, LoaderId.FORGE, new ArrayList<>()), "1.20.1");
        // Text order would put 47.4.9 above 47.4.10 and hide the newest build.
        assertTrue(versions.indexOf("47.4.10") < versions.indexOf("47.4.9"));
        List<String> modern = versionsFor(discovery(FORGE_METADATA, LoaderId.FORGE, new ArrayList<>()), "26.3");
        assertEquals(List.of("66.1.0", "66.0.13", "66.0.9", "66.0.0"), modern);
    }

    @Test
    @DisplayName("sources and javadoc artifacts are never offered as loader versions")
    void sourcesExcluded() throws IOException {
        List<String> versions = versionsFor(discovery(FORGE_METADATA, LoaderId.FORGE, new ArrayList<>()), "1.20.1");
        for (String version : versions) {
            assertFalse(version.contains("sources"));
            assertFalse(version.contains("javadoc"));
        }
    }

    @Test
    @DisplayName("NeoForge maps the folded scheme: 21.1.x is Minecraft 1.21.1")
    void neoforgeFoldedScheme() throws IOException {
        List<String> versions = versionsFor(
                discovery(NEOFORGE_METADATA, LoaderId.NEOFORGE, new ArrayList<>()), "1.21.1");
        assertEquals(List.of("21.1.264", "21.1.0"), versions);
    }

    @Test
    @DisplayName("NeoForge handles the four-component 26.x scheme")
    void neoforgeFourComponentScheme() throws IOException {
        List<String> versions = versionsFor(
                discovery(NEOFORGE_METADATA, LoaderId.NEOFORGE, new ArrayList<>()), "26.3");
        assertEquals(List.of("26.3.0.95", "26.3.0.9"), versions);
    }

    @Test
    @DisplayName("a family does not leak into its neighbours")
    void familiesDoNotLeak() throws IOException {
        ForgeVersionDiscovery neo = discovery(NEOFORGE_METADATA, LoaderId.NEOFORGE, new ArrayList<>());
        // 21.1.x entries must not match 1.21 (which only uses 21.0.x), and 21.3
        // must not match 21.1.
        assertEquals(List.of("21.0.167"), versionsFor(neo, "1.21"));
        assertEquals(List.of("21.1.264", "21.1.0"), versionsFor(neo, "1.21.1"));
        assertEquals(List.of("21.3.100"), versionsFor(neo, "1.21.3"));
        assertEquals(List.of(), versionsFor(neo, "1.20.1"),
                "NeoForge never published a build for Minecraft 1.20.1");
    }

    @ParameterizedTest
    @CsvSource({
        // Forge's scheme is a plain prefix.
        "1.20.1, 1.20.1-47.4.0, 47.4.0",
        "26.3, 26.3-66.0.13, 66.0.13",
        // NeoForge folds the game version.
        "1.21.1, 21.1.264, 21.1.264",
        "26.3, 26.3.0.95, 26.3.0.95",
        "1.20.2, 20.2.93, 20.2.93",
    })
    @DisplayName("loaderVersionFor extracts the loader part for both schemes")
    void loaderVersionFor(String mc, String published, String expected) {
        assertEquals(expected, ForgeVersionDiscovery.loaderVersionFor(mc, published));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "1.21-52.0.0",       // different minor
        "1.21.10-52.1.0",    // different patch
        "21.2.0",            // NeoForge family, not this game version
        "1.20.1",            // no loader part at all
        "",
    })
    @DisplayName("unrelated entries are rejected rather than guessed at")
    void unrelatedEntriesRejected(String published) {
        assertNull(ForgeVersionDiscovery.loaderVersionFor("1.20.1", published));
    }

    @Test
    @DisplayName("discovery asks the injected endpoint, not a hard-coded host")
    void usesInjectedEndpoint() throws IOException {
        List<URI> asked = new ArrayList<>();
        ForgeVersionDiscovery forge = discovery(FORGE_METADATA, LoaderId.FORGE, asked);
        forge.listVersions("1.20.1");
        assertEquals(1, asked.size());
        assertEquals("https://example.invalid/maven/net/minecraftforge/forge/maven-metadata.xml",
                asked.get(0).toString());
        assertEquals("net/minecraftforge/forge/maven-metadata.xml", forge.metadataPath());

        List<URI> neoAsked = new ArrayList<>();
        ForgeVersionDiscovery neo = discovery(NEOFORGE_METADATA, LoaderId.NEOFORGE, neoAsked);
        neo.listVersions("1.21.1");
        assertEquals("https://example.invalid/maven/net/neoforged/neoforge/maven-metadata.xml",
                neoAsked.get(0).toString());
    }

    @Test
    @DisplayName("a Maven metadata document with a DOCTYPE is refused, not expanded")
    void doctypeIsRefused() {
        // A hostile maven-metadata.xml must not be able to pull in local files.
        String hostile = """
                <?xml version="1.0"?>
                <!DOCTYPE metadata [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <metadata><versioning><versions><version>&xxe;</version></versions></versioning></metadata>
                """;
        assertThrows(IOException.class, () -> ForgeVersionDiscovery.parseVersions(hostile));
    }

    @Test
    @DisplayName("broken XML is reported as an I/O failure, not a silent empty list")
    void brokenXmlIsReported() {
        assertThrows(IOException.class, () -> ForgeVersionDiscovery.parseVersions("<metadata><oops>"));
    }

    @Test
    @DisplayName("an empty document yields no versions instead of failing")
    void emptyDocument() throws IOException {
        assertEquals(List.of(), ForgeVersionDiscovery.parseVersions(""));
        assertEquals(List.of(), ForgeVersionDiscovery.parseVersions("   "));
        assertTrue(versionsFor(discovery(FORGE_METADATA, LoaderId.FORGE, new ArrayList<>()), " ").isEmpty());
    }

    @Test
    @DisplayName("each listed version reports the loader and the game version it supports")
    void loaderVersionsCarryMetadata() throws IOException {
        ForgeVersionDiscovery forge = discovery(FORGE_METADATA, LoaderId.FORGE, new ArrayList<>());
        List<LoaderVersion> versions = forge.listVersions("1.20.1");
        LoaderVersion newest = versions.get(0);
        assertEquals(LoaderId.FORGE, newest.loader());
        assertEquals("47.4.28", newest.version());
        assertTrue(newest.stable());
        assertTrue(newest.supports("1.20.1"));
        assertFalse(newest.supports("1.21.1"));
    }

    @Test
    @DisplayName("the sort key is a pure function that never collapses distinct versions")
    void sortKeyIsTotal() {
        assertTrue(ForgeVersionDiscovery.sortKey("47.4.10")
                .compareTo(ForgeVersionDiscovery.sortKey("47.4.9")) > 0);
        assertTrue(ForgeVersionDiscovery.sortKey("66.0.13")
                .compareTo(ForgeVersionDiscovery.sortKey("66.0.9")) > 0);
        assertTrue(ForgeVersionDiscovery.sortKey("21.1.264")
                .compareTo(ForgeVersionDiscovery.sortKey("21.1.26")) > 0);
        assertEquals(ForgeVersionDiscovery.sortKey("1.2.3"), ForgeVersionDiscovery.sortKey("1.2.3"));
    }

    @Test
    @DisplayName("only Forge and NeoForge can use this discovery")
    void rejectsForeignLoader() {
        MetadataFetcher fetcher = uri -> "";
        LoaderMetaSource source = LoaderMetaSource.single(URI.create("https://example.invalid/"));
        assertThrows(IllegalArgumentException.class,
                () -> new ForgeVersionDiscovery(fetcher, source, LoaderId.FABRIC));
    }

    @Test
    @DisplayName("the version index is fetched once per call, not once per version")
    void fetchesOnce() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        MetadataFetcher fetcher = uri -> {
            calls.incrementAndGet();
            return FORGE_METADATA;
        };
        ForgeVersionDiscovery discovery = new ForgeVersionDiscovery(
                fetcher, LoaderMetaSource.single(URI.create("https://example.invalid/")), LoaderId.FORGE);
        assertEquals(4, discovery.listVersions("1.20.1").size());
        assertEquals(1, calls.get());
    }
}
