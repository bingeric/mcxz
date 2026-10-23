package io.github.mcxz.app.loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Offline tests for the Fabric API / Quilted Fabric API selection logic. */
class CompanionApiTest {

    private static final String FABRIC_ROOT = "https://maven.fabricmc.net/";
    private static final String QUILT_ROOT =
            "https://maven.quiltmc.org/repository/release/";

    private static final String FABRIC_SHA1 =
            "3e9cdd3e2f827ca9a259df9eb8e31949437b6bd4";
    private static final String QUILT_SHA1 =
            "0328babd93c42cd248fa364445eb0951203a5b4c";

    /** Serves fixed text per URL and records every request. */
    private static final class Stub implements MetadataFetcher {
        private final Map<String, String> responses = new LinkedHashMap<>();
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

    private static String index(String... versions) {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<metadata>\n");
        xml.append("  <versioning>\n    <versions>\n");
        for (String version : versions) {
            xml.append("      <version>").append(version).append("</version>\n");
        }
        xml.append("    </versions>\n  </versioning>\n</metadata>\n");
        return xml.toString();
    }

    private static Stub fabricStub(String... versions) {
        Stub stub = new Stub();
        stub.responses.put(
                FABRIC_ROOT + "net/fabricmc/fabric-api/fabric-api/maven-metadata.xml",
                index(versions));
        return stub;
    }

    private static Stub quiltStub(String... versions) {
        Stub stub = new Stub();
        stub.responses.put(
                QUILT_ROOT + "org/quiltmc/quilted-fabric-api/quilted-fabric-api/maven-metadata.xml",
                index(versions));
        return stub;
    }

    private static LoaderMetaSource root(String mavenRoot) {
        return LoaderMetaSource.single(URI.create(mavenRoot));
    }

    @Test
    @DisplayName("the newest build for a Minecraft version wins, not the last listed")
    void picksTheNewestBuildNotTheLastListed() throws IOException {
        Stub stub = fabricStub(
                "0.92.12+1.20.1", "0.92.9+1.20.1", "0.92.10+1.20.1");
        stub.responses.put(
                FABRIC_ROOT + "net/fabricmc/fabric-api/fabric-api/0.92.12+1.20.1/"
                        + "fabric-api-0.92.12+1.20.1.jar.sha1",
                FABRIC_SHA1);

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.20.1", stub, root(FABRIC_ROOT));

        assertEquals(1, files.size());
        assertEquals("mods/fabric-api-0.92.12+1.20.1.jar", files.get(0).relativePath());
    }

    @Test
    @DisplayName("a numeric comparison beats string order across a digit boundary")
    void ordersVersionsNumerically() {
        assertTrue(CompanionApi.compareVersions("0.92.10+1.20.1", "0.92.9+1.20.1") > 0);
        assertTrue(CompanionApi.compareVersions("0.92.9+1.20.1", "0.92.10+1.20.1") < 0);
        assertEquals(0, CompanionApi.compareVersions("0.92.9+1.20.1", "0.92.9+1.20.1"));
        assertTrue(CompanionApi.compareVersions("0.164.1+26.4", "0.99.5+1.21") > 0);
    }

    @Test
    @DisplayName("only versions carrying the requested Minecraft version are eligible")
    void onlyMatchingMinecraftVersionsAreEligible() throws IOException {
        Stub stub = fabricStub("0.92.4+1.20.1", "0.92.5+1.20.1", "0.116.17+1.21.1");
        stub.responses.put(
                FABRIC_ROOT + "net/fabricmc/fabric-api/fabric-api/0.92.5+1.20.1/"
                        + "fabric-api-0.92.5+1.20.1.jar.sha1",
                FABRIC_SHA1);

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.20.1", stub, root(FABRIC_ROOT));

        assertEquals(1, files.size());
        assertTrue(files.get(0).relativePath().contains("1.20.1"));
        assertFalse(files.get(0).relativePath().contains("1.21.1"));
    }

    @Test
    @DisplayName("a Minecraft version with no published build yields nothing rather than a guess")
    void noMatchingBuildIsAnEmptyResult() throws IOException {
        Stub stub = fabricStub("0.92.4+1.20.1");

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.7.10", stub, root(FABRIC_ROOT));

        assertTrue(files.isEmpty());
    }

    @Test
    @DisplayName("Quilted Fabric API uses a different Minecraft-version separator than Fabric API")
    void quiltedApiUsesItsOwnSeparator() throws IOException {
        assertTrue(CompanionApi.targets(
                CompanionApi.Kind.QUILTED_FABRIC_API, "7.7.0+0.92.2-1.20.1", "1.20.1"));
        assertTrue(CompanionApi.targets(
                CompanionApi.Kind.FABRIC_API, "0.92.12+1.20.1", "1.20.1"));
        // The quilt form would look like a 1.20.1 build to a shared 'last segment'
        // heuristic only by accident; the '0.92.2-1.20.1' tail is what matters.
        assertFalse(CompanionApi.targets(
                CompanionApi.Kind.QUILTED_FABRIC_API, "7.7.0+0.92.2-1.20.4", "1.20.1"));
        assertFalse(CompanionApi.targets(
                CompanionApi.Kind.FABRIC_API, "7.7.0+0.92.2-1.20.1", "1.20.1"));
    }

    @Test
    @DisplayName("a version with no separator or a trailing separator never matches")
    void malformedVersionsDoNotMatch() {
        assertFalse(CompanionApi.targets(CompanionApi.Kind.FABRIC_API, "0.92.12", "1.20.1"));
        assertFalse(CompanionApi.targets(CompanionApi.Kind.FABRIC_API, "0.92.12+", "1.20.1"));
        assertFalse(CompanionApi.targets(CompanionApi.Kind.FABRIC_API, null, "1.20.1"));
        assertFalse(CompanionApi.targets(CompanionApi.Kind.FABRIC_API, "0.92.12+1.20.1", null));
    }

    @Test
    @DisplayName("the published sha1 sidecar becomes the file's integrity")
    void sha1SidecarBecomesIntegrity() throws IOException {
        Stub stub = fabricStub("0.92.12+1.20.1");
        stub.responses.put(
                FABRIC_ROOT + "net/fabricmc/fabric-api/fabric-api/0.92.12+1.20.1/"
                        + "fabric-api-0.92.12+1.20.1.jar.sha1",
                FABRIC_SHA1 + "  fabric-api-0.92.12+1.20.1.jar\n");

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.20.1", stub, root(FABRIC_ROOT));

        FileIntegrity integrity = files.get(0).integrity();
        assertEquals(FABRIC_SHA1, integrity.sha1());
        assertTrue(integrity.isVerifiable());
    }

    @Test
    @DisplayName("a missing sidecar leaves the file unverifiable instead of inventing a digest")
    void missingSidecarLeavesTheFileUnverifiable() throws IOException {
        Stub stub = fabricStub("0.92.12+1.20.1");

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.20.1", stub, root(FABRIC_ROOT));

        assertEquals(1, files.size());
        assertFalse(files.get(0).integrity().isVerifiable());
        assertFalse(files.get(0).integrity().hasAnyHash());
    }

    @Test
    @DisplayName("a garbage sidecar is not mistaken for a digest")
    void garbageSidecarIsIgnored() throws IOException {
        Stub stub = fabricStub("0.92.12+1.20.1");
        stub.responses.put(
                FABRIC_ROOT + "net/fabricmc/fabric-api/fabric-api/0.92.12+1.20.1/"
                        + "fabric-api-0.92.12+1.20.1.jar.sha1",
                "<html>404</html>");

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.20.1", stub, root(FABRIC_ROOT));

        assertFalse(files.get(0).integrity().isVerifiable());
    }

    @Test
    @DisplayName("the download URL points at the published jar on the artifact's own host")
    void downloadUrlPointsAtThePublishedJar() throws IOException {
        Stub stub = fabricStub("0.92.12+1.20.1");

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.20.1", stub, root(FABRIC_ROOT));

        assertEquals(
                "https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/"
                        + "0.92.12+1.20.1/fabric-api-0.92.12+1.20.1.jar",
                files.get(0).urlToDownload().toString());
        assertTrue(files.get(0).isDownloadable());
    }

    @Test
    @DisplayName("Quilted Fabric API resolves from the Quilt Maven layout")
    void quiltedApiResolvesFromQuiltMaven() throws IOException {
        Stub stub = quiltStub("7.3.1+0.89.3-1.20.1", "7.7.0+0.92.2-1.20.1");
        stub.responses.put(
                QUILT_ROOT + "org/quiltmc/quilted-fabric-api/quilted-fabric-api/"
                        + "7.7.0+0.92.2-1.20.1/"
                        + "quilted-fabric-api-7.7.0+0.92.2-1.20.1.jar.sha1",
                QUILT_SHA1);

        List<ManagedFile> files = CompanionApi.resolve(
                CompanionApi.Kind.QUILTED_FABRIC_API, "1.20.1", stub, root(QUILT_ROOT));

        assertEquals(1, files.size());
        assertEquals("mods/quilted-fabric-api-7.7.0+0.92.2-1.20.1.jar",
                files.get(0).relativePath());
        assertEquals(QUILT_SHA1, files.get(0).integrity().sha1());
        assertTrue(files.get(0).urlToDownload().toString().startsWith(QUILT_ROOT));
    }

    @Test
    @DisplayName("Quilted Fabric API stops at 1.20.4, so newer versions resolve to nothing")
    void quiltedApiHasNoBuildForNewerVersions() throws IOException {
        Stub stub = quiltStub("7.7.0+0.92.2-1.20.1", "7.7.0+0.92.2-1.20.4");

        assertTrue(CompanionApi.resolve(
                CompanionApi.Kind.QUILTED_FABRIC_API, "1.21.1", stub, root(QUILT_ROOT))
                .isEmpty());
    }

    @Test
    @DisplayName("the metadata path follows each repository's own layout")
    void metadataPathsFollowRepositoryLayouts() {
        assertEquals(
                "net/fabricmc/fabric-api/fabric-api/maven-metadata.xml",
                CompanionApi.Kind.FABRIC_API.metadataPath());
        assertEquals(
                "org/quiltmc/quilted-fabric-api/quilted-fabric-api/maven-metadata.xml",
                CompanionApi.Kind.QUILTED_FABRIC_API.metadataPath());
    }

    @Test
    @DisplayName("a broken index propagates instead of silently yielding no mod")
    void brokenIndexPropagates() {
        Stub stub = new Stub();
        stub.responses.put(
                FABRIC_ROOT + "net/fabricmc/fabric-api/fabric-api/maven-metadata.xml",
                "not xml at all");

        assertThrows(IOException.class, () -> CompanionApi.fetchPublishedVersions(
                CompanionApi.Kind.FABRIC_API, stub, root(FABRIC_ROOT)));
    }

    @Test
    @DisplayName("each loader maps to its own companion artifact, and none to a loader without one")
    void forLoaderMapsOnlyLoadersWithACompanionApi() {
        assertEquals(CompanionApi.Kind.FABRIC_API,
                CompanionApi.forLoader(LoaderId.FABRIC));
        assertEquals(CompanionApi.Kind.QUILTED_FABRIC_API,
                CompanionApi.forLoader(LoaderId.QUILT));
        assertNull(CompanionApi.forLoader(LoaderId.VANILLA));
        assertNull(CompanionApi.forLoader(LoaderId.FORGE));
        assertNull(CompanionApi.forLoader(LoaderId.NEOFORGE));
    }

    @Test
    @DisplayName("the published version list is returned as the index lists it")
    void fetchPublishedVersionsReturnsTheIndexVerbatim() throws IOException {
        Stub stub = fabricStub("0.92.12+1.20.1", "0.116.17+1.21.1");

        List<String> published = CompanionApi.fetchPublishedVersions(
                CompanionApi.Kind.FABRIC_API, stub, root(FABRIC_ROOT));

        assertEquals(List.of("0.92.12+1.20.1", "0.116.17+1.21.1"), published);
    }

    @Test
    @DisplayName("an empty index is not reported as a parse failure")
    void emptyIndexYieldsNoVersions() throws IOException {
        Stub stub = fabricStub();

        assertTrue(CompanionApi.fetchPublishedVersions(
                CompanionApi.Kind.FABRIC_API, stub, root(FABRIC_ROOT)).isEmpty());
    }

    @Test
    @DisplayName("the jar and sidecar requests both go to the metadata endpoints")
    void requestsReachTheConfiguredEndpoints() throws IOException {
        Stub stub = fabricStub("0.92.12+1.20.1");
        stub.responses.put(
                FABRIC_ROOT + "net/fabricmc/fabric-api/fabric-api/0.92.12+1.20.1/"
                        + "fabric-api-0.92.12+1.20.1.jar.sha1",
                FABRIC_SHA1);

        CompanionApi.resolve(
                CompanionApi.Kind.FABRIC_API, "1.20.1", stub, root(FABRIC_ROOT));

        assertEquals(2, stub.requested.size());
        assertTrue(stub.requested.get(0).toString().endsWith("maven-metadata.xml"));
        assertTrue(stub.requested.get(1).toString().endsWith(".jar.sha1"));
    }

    @Test
    @DisplayName("a coordinate carries the published version and jar extension")
    void coordinateCarriesTheVersion() {
        Map<String, String> ignored = new HashMap<>();
        assertNotNull(ignored);
        assertEquals("fabric-api", CompanionApi.Kind.FABRIC_API
                .coordinate("0.92.12+1.20.1").artifactId());
        assertEquals("0.92.12+1.20.1", CompanionApi.Kind.FABRIC_API
                .coordinate("0.92.12+1.20.1").version());
    }
}
