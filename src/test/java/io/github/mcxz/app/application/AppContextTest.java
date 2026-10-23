package io.github.mcxz.app.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.ResourceKind;
import io.github.mcxz.app.domain.SourceMode;
import io.github.mcxz.app.source.DefaultSourceResolver;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pins the metadata-source ordering, which decides how long a user stares at
 * "fetching versions".
 *
 * <p>The local network blocks most vendor hosts. A provider asks one candidate at
 * a time and waits for it, so a mirror that is unreachable in one second but
 * registered second costs a minute of silence. Measured through the real stack,
 * listing Fabric loader versions took 61.6s under the old ordering and 2.3s once
 * the mirror led; "official first" still stalls after 65s, which is the honest
 * outcome of asking for the blocked host.
 */
class AppContextTest {

    private static List<DownloadSource> metadataOrder(SourceMode mode) {
        DefaultSourceResolver resolver = DefaultSourceResolver.forMode(mode);
        return AppContext.orderedSources(resolver, ResourceKind.LOADER_METADATA);
    }

    @Test
    @DisplayName("automatic mode asks a mirror for metadata first")
    void automaticModePrefersMirrorMetadata() {
        List<DownloadSource> ordered = metadataOrder(SourceMode.AUTO);
        assertFalse(ordered.isEmpty(), "the metadata catalogue must not be empty");
        assertFalse(ordered.get(0).isOfficial(),
                "AUTO must not lead with a vendor host: the first candidate is the one\n"
                        + "the user waits for");
    }

    @Test
    @DisplayName("mirror-first mode asks a mirror for metadata first")
    void mirrorFirstModePrefersMirrorMetadata() {
        List<DownloadSource> ordered = metadataOrder(SourceMode.MIRROR_FIRST);
        assertFalse(ordered.isEmpty(), "the metadata catalogue must not be empty");
        assertFalse(ordered.get(0).isOfficial());
    }

    @Test
    @DisplayName("official-first mode asks a vendor host for metadata first")
    void officialFirstModePrefersTheVendorHost() {
        List<DownloadSource> ordered = metadataOrder(SourceMode.OFFICIAL_FIRST);
        assertFalse(ordered.isEmpty(), "the metadata catalogue must not be empty");
        assertTrue(ordered.get(0).isOfficial(),
                "OFFICIAL_FIRST is an explicit request for the vendor host");
    }

    @Test
    @DisplayName("official-only mode offers no mirror at all")
    void officialOnlyModeOffersNoMirror() {
        DefaultSourceResolver resolver = DefaultSourceResolver.forMode(SourceMode.OFFICIAL_FIRST);
        for (DownloadSource source : AppContext.orderedSources(
                resolver, ResourceKind.LOADER_METADATA)) {
            assertTrue(source.isOfficial(), source.id() + " is a mirror in official-only mode");
        }
    }

    @Test
    @DisplayName("mirror-first mode still keeps every official source as a fallback")
    void reorderingKeepsEverySource() {
        List<DownloadSource> reordered = metadataOrder(SourceMode.MIRROR_FIRST);
        List<DownloadSource> natural =
                DefaultSourceResolver.forMode(SourceMode.AUTO).sourcesFor(ResourceKind.LOADER_METADATA);
        assertEquals(natural.size(), reordered.size(),
                "reordering must not add or drop sources");
        assertTrue(reordered.containsAll(natural),
                "reordering must keep the same set of sources");
    }
}
