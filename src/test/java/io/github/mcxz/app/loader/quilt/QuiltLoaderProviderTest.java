package io.github.mcxz.app.loader.quilt;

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

/** Offline tests for Quilt's profile handling and its optional companion API. */
class QuiltLoaderProviderTest {

    private static final String META_ROOT = "https://meta.quiltmc.org/";
    private static final String MAVEN_ROOT = "https://maven.quiltmc.org/repository/release/";
    private static final String MC = "1.20.1";
    private static final String LOADER = "0.20.0-beta.9";

    private static final String SHA1 =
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

    private static String profile() {
        return """
                {
                  "id": "quilt-loader-0.20.0-beta.9-1.20.1",
                  "inheritsFrom": "1.20.1",
                  "type": "release",
                  "mainClass": "org.quiltmc.loader.impl.launch.knot.KnotClient",
                  "arguments": {"game": []},
                  "libraries": [
                    {"name": "net.fabricmc:sponge-mixin:0.15.3+mixin.0.8.7", "url": "https://maven.fabricmc.net/"},
                    {"name": "org.quiltmc:quilt-json5:1.0.4+final", "url": "https://maven.quiltmc.org/repository/release/"},
                    {"name": "org.quiltmc:quilt-loader:0.20.0-beta.9", "url": "https://maven.quiltmc.org/repository/release/"}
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
                      <version>7.3.1+0.89.3-1.20.1</version>
                      <version>7.7.0+0.92.2-1.20.1</version>
                    </versions>
                  </versioning>
                </metadata>
                """;
    }

    private static Stub stub() {
        Stub stub = new Stub();
        stub.responses.put(
                META_ROOT + "v3/versions/loader/1.20.1/0.20.0-beta.9/profile/json", profile());
        stub.responses.put(
                MAVEN_ROOT + "org/quiltmc/quilted-fabric-api/quilted-fabric-api/maven-metadata.xml",
                apiIndex());
        stub.responses.put(
                MAVEN_ROOT + "org/quiltmc/quilted-fabric-api/quilted-fabric-api/"
                        + "7.7.0+0.92.2-1.20.1/"
                        + "quilted-fabric-api-7.7.0+0.92.2-1.20.1.jar.sha1",
                SHA1);
        return stub;
    }

    private static QuiltLoaderProvider provider(Stub stub) {
        return new QuiltLoaderProvider(
                stub,
                LoaderMetaSource.single(URI.create(META_ROOT)),
                LoaderMetaSource.single(URI.create(MAVEN_ROOT)));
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
    @DisplayName("asking for the companion API adds the newest matching Quilted Fabric API")
    void companionApiIsAddedWhenRequested() throws IOException {
        Stub stub = stub();

        LoaderProvider.LoaderAddition addition =
                provider(stub).prepare(MC, LOADER, LoaderOptions.defaults());

        List<ManagedFile> mods = addition.files().stream()
                .filter(file -> file.relativePath().startsWith("mods/"))
                .toList();
        assertEquals(1, mods.size());
        assertEquals("mods/quilted-fabric-api-7.7.0+0.92.2-1.20.1.jar",
                mods.get(0).relativePath());
        assertEquals(SHA1, mods.get(0).integrity().sha1());
        assertEquals(4, addition.files().size());
    }

    @Test
    @DisplayName("Quilted Fabric API has no build past 1.20.4, so later versions add nothing")
    void companionApiIsAbsentForNewerVersions() {
        Stub stub = stub();
        QuiltLoaderProvider provider = provider(stub);

        assertFalse(provider.hasCompanionApiFor("1.21.1"));
        assertTrue(provider.hasCompanionApiFor(MC));
    }

    @Test
    @DisplayName("a provider without an API source hides the checkbox entirely")
    void noApiSourceMeansNoCompanionApi() {
        Stub stub = new Stub();
        QuiltLoaderProvider withoutApi =
                new QuiltLoaderProvider(stub, LoaderMetaSource.single(URI.create(META_ROOT)));

        assertFalse(withoutApi.hasCompanionApi());
        assertFalse(withoutApi.hasCompanionApiFor(MC));
    }

    @Test
    @DisplayName("a repository outage hides the checkbox instead of breaking the loader list")
    void repositoryFailureHidesTheCheckbox() {
        assertFalse(provider(new Stub()).hasCompanionApiFor(MC));
    }

    @Test
    @DisplayName("a profile whose inheritsFrom is another version is refused")
    void profileForAnotherVersionIsRefused() {
        Stub stub = new Stub();
        stub.responses.put(
                META_ROOT + "v3/versions/loader/1.20.1/0.20.0-beta.9/profile/json",
                profile().replace("\"inheritsFrom\": \"1.20.1\"", "\"inheritsFrom\": \"1.19.4\""));

        assertThrows(IOException.class, () -> provider(stub).prepare(MC, LOADER));
    }

    @Test
    @DisplayName("the version id follows Quilt's own loader-minecraft order")
    void versionIdFollowsQuiltsConvention() {
        Stub stub = new Stub();

        assertEquals("quilt-loader-0.20.0-beta.9-1.20.1",
                provider(stub).resultingVersionId(MC, LOADER));
    }

    @Test
    @DisplayName("a prerelease is reported as unstable and a plain version as stable")
    void stabilityIsDerivedFromTheVersionString() throws IOException {
        Stub stub = new Stub();
        stub.responses.put(
                META_ROOT + "v3/versions/loader/1.20.1",
                """
                [
                  {"loader": {"version": "0.20.0-beta.9"}},
                  {"loader": {"version": "0.20.0"}}
                ]
                """);

        List<LoaderVersion> versions = provider(stub).listVersions(MC);

        assertEquals(2, versions.size());
        assertFalse(versions.get(0).stable());
        assertTrue(versions.get(1).stable());
        assertEquals(LoaderId.QUILT, versions.get(0).loader());
    }
}
