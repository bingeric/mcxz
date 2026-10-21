package io.github.mcxz.app.loader;

import java.util.List;

/**
 * One selectable version of a mod loader.
 *
 * @param loader the loader this version belongs to
 * @param version the loader's own version string, e.g. {@code "0.20.1"}
 * @param displayName label for the UI; falls back to {@link #version} when empty
 * @param stable whether the loader project marks this build as stable
 * @param gameVersions the Minecraft versions this loader build supports, or an
 *     empty list when the loader does not publish that mapping
 */
public record LoaderVersion(
        io.github.mcxz.app.domain.LoaderId loader,
        String version,
        String displayName,
        boolean stable,
        List<String> gameVersions) {

    public LoaderVersion {
        java.util.Objects.requireNonNull(loader, "loader");
        java.util.Objects.requireNonNull(version, "version");
        if (version.isBlank()) {
            throw new IllegalArgumentException("version must not be blank");
        }
        displayName = (displayName == null || displayName.isBlank()) ? version : displayName;
        gameVersions = gameVersions == null ? List.of() : List.copyOf(gameVersions);
    }

    public static LoaderVersion of(io.github.mcxz.app.domain.LoaderId loader, String version) {
        return new LoaderVersion(loader, version, version, true, List.of());
    }

    /** Whether this loader build advertises support for {@code mcVersion}. */
    public boolean supports(String mcVersion) {
        return gameVersions.isEmpty() || gameVersions.contains(mcVersion);
    }
}
