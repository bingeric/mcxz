package io.github.mcxz.app.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.LoaderId;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DependencyResolverTest {

    @Test
    @DisplayName("resolves nested required dependencies, skips optional ones, and breaks cycles safely")
    void resolvesTransitiveRequiredDependenciesWithoutInfiniteLoop() {
        ResourceVersion depB = version("projB", "verB", List.of(
                new ResourceVersion.Dependency("projA", "", ResourceVersion.DependencyKind.REQUIRED),
                new ResourceVersion.Dependency("projC", "", ResourceVersion.DependencyKind.OPTIONAL)));
        ResourceVersion depA = version("projA", "verA", List.of(
                new ResourceVersion.Dependency("projB", "", ResourceVersion.DependencyKind.REQUIRED)));
        ResourceVersion root = version("rootProj", "rootVer", List.of(
                new ResourceVersion.Dependency("projA", "", ResourceVersion.DependencyKind.REQUIRED),
                new ResourceVersion.Dependency("optProj", "", ResourceVersion.DependencyKind.OPTIONAL)));

        ResourcePlatform stub = new ResourcePlatform() {
            @Override
            public PlatformId id() {
                return PlatformId.MODRINTH;
            }

            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public String unavailableReasonKey() {
                return "";
            }

            @Override
            public SearchResult search(SearchQuery query) {
                return new SearchResult(List.of(), 0, 10, 0);
            }

            @Override
            public ResourceProject getProject(String projectId) {
                return project(projectId, "Title-" + projectId);
            }

            @Override
            public Map<String, ResourceProject> getProjects(List<String> projectIds) {
                Map<String, ResourceProject> out = new java.util.LinkedHashMap<>();
                for (String id : projectIds) {
                    out.put(id, project(id, "Title-" + id));
                }
                return out;
            }

            @Override
            public List<ResourceVersion> listVersions(String projectId, String mc, LoaderId loader) {
                return switch (projectId) {
                    case "projA" -> List.of(depA);
                    case "projB" -> List.of(depB);
                    default -> List.of();
                };
            }

            @Override
            public ResourceVersion getVersion(String versionId) {
                return "verA".equals(versionId) ? depA : depB;
            }
        };

        DependencyResolver.ResolutionResult res =
                new DependencyResolver().resolve(stub, root, "1.21.4", LoaderId.FABRIC);

        assertEquals(2, res.requiredDependencies().size());
        assertEquals("Title-projA", res.requiredDependencies().get(0).projectTitle());
        assertEquals("Title-projB", res.requiredDependencies().get(1).projectTitle());
        assertTrue(res.warnings().isEmpty());
    }

    private static ResourceVersion version(
            String projectId, String versionId, List<ResourceVersion.Dependency> deps) {
        return new ResourceVersion(
                PlatformId.MODRINTH, projectId, versionId, versionId, "1.0.0", "release",
                List.of("1.21.4"), List.of("fabric"),
                List.of(new ResourceVersion.FileEntry(
                        projectId + ".jar",
                        URI.create("https://cdn.modrinth.com/" + projectId + ".jar"),
                        FileIntegrity.UNKNOWN, true, "")),
                deps, null);
    }

    private static ResourceProject project(String id, String title) {
        return new ResourceProject(
                PlatformId.MODRINTH, id, id, title, "", "dev", "", 100,
                ResourceType.MOD, List.of(), List.of("1.21.4"), "");
    }
}
