package io.github.mcxz.app.resource;

import java.util.List;
import java.util.Objects;

/** Summary of a community project returned by search or project lookup. */
public record ResourceProject(
        PlatformId platform,
        String id,
        String slug,
        String title,
        String description,
        String author,
        String iconUrl,
        long downloads,
        ResourceType type,
        List<String> categories,
        List<String> gameVersions,
        String webUrl) {

    public ResourceProject {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(id, "id");
        slug = slug == null ? id : slug;
        title = title == null || title.isBlank() ? id : title;
        description = description == null ? "" : description;
        author = author == null ? "" : author;
        iconUrl = iconUrl == null ? "" : iconUrl;
        downloads = Math.max(0L, downloads);
        type = type == null ? ResourceType.MOD : type;
        categories = categories == null ? List.of() : List.copyOf(categories);
        gameVersions = gameVersions == null ? List.of() : List.copyOf(gameVersions);
        webUrl = webUrl == null ? "" : webUrl;
    }
}
