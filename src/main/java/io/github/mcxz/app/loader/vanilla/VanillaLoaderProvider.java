package io.github.mcxz.app.loader.vanilla;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderVersion;
import java.util.List;

/**
 * "Installs" vanilla Minecraft.
 *
 * <p>Vanilla is the base case every other loader is layered on, so this provider
 * adds nothing: no extra files, no steps, no Java requirement of its own. It
 * exists as a provider rather than as a special case in the application layer
 * because otherwise every caller has to branch on "is this vanilla" before it can
 * ask for a plan.
 *
 * <p>It also documents the one thing vanilla does that loaders do not: write the
 * version JSON that came from Mojang verbatim, because that JSON is the contract
 * between the game and every launcher.
 */
public final class VanillaLoaderProvider implements LoaderProvider {

    @Override
    public LoaderId loaderId() {
        return LoaderId.VANILLA;
    }

    /**
     * Vanilla has no loader versions of its own.
     *
     * <p>The Minecraft version chosen by the user <em>is</em> the version, so an
     * empty list is the correct answer, not an error.
     */
    @Override
    public List<LoaderVersion> listVersions(String minecraftVersion) {
        return List.of();
    }

    @Override
    public LoaderAddition prepare(String minecraftVersion, String loaderVersion) {
        return LoaderAddition.empty();
    }

    /** Vanilla installs under the plain Minecraft version id. */
    @Override
    public String resultingVersionId(String minecraftVersion, String loaderVersion) {
        return minecraftVersion;
    }
}
