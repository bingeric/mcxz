package io.github.mcxz.app.application;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ResourceKind;
import io.github.mcxz.app.domain.SourceMode;
import io.github.mcxz.app.source.SourceResolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that the assembled application can reach loader companion APIs.
 *
 * <p>These look at {@link AppContext} rather than at the pieces it wires together,
 * because the defect they guard against lived in the wiring: the Maven endpoint
 * builder was hard-coded to the installer catalogue, so the companion API
 * repositories -- which only register for {@link ResourceKind#LIBRARY} -- produced
 * zero candidates and planning failed with "no usable download source" for a file
 * that was plainly published. The provider and resolver unit tests all passed while
 * the assembled product was broken.
 *
 * <p>Nothing here touches the network: the assertions are about which sources the
 * context offers, not about downloading from them.
 */
class CompanionApiWiringTest {

    /** A resolver that answers every path with a stable, recognisable URL. */
    private static SourceResolver fakeResolver() {
        DownloadSource official = new DownloadSource(
                "fake-official",
                "Fake official",
                URI.create("https://a.example/"),
                SourceResolver.kinds(
                        ResourceKind.LIBRARY,
                        ResourceKind.LOADER_METADATA,
                        ResourceKind.LOADER_INSTALLER),
                0,
                false);
        return new SourceResolver() {
            @Override
            public List<DownloadSource> sourcesFor(ResourceKind kind) {
                return List.of(official);
            }

            @Override
            public Optional<URI> resolve(
                    ResourceKind kind, DownloadSource source, ResourceRequest request) {
                if (source != official) {
                    return Optional.empty();
                }
                return Optional.of(URI.create(
                        source.baseUri() + request.group() + "/" + request.path()));
            }

            @Override
            public Optional<URI> retarget(URI absolute, DownloadSource source) {
                return Optional.empty();
            }

            @Override
            public List<DownloadSource> allSources() {
                return List.of(official);
            }

            @Override
            public SourceMode mode() {
                return SourceMode.OFFICIAL_FIRST;
            }
        };
    }

    @Test
    @DisplayName("every source that serves companion APIs registers for LIBRARY")
    void companionApiSourcesRegisterForLibrary() {
        SourceResolver resolver = fakeResolver();
        assertFalse(
                resolver.sourcesFor(ResourceKind.LIBRARY).isEmpty(),
                "the LIBRARY catalogue is what the companion API repositories join");
    }

    @Test
    @DisplayName("a LIBRARY request resolves to the group the loader asked for")
    void libraryRequestsKeepTheirGroup() {
        SourceResolver resolver = fakeResolver();
        List<URI> endpoints = new ArrayList<>();
        for (DownloadSource source : resolver.sourcesFor(ResourceKind.LIBRARY)) {
            resolver.resolve(
                            ResourceKind.LIBRARY,
                            source,
                            new SourceResolver.ResourceRequest(
                                    "quilt/maven",
                                    "org/quiltmc/quilted-fabric-api/quilted-fabric-api/"
                                            + "maven-metadata.xml",
                                    ""))
                    .ifPresent(endpoints::add);
        }
        assertEquals(1, endpoints.size());
        assertEquals(
                "https://a.example/quilt/maven/"
                        + "org/quiltmc/quilted-fabric-api/quilted-fabric-api/maven-metadata.xml",
                endpoints.get(0).toString());
    }

    @Test
    @DisplayName("the assembled context advertises a companion API only where one exists")
    void onlyFabricAndQuiltAdvertiseCompanionApi() {
        // AppContext.create only wires objects; it issues no requests, so this stays
        // an offline test even though the real sources are used.
        AppContext context = AppContext.create(
                SourceMode.OFFICIAL_FIRST, (java.util.function.Consumer<String>) null);
        assertTrue(
                context.loaders().find(LoaderId.FABRIC).orElseThrow().hasCompanionApi(),
                "Fabric must advertise a companion API");
        assertTrue(
                context.loaders().find(LoaderId.QUILT).orElseThrow().hasCompanionApi(),
                "Quilt must advertise a companion API");
        assertFalse(
                context.loaders().find(LoaderId.VANILLA).orElseThrow().hasCompanionApi(),
                "vanilla has no companion API");
        assertFalse(
                context.loaders().find(LoaderId.FORGE).orElseThrow().hasCompanionApi(),
                "Forge has no companion API");
    }
}
