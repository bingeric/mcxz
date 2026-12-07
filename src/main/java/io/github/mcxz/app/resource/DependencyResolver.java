package io.github.mcxz.app.resource;

import io.github.mcxz.app.domain.LoaderId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Recursively resolves required dependencies for a chosen {@link ResourceVersion}.
 *
 * <p>Guards against cyclic dependency graphs and excessive depth, deduplicates
 * projects, and resolves human-readable project titles in one batch call so the
 * confirmation dialog can display clear checkboxes to the user.
 */
public final class DependencyResolver {

    private static final int MAX_DEPTH = 4;

    public record ResolvedDependency(
            String projectId,
            String projectTitle,
            ResourceVersion version) {
    }

    public record ResolutionResult(
            ResourceVersion primary,
            List<ResolvedDependency> requiredDependencies,
            List<String> warnings) {

        public ResolutionResult {
            Objects.requireNonNull(primary, "primary");
            requiredDependencies = requiredDependencies == null ? List.of() : List.copyOf(requiredDependencies);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    public ResolutionResult resolve(
            ResourcePlatform platform,
            ResourceVersion primary,
            String minecraftVersion,
            LoaderId loader) {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(primary, "primary");

        Set<String> visitedProjects = new HashSet<>();
        visitedProjects.add(primary.projectId());
        Map<String, ResourceVersion> resolvedByProject = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();

        collect(platform, primary, minecraftVersion, loader, 0, visitedProjects, resolvedByProject, warnings);

        Map<String, ResourceProject> projects = Map.of();
        if (!resolvedByProject.isEmpty()) {
            try {
                projects = platform.getProjects(new ArrayList<>(resolvedByProject.keySet()));
            } catch (ResourcePlatform.PlatformException ignored) {
                // Falling back to version names is harmless if the batch title lookup fails.
            }
        }

        List<ResolvedDependency> dependencies = new ArrayList<>();
        for (Map.Entry<String, ResourceVersion> entry : resolvedByProject.entrySet()) {
            String pid = entry.getKey();
            ResourceVersion ver = entry.getValue();
            ResourceProject meta = projects.get(pid);
            String title = meta != null && !meta.title().isBlank() ? meta.title() : ver.name();
            dependencies.add(new ResolvedDependency(pid, title, ver));
        }
        return new ResolutionResult(primary, dependencies, warnings);
    }

    private void collect(
            ResourcePlatform platform,
            ResourceVersion current,
            String minecraftVersion,
            LoaderId loader,
            int depth,
            Set<String> visitedProjects,
            Map<String, ResourceVersion> resolvedByProject,
            List<String> warnings) {
        if (depth >= MAX_DEPTH) {
            return;
        }
        for (ResourceVersion.Dependency dep : current.dependencies()) {
            if (dep.kind() != ResourceVersion.DependencyKind.REQUIRED) {
                continue;
            }
            if (!dep.projectId().isEmpty() && visitedProjects.contains(dep.projectId())) {
                continue;
            }
            ResourceVersion depVersion = resolveOne(platform, dep, minecraftVersion, loader, warnings);
            if (depVersion == null) {
                continue;
            }
            if (!visitedProjects.add(depVersion.projectId())) {
                continue;
            }
            resolvedByProject.put(depVersion.projectId(), depVersion);
            collect(platform, depVersion, minecraftVersion, loader, depth + 1,
                    visitedProjects, resolvedByProject, warnings);
        }
    }

    private ResourceVersion resolveOne(
            ResourcePlatform platform,
            ResourceVersion.Dependency dep,
            String minecraftVersion,
            LoaderId loader,
            List<String> warnings) {
        try {
            if (!dep.versionId().isEmpty()) {
                return platform.getVersion(dep.versionId());
            }
            if (!dep.projectId().isEmpty()) {
                List<ResourceVersion> candidates =
                        platform.listVersions(dep.projectId(), minecraftVersion, loader);
                if (!candidates.isEmpty()) {
                    return candidates.get(0);
                }
                // Fallback without strict loader filter (e.g. library mods supporting multiple loaders)
                if (loader != null && loader.isModLoader()) {
                    candidates = platform.listVersions(dep.projectId(), minecraftVersion, null);
                    if (!candidates.isEmpty()) {
                        return candidates.get(0);
                    }
                }
                warnings.add(dep.projectId());
            }
        } catch (ResourcePlatform.PlatformException e) {
            warnings.add(dep.projectId().isEmpty() ? dep.versionId() : dep.projectId());
        }
        return null;
    }
}
