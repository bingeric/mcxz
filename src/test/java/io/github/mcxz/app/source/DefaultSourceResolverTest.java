package io.github.mcxz.app.source;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.ResourceKind;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the mirror routing rules.
 *
 * <p>The rule under test is "mirrors are only used for routes whose shape we have
 * verified". A route that is wrong here does not fail loudly: it downloads the
 * wrong file or a 404 page and the install breaks much later, so untested routes
 * must resolve to nothing rather than to a guess.
 */
class DefaultSourceResolverTest {

    private static URI resolveWithMirror(String group, String path) {
        DefaultSourceResolver resolver = DefaultSourceResolver.withMirror();
        DownloadSource bmcl = resolver.allSources().stream()
                .filter(source -> source.id().equals("bmclapi"))
                .findFirst()
                .orElseThrow();
        return resolver.resolve(ResourceKind.VERSION_MANIFEST, bmcl,
                new SourceResolver.ResourceRequest(group, path, "")).orElse(null);
    }

    @Test
    @DisplayName("the version manifest is routable through the mirror")
    void manifestRoute() {
        URI uri = resolveWithMirror("minecraft/manifest", "anything");
        assertEquals("https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json",
                uri.toString());
    }

    @Test
    @DisplayName("a version json is routed with its version id substituted")
    void versionJsonRoute() {
        URI uri = resolveWithMirror("minecraft/version-json", "1.21.4");
        assertEquals("https://bmclapi2.bangbang93.com/version/1.21.4/json", uri.toString());
    }

    @Test
    @DisplayName("fabric and forge metadata have verified routes")
    void loaderMetaRoutes() {
        assertEquals("https://bmclapi2.bangbang93.com/fabric-meta/v2/versions/loader/1.21.4",
                resolveWithMirror("fabric/meta", "v2/versions/loader/1.21.4").toString());
        assertEquals("https://bmclapi2.bangbang93.com/forge/minecraft/1.20.1",
                resolveWithMirror("forge/meta", "minecraft/1.20.1").toString());
    }

    @Test
    @DisplayName("quilt metadata has no verified mirror route and must fail safely")
    void quiltRouteIsUnknown() {
        // The BMCL quilt endpoint answers 404 with a service-error document, so
        // routing Quilt through it would produce a metadata parse failure instead
        // of a clean fallback to the official host.
        assertEquals(null, resolveWithMirror("quilt/meta", "v3/versions/loader/1.21.4"));
    }

    @Test
    @DisplayName("an unknown group resolves to nothing rather than a guess")
    void unknownGroupIsNotGuessed() {
        assertEquals(null, resolveWithMirror("something/else", "x"));
        assertEquals(null, resolveWithMirror("minecraft/profile", "x"));
    }

    @Test
    @DisplayName("official-only mode still finds the official source")
    void officialOnlyMode() {
        DefaultSourceResolver resolver = DefaultSourceResolver.officialOnly();
        assertFalse(resolver.useMirrors());
        DownloadSource mojang = resolver.allSources().stream()
                .filter(DownloadSource::isOfficial)
                .findFirst()
                .orElseThrow();
        URI uri = resolver.resolve(ResourceKind.VERSION_MANIFEST, mojang,
                new SourceResolver.ResourceRequest("minecraft/manifest", "x", ""))
                .orElseThrow();
        assertEquals("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json",
                uri.toString());
    }

    @Test
    @DisplayName("with mirrors enabled the mirror is offered for bulk payloads")
    void mirrorIsOfferedForAssets() {
        DefaultSourceResolver resolver = DefaultSourceResolver.withMirror();
        List<DownloadSource> sources = resolver.sourcesFor(ResourceKind.ASSET);
        assertTrue(sources.stream().anyMatch(source -> source.id().equals("bmclapi")),
                "the mirror should be offered for assets");
        assertTrue(sources.stream().anyMatch(DownloadSource::isOfficial),
                "the official source must always remain available");
    }

    @Test
    @DisplayName("official sources always come before any mirror")
    void officialSourcesComeFirst() {
        DefaultSourceResolver resolver = DefaultSourceResolver.withMirror();
        for (ResourceKind kind : ResourceKind.values()) {
            List<DownloadSource> sources = resolver.sourcesFor(kind);
            boolean seenNonOfficial = false;
            for (DownloadSource source : sources) {
                if (!source.isOfficial()) {
                    seenNonOfficial = true;
                } else {
                    // A mirror ordered before an official host would mean a mirror
                    // outage can block a download that the official host could serve.
                    assertFalse(seenNonOfficial,
                            "official source " + source.id() + " appears after a mirror in "
                                    + kind);
                }
            }
        }
    }

    @Test
    @DisplayName("a plain http source is rejected")
    void httpsOnly() {
        assertThrows(IllegalArgumentException.class, () -> new DownloadSource(
                "insecure", "Insecure", URI.create("http://example.invalid/"),
                java.util.Set.of(ResourceKind.LIBRARY), 0, false));
    }

    @Test
    @DisplayName("retargeting rewrites only verified prefixes")
    void retargetRewritesKnownHosts() {
        DefaultSourceResolver resolver = DefaultSourceResolver.withMirror();
        DownloadSource bmcl = resolver.allSources().stream()
                .filter(source -> source.id().equals("bmclapi"))
                .findFirst()
                .orElseThrow();

        // Assets live under a host whose path layout the mirror mirrors exactly.
        assertEquals(
                "https://bmclapi2.bangbang93.com/assets/ab/abcdef",
                resolver.retarget(URI.create(
                        "https://resources.download.minecraft.net/ab/abcdef"), bmcl)
                        .orElseThrow().toString());

        // A host the mirror does not serve must be left untouched, not guessed.
        assertEquals(Optional.empty(), resolver.retarget(
                URI.create("https://meta.quiltmc.org/v3/versions/loader"), bmcl));
        assertEquals(Optional.empty(), resolver.retarget(
                URI.create("https://piston-meta.mojang.com/v1/packages/x/y.json"), bmcl));
    }

    @Test
    @DisplayName("creeperhost is offered for neoforge paths")
    void creeperhostForNeoForge() {
        DefaultSourceResolver resolver = DefaultSourceResolver.withMirror();
        DownloadSource creeperhost = resolver.allSources().stream()
                .filter(source -> source.id().equals("creeperhost"))
                .findFirst()
                .orElseThrow();
        // neoforged.net is unreachable from this network, so the verified fallback
        // is what makes NeoForge installable at all.
        assertEquals(
                "https://maven.creeperhost.net/net/neoforged/neoforge/21.1.264/"
                        + "neoforge-21.1.264-installer.jar",
                resolver.retarget(URI.create(
                        "https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.264/"
                                + "neoforge-21.1.264-installer.jar"), creeperhost)
                        .orElseThrow().toString());
    }
}
