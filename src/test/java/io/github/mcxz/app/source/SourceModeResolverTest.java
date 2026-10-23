package io.github.mcxz.app.source;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.ResourceKind;
import io.github.mcxz.app.domain.SourceMode;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests that each {@link SourceMode} produces a different, correct catalogue.
 *
 * <p>The three modes exist because one ordering is not right for every network,
 * so these tests pin down what differs between them. A mode that produced the
 * same catalogue as another would be a setting that does nothing.
 */
class SourceModeResolverTest {

    private static final URI ASSET =
            URI.create("https://resources.download.minecraft.net/ab/abcdef0123456789");

    @Test
    @DisplayName("auto enables mirrors and keeps the measured per-route preference")
    void autoBehavesLikeTheOldDefault() {
        DefaultSourceResolver resolver = DefaultSourceResolver.forMode(SourceMode.AUTO);

        assertAll(
                () -> assertTrue(resolver.useMirrors(),
                        "auto must allow mirror routes"),
                () -> assertFalse(resolver.preferMirrorFirst(),
                        "auto must let the measured route preference decide"),
                () -> assertEquals(SourceMode.AUTO, resolver.mode()));
    }

    @Test
    @DisplayName("official-first offers no mirror sources at all")
    void officialFirstHidesMirrors() {
        DefaultSourceResolver resolver = DefaultSourceResolver.forMode(SourceMode.OFFICIAL_FIRST);

        for (ResourceKind kind : ResourceKind.values()) {
            List<DownloadSource> sources = resolver.sourcesFor(kind);
            assertAll(
                    () -> assertFalse(sources.isEmpty(),
                            "official-first must still find a source for " + kind),
                    () -> assertTrue(sources.stream().allMatch(DownloadSource::isOfficial),
                            "official-first offered a mirror for " + kind + ": " + sources));
        }
    }

    @Test
    @DisplayName("mirror-first keeps every mirror and reports the preference")
    void mirrorFirstPrefersMirrors() {
        DefaultSourceResolver resolver = DefaultSourceResolver.forMode(SourceMode.MIRROR_FIRST);

        assertAll(
                () -> assertTrue(resolver.useMirrors(), "mirrors must stay available"),
                () -> assertTrue(resolver.preferMirrorFirst(),
                        "the explicit choice must override the per-route measurement"),
                () -> assertEquals(SourceMode.MIRROR_FIRST, resolver.mode()),
                // The measured exception still exists on the resolver, but the
                // engine is told to ignore it: preferMirrorFirst wins.
                () -> assertTrue(resolver.preferOfficialFirst(ASSET),
                        "the asset route is still the measured exception"));
    }

    @Test
    @DisplayName("all three modes keep the official source reachable")
    void officialRemainsAvailableInEveryMode() {
        // A mirror outage must never make an install impossible, so even
        // mirror-first has to keep the vendor host in the catalogue.
        for (SourceMode mode : SourceMode.values()) {
            DefaultSourceResolver resolver = DefaultSourceResolver.forMode(mode);
            for (ResourceKind kind : ResourceKind.values()) {
                assertTrue(resolver.sourcesFor(kind).stream().anyMatch(DownloadSource::isOfficial),
                        mode + " lost the official source for " + kind);
            }
        }
    }

    @Test
    @DisplayName("the mode can be changed after the resolver is built")
    void modeIsMutable() {
        // The setting is changeable while the window is open, and every layer
        // shares one resolver instance, so the change has to be visible without
        // rebuilding the application context.
        DefaultSourceResolver resolver = DefaultSourceResolver.forMode(SourceMode.AUTO);
        assertTrue(resolver.useMirrors());

        resolver.setMode(SourceMode.OFFICIAL_FIRST);
        assertAll(
                () -> assertEquals(SourceMode.OFFICIAL_FIRST, resolver.mode()),
                () -> assertFalse(resolver.useMirrors(), "the new mode must take effect"),
                () -> assertFalse(resolver.preferMirrorFirst()));

        resolver.setMode(SourceMode.MIRROR_FIRST);
        assertAll(
                () -> assertTrue(resolver.preferMirrorFirst()),
                () -> assertTrue(resolver.useMirrors()));
    }

    @Test
    @DisplayName("a null mode degrades to auto instead of throwing")
    void nullModeFallsBackToAuto() {
        assertAll(
                () -> assertEquals(SourceMode.AUTO, DefaultSourceResolver.forMode(null).mode()),
                () -> {
                    DefaultSourceResolver resolver =
                            DefaultSourceResolver.forMode(SourceMode.MIRROR_FIRST);
                    resolver.setMode(null);
                    assertEquals(SourceMode.AUTO, resolver.mode());
                });
    }

    @Test
    @DisplayName("the legacy factories still map to the modes they used to mean")
    void legacyFactoriesKeepTheirMeaning() {
        assertAll(
                () -> assertEquals(SourceMode.AUTO, DefaultSourceResolver.withMirror().mode()),
                () -> assertEquals(SourceMode.OFFICIAL_FIRST,
                        DefaultSourceResolver.officialOnly().mode()));
    }
}
