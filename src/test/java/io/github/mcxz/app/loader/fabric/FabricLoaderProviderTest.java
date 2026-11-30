package io.github.mcxz.app.loader.fabric;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderOptions;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Offline tests for Fabric's profile handling and its optional companion API. */
class FabricLoaderProviderTest {

    private static final String META_ROOT = "https://meta.fabricmc.net/";
    private static final String MAVEN_ROOT = "https://maven.fabricmc.net/";
    private static final String MC = "1.20.1";
    private static final String LOADER = "0.16.10";

    private static final String SHA1 =
            "3e9cdd3e2f827ca9a259df9eb8e31949437b6bd4";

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

    private static String profile() {
        return """
                {
                  "id": "fabric-loader-0.16.10-1.20.1",
                  "inheritsFrom": "1.20.1",
                  "type": "release",
                  "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
                  "arguments": {"game": [], "jvm": ["-DFabricMcEmu= net.minecraft.client.main.Main "]},
                  "libraries": [
                    {"name": "org.ow2.asm:asm:9.7.1", "url": "https://maven.fabricmc.net/"},
                    {"name": "net.fabricmc:intermediary:1.20.1", "url": "https://maven.fabricmc.net/"},
                    {"name": "net.fabricmc:fabric-loader:0.16.10", "url": "https://maven.fabricmc.net/"}
                  ]
                }
                """;
    }

    private static String apiIndex() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <metadata>
                  <versioning>
                    <versions>
                      <version>0.92.9+1.20.1</version>
                      <version>0.92.12+1.20.1</version>
                    </versions>
                  </versioning>
                </metadata>
                """;
    }

    private static Stub stub() {
        Stub stub = new Stub();
        stub.responses.put(
                META_ROOT + "v2/versions/loader/1.20.1/0.16.10/profile/json", profile());
        stub.responses.put(
                MAVEN_ROOT + "net/fabricmc/fabric-api/fabric-api/maven-metadata.xml", apiIndex());
        stub.responses.put(
                MAVEN_ROOT + "net/fabricmc/fabric-api/fabric-api/0.92.12+1.20.1/"
                        + "fabric-api-0.92.12+1.20.1.jar.sha1",
                SHA1);
        return stub;
    }

    private static FabricLoaderProvider provider(Stub stub) {
        return new FabricLoaderProvider(
                stub,
                LoaderMetaSource.single(URI.create(META_ROOT)),
                LoaderMetaSource.single(URI.create(MAVEN_ROOT)));
    }

    private static FabricLoaderProvider providerWithoutApi(Stub stub) {
        return new FabricLoaderProvider(stub, LoaderMetaSource.single(URI.create(META_ROOT)));
    }

    @Test
    @DisplayName("the plain two-argument prepare installs the profile and no mods")
    void plainPrepareInstallsNoCompanionApi() throws IOException {
        Stub stub = stub();

        LoaderProvider.LoaderAddition addition = provider(stub).prepare(MC, LOADER);

        assertEquals(3, addition.files().size());
        assertTrue(addition.files().stream()
                .noneMatch(file -> file.relativePath().startsWith("mods/")));
        assertEquals(1, addition.steps().size());
    }

    @Test
    @DisplayName("LoaderOptions.none() behaves exactly like the two-argument form")
    void noneOptionsInstallNoCompanionApi() throws IOException {
        Stub stub = stub();

        LoaderProvider.LoaderAddition addition =
                provider(stub).prepare(MC, LOADER, LoaderOptions.none());

        assertTrue(addition.files().stream()
                .noneMatch(file -> file.relativePath().startsWith("mods/")));
    }

    @Test
    @DisplayName("asking for the companion API adds the newest matching Fabric API jar")
    void companionApiIsAddedWhenRequested() throws IOException {
        Stub stub = stub();

        LoaderProvider.LoaderAddition addition =
                provider(stub).prepare(MC, LOADER, LoaderOptions.defaults());

        List<ManagedFile> mods = addition.files().stream()
                .filter(file -> file.relativePath().startsWith("mods/"))
                .toList();
        assertEquals(1, mods.size());
        assertEquals("mods/fabric-api-0.92.12+1.20.1.jar", mods.get(0).relativePath());
        assertEquals(SHA1, mods.get(0).integrity().sha1());
        // The profile libraries are still there: the mod is an addition, not a
        // replacement.
        assertEquals(4, addition.files().size());
    }

    @Test
    @DisplayName("isolated companion API lands under versions/<id>/mods/")
    void isolatedCompanionApiUsesVersionModsDirectory() throws IOException {
        Stub stub = stub();

        LoaderProvider.LoaderAddition addition =
                provider(stub).prepare(MC, LOADER, LoaderOptions.isolated(true));

        List<ManagedFile> mods = addition.files().stream()
                .filter(file -> file.relativePath().contains("/mods/"))
                .toList();
        assertEquals(1, mods.size());
        assertEquals("versions/fabric-loader-0.16.10-1.20.1/mods/fabric-api-0.92.12+1.20.1.jar",
                mods.get(0).relativePath());
    }

    @Test
    @DisplayName("a provider built without an API source never offers the checkbox")
    void noApiSourceMeansNoCompanionApi() throws IOException {
        Stub stub = stub();
        FabricLoaderProvider withoutApi = providerWithoutApi(stub);

        assertFalse(withoutApi.hasCompanionApi());
        assertTrue(withoutApi.prepare(MC, LOADER, LoaderOptions.defaults())
                .files().stream()
                .noneMatch(file -> file.relativePath().startsWith("mods/")));
    }

    @Test
    @DisplayName("hasCompanionApiFor answers from the published index, not from an assumption")
    void hasCompanionApiForReadsTheIndex() {
        Stub stub = stub();
        FabricLoaderProvider provider = provider(stub);

        assertTrue(provider.hasCompanionApi());
        assertTrue(provider.hasCompanionApiFor(MC));
        assertFalse(provider.hasCompanionApiFor("1.7.10"));
    }

    @Test
    @DisplayName("a repository outage hides the checkbox instead of breaking the loader list")
    void repositoryFailureHidesTheCheckbox() {
        Stub stub = new Stub();
        FabricLoaderProvider provider = provider(stub);

        assertFalse(provider.hasCompanionApiFor(MC));
    }

    @Test
    @DisplayName("a profile whose inheritsFrom is another version is refused")
    void profileForAnotherVersionIsRefused() {
        Stub stub = new Stub();
        stub.responses.put(
                META_ROOT + "v2/versions/loader/1.20.1/0.16.10/profile/json",
                profile().replace("\"inheritsFrom\": \"1.20.1\"", "\"inheritsFrom\": \"1.20.4\""));

        IOException failure = assertThrows(IOException.class,
                () -> provider(stub).prepare(MC, LOADER));

        assertTrue(failure.getMessage().contains("1.20.4"), failure.getMessage());
    }

    @Test
    @DisplayName("the profile is written under the version id Fabric itself uses")
    void profileIsWrittenUnderFabricsOwnVersionId() throws IOException {
        Stub stub = stub();

        LoaderProvider.LoaderAddition addition = provider(stub).prepare(MC, LOADER);

        assertEquals("fabric-loader-0.16.10-1.20.1",
                provider(stub).resultingVersionId(MC, LOADER));
        assertEquals(1, addition.steps().size());
    }

    @Test
    @DisplayName("the loader version list is read from the metadata service")
    void listVersionsReadsTheMetadataService() throws IOException {
        Stub stub = new Stub();
        stub.responses.put(
                META_ROOT + "v2/versions/loader/1.20.1",
                """
                [
                  {"loader": {"version": "0.16.10", "stable": true}},
                  {"loader": {"version": "0.17.0-beta.1", "stable": false}}
                ]
                """);

        List<LoaderVersion> versions = provider(stub).listVersions(MC);

        assertEquals(2, versions.size());
        assertEquals("0.16.10", versions.get(0).version());
        assertTrue(versions.get(0).stable());
        assertEquals(LoaderId.FABRIC, versions.get(0).loader());
        assertFalse(versions.get(1).stable());
    }
}
