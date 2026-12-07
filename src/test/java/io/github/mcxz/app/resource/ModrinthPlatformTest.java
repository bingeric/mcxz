package io.github.mcxz.app.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.download.HttpFetcher;
import io.github.mcxz.app.logging.AppLogger;
import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ModrinthPlatformTest {

    @Test
    @DisplayName("builds correct Modrinth facets for mods vs shaders and caches search results")
    void searchFacetsAndSessionCache() throws Exception {
        String searchJson = """
                {
                  "offset": 0,
                  "limit": 20,
                  "total_hits": 42,
                  "hits": [
                    {
                      "project_id": "AANobbMI",
                      "slug": "sodium",
                      "project_type": "mod",
                      "title": "Sodium",
                      "description": "Fast renderer",
                      "author": "jellysquid3",
                      "icon_url": "https://cdn.modrinth.com/icon.png",
                      "downloads": 12345678,
                      "categories": ["fabric", "optimization"],
                      "versions": ["1.21.4"]
                    }
                  ]
                }
                """;
        AtomicInteger calls = new AtomicInteger();
        ModrinthPlatform platform = new ModrinthPlatform(uri -> {
            calls.incrementAndGet();
            return HttpFetcher.FetchResult.of(searchJson, 200, uri);
        }, ModrinthPlatform.DEFAULT_API_BASE, AppLogger.noop());

        ResourcePlatform.SearchQuery modQuery = new ResourcePlatform.SearchQuery(
                "sodium", ResourceType.MOD, "1.21.4", LoaderId.FABRIC, SortOrder.DOWNLOADS, 0, 20);
        URI modUri = platform.buildSearchUri(modQuery);
        assertTrue(modUri.toString().contains("project_type%3Amod"), modUri.toString());
        assertTrue(modUri.toString().contains("versions%3A1.21.4"), modUri.toString());
        assertTrue(modUri.toString().contains("categories%3Afabric"), modUri.toString());

        // Shader search must NOT inject a mod-loader category facet.
        ResourcePlatform.SearchQuery shaderQuery = new ResourcePlatform.SearchQuery(
                "bsl", ResourceType.SHADER, "1.21.4", LoaderId.FABRIC, SortOrder.DOWNLOADS, 0, 20);
        URI shaderUri = platform.buildSearchUri(shaderQuery);
        assertTrue(shaderUri.toString().contains("project_type%3Ashader"), shaderUri.toString());
        assertFalse(shaderUri.toString().contains("categories%3Afabric"), shaderUri.toString());

        ResourcePlatform.SearchResult first = platform.search(modQuery);
        ResourcePlatform.SearchResult second = platform.search(modQuery);
        assertEquals(1, calls.get(), "identical search within TTL must hit cache");
        assertEquals(42, first.totalHits());
        assertEquals("Sodium", second.hits().get(0).title());
        assertEquals("https://modrinth.com/mod/sodium", second.hits().get(0).webUrl());

        platform.invalidateCache();
        platform.search(modQuery);
        assertEquals(2, calls.get(), "invalidateCache must force a fresh fetch");
    }

    @Test
    @DisplayName("parses Modrinth version files with SHA-1 and SHA-512 integrity and dependencies")
    void parsesVersionsAndHashes() throws Exception {
        String sha1 = "1".repeat(40);
        String sha512 = "2".repeat(128);
        String versionsJson = """
                [
                  {
                    "id": "ver-1",
                    "project_id": "proj-1",
                    "name": "Sodium 0.6.5",
                    "version_number": "mc1.21.4-0.6.5",
                    "version_type": "release",
                    "game_versions": ["1.21.4"],
                    "loaders": ["fabric"],
                    "date_published": "2025-01-10T12:00:00Z",
                    "files": [
                      {
                        "filename": "sodium-0.6.5.jar",
                        "url": "https://cdn.modrinth.com/data/proj-1/sodium-0.6.5.jar",
                        "size": 8888,
                        "primary": true,
                        "hashes": {"sha1": "%s", "sha512": "%s"}
                      }
                    ],
                    "dependencies": [
                      {"project_id": "P7dR8mSH", "version_id": null, "dependency_type": "required"},
                      {"project_id": "opt-1", "version_id": null, "dependency_type": "optional"}
                    ]
                  }
                ]
                """.formatted(sha1, sha512);

        ModrinthPlatform platform = new ModrinthPlatform(
                uri -> HttpFetcher.FetchResult.of(versionsJson, 200, uri),
                ModrinthPlatform.DEFAULT_API_BASE,
                AppLogger.noop());

        List<ResourceVersion> versions = platform.listVersions("proj-1", "1.21.4", LoaderId.FABRIC);
        assertEquals(1, versions.size());
        ResourceVersion v = versions.get(0);
        assertEquals("sodium-0.6.5.jar", v.primaryFile().orElseThrow().fileName());
        assertEquals(sha1, v.primaryFile().orElseThrow().integrity().sha1());
        assertEquals(sha512, v.primaryFile().orElseThrow().integrity().sha512());
        assertEquals(2, v.dependencies().size());
        assertEquals(ResourceVersion.DependencyKind.REQUIRED, v.dependencies().get(0).kind());
    }

    @Test
    @DisplayName("CurseForgePlatform reports unavailable cleanly without faking results")
    void curseForgePlaceholderIsUnavailable() {
        CurseForgePlatform cf = new CurseForgePlatform();
        assertFalse(cf.isAvailable());
        assertEquals("resource.curseforge.unavailable", cf.unavailableReasonKey());
        assertThrows(ResourcePlatform.PlatformException.class, () -> cf.search(
                new ResourcePlatform.SearchQuery("", ResourceType.MOD, "", null, SortOrder.DOWNLOADS, 0, 10)));
    }
}
