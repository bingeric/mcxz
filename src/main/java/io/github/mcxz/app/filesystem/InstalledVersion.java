package io.github.mcxz.app.filesystem;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Summary of one installed Minecraft version found under {@code .minecraft/versions/<id>/}.
 *
 * @param id the directory name under {@code versions/}
 * @param minecraftVersion the underlying Minecraft version (from {@code clientVersion},
 *     {@code inheritsFrom}, or {@code id})
 * @param loaderSummary short display label such as {@code "Fabric"}, {@code "NeoForge"},
 *     {@code "Forge"}, {@code "Quilt"}, or {@code ""} for plain vanilla
 * @param versionDirectory absolute path to {@code versions/<id>}
 * @param modsDirectory absolute path to the mods folder for this version
 * @param isolated whether this version uses an isolated directory layout
 * @param hasSaves whether the version directory contains non-empty world saves
 * @param modCount number of {@code .jar} mods currently in {@code modsDirectory}
 */
public record InstalledVersion(
        String id,
        String minecraftVersion,
        String loaderSummary,
        Path versionDirectory,
        Path modsDirectory,
        boolean isolated,
        boolean hasSaves,
        int modCount) {

    public InstalledVersion {
        Objects.requireNonNull(id, "id");
        minecraftVersion = minecraftVersion == null || minecraftVersion.isBlank() ? id : minecraftVersion;
        loaderSummary = loaderSummary == null ? "" : loaderSummary;
        Objects.requireNonNull(versionDirectory, "versionDirectory");
        Objects.requireNonNull(modsDirectory, "modsDirectory");
        if (modCount < 0) {
            modCount = 0;
        }
    }
}
