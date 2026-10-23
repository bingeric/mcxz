package io.github.mcxz.app.loader;

import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import java.util.List;

/**
 * The contract every mod loader implements.
 *
 * <p>A provider answers two questions: <em>which loader versions exist for this
 * Minecraft version</em>, and <em>which files and steps turn a vanilla install
 * into a loader install</em>. It must not perform payload downloads itself and
 * must not know about mirrors — it returns URLs, and the source layer decides how
 * to resolve them.
 *
 * <h2>The one exception: metadata shipped inside an installer jar</h2>
 *
 * <p>Fabric and Quilt publish a profile JSON over plain HTTP. Forge and NeoForge
 * do not: {@code install_profile.json} and {@code version.json} exist only
 * <em>inside</em> the installer jar, and no text endpoint republishes them (the
 * sibling files return 404). For those two loaders the installer is the metadata
 * carrier, so {@link #prepare} reads it — once, into memory, verifying the
 * publisher's {@code .sha1} first — and still lists the jar as a normal
 * downloadable file, because the processors need it on disk afterwards.
 *
 * <p>That permission is narrow on purpose: read metadata out of it, never use it
 * as a substitute for the download layer, never write it to disk from here.
 *
 * <p>Implementations are constructed once and must be safe to call from several
 * threads; in practice they are stateless beyond a shared HTTP client.
 *
 * <p>Adding a loader means adding a package under {@code app.loader} that
 * implements this interface and registering it in {@link LoaderRegistry}. No
 * other layer changes.
 */
public interface LoaderProvider {

    /** Which loader this provider handles. */
    LoaderId loaderId();

    /**
     * Lists selectable loader versions that can be installed on top of
     * {@code minecraftVersion}, most preferred first.
     *
     * @param minecraftVersion the base game version, e.g. {@code "26.3"}
     * @return possibly empty when the loader has no build for that game version;
     *     never {@code null}
     * @throws java.io.IOException on network or parse failure
     */
    List<LoaderVersion> listVersions(String minecraftVersion) throws java.io.IOException;

    /**
     * Produces the extra files and post-download steps needed to install this
     * loader on top of an existing vanilla plan.
     *
     * <p>The returned additions are merged into the vanilla plan by the
     * application layer; the provider must not write anything to disk.
     *
     * @param minecraftVersion the base game version
     * @param loaderVersion the loader version chosen by the user
     * @return files to add and steps to run afterwards, in order
     * @throws java.io.IOException on network or parse failure
     * @throws UnsupportedVersionException if this loader/loader-version does not
     *     support that Minecraft version
     */
    LoaderAddition prepare(String minecraftVersion, String loaderVersion) throws java.io.IOException;

    /**
     * Produces the extra files and post-download steps for an install that carries
     * user choices beyond "which loader version".
     *
     * <p>Defaulted to the plain two-argument form so that a loader without optional
     * extras does not have to acknowledge the concept at all. Loaders that publish a
     * companion API mod override it; for everyone else the options are inert.
     *
     * @param minecraftVersion the base game version
     * @param loaderVersion the loader version chosen by the user
     * @param options the user's optional choices; never {@code null}
     * @return files to add and steps to run afterwards, in order
     * @throws java.io.IOException on network or parse failure
     */
    default LoaderAddition prepare(
            String minecraftVersion, String loaderVersion, LoaderOptions options)
            throws java.io.IOException {
        return prepare(minecraftVersion, loaderVersion);
    }

    /**
     * Whether this loader publishes a companion API mod that can be installed
     * alongside it.
     *
     * <p>Used by the UI to decide whether to offer the checkbox at all: showing a
     * checked box for a loader with no such artifact would promise something the plan
     * cannot deliver.
     */
    default boolean hasCompanionApi() {
        return false;
    }

    /**
     * Whether a companion API mod is published for that particular game version.
     *
     * <p>Companion artifacts are not published for every game version — Quilted
     * Fabric API stops at 1.20.4 — so a loader supporting a version does not imply an
     * API mod exists for it.
     *
     * @param minecraftVersion the base game version
     * @return whether a companion artifact is published for that version
     */
    default boolean hasCompanionApiFor(String minecraftVersion) {
        return false;
    }

    /**
     * The version id that will appear under {@code versions/}.
     *
     * <p>Loaders disagree on this convention, which is why it is part of the
     * contract rather than computed centrally.
     */
    String resultingVersionId(String minecraftVersion, String loaderVersion);

    /**
     * What a provider contributes to an install.
     *
     * @param files files that must exist in the game directory
     * @param steps steps to run after those files are downloaded
     * @param requiredJavaMajor minimum Java feature release needed to run the
     *     loader, or 0 when the vanilla requirement applies
     */
    record LoaderAddition(
            List<ManagedFile> files,
            List<InstallPlan.InstallStep> steps,
            int requiredJavaMajor) {

        public LoaderAddition {
            files = files == null ? List.of() : List.copyOf(files);
            steps = steps == null ? List.of() : List.copyOf(steps);
            if (requiredJavaMajor < 0) {
                throw new IllegalArgumentException("requiredJavaMajor must be >= 0");
            }
        }

        public static LoaderAddition empty() {
            return new LoaderAddition(List.of(), List.of(), 0);
        }
    }
}
