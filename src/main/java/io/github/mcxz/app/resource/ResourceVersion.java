package io.github.mcxz.app.resource;

import io.github.mcxz.app.domain.FileIntegrity;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** One publishable release of a {@link ResourceProject}. */
public record ResourceVersion(
        PlatformId platform,
        String projectId,
        String versionId,
        String name,
        String versionNumber,
        String versionType,
        List<String> gameVersions,
        List<String> loaders,
        List<FileEntry> files,
        List<Dependency> dependencies,
        Instant datePublished) {

    public ResourceVersion {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(versionId, "versionId");
        name = name == null || name.isBlank() ? versionId : name;
        versionNumber = versionNumber == null ? "" : versionNumber;
        versionType = versionType == null || versionType.isBlank() ? "release" : versionType;
        gameVersions = gameVersions == null ? List.of() : List.copyOf(gameVersions);
        loaders = loaders == null ? List.of() : List.copyOf(loaders);
        files = files == null ? List.of() : List.copyOf(files);
        dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
    }

    /** Returns the primary downloadable file, falling back to the first file if none is marked primary. */
    public Optional<FileEntry> primaryFile() {
        for (FileEntry file : files) {
            if (file.primary()) {
                return Optional.of(file);
            }
        }
        return files.isEmpty() ? Optional.empty() : Optional.of(files.get(0));
    }

    /** A downloadable artifact belonging to a {@link ResourceVersion}. */
    public record FileEntry(
            String fileName,
            URI downloadUrl,
            FileIntegrity integrity,
            boolean primary,
            String fallbackWebUrl) {

        public FileEntry {
            Objects.requireNonNull(fileName, "fileName");
            integrity = integrity == null ? FileIntegrity.UNKNOWN : integrity;
            fallbackWebUrl = fallbackWebUrl == null ? "" : fallbackWebUrl;
        }

        public boolean hasDirectDownload() {
            return downloadUrl != null;
        }
    }

    public enum DependencyKind {
        REQUIRED,
        OPTIONAL,
        INCOMPATIBLE,
        EMBEDDED
    }

    /** A declared dependency on another project or exact version. */
    public record Dependency(String projectId, String versionId, DependencyKind kind) {
        public Dependency {
            projectId = projectId == null ? "" : projectId;
            versionId = versionId == null ? "" : versionId;
            kind = kind == null ? DependencyKind.OPTIONAL : kind;
        }
    }
}
