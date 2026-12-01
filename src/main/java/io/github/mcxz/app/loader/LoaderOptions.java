package io.github.mcxz.app.loader;

/**
 * What the user asked for on top of a plain loader install.
 *
 * <p>Two of the five loaders ship a companion API mod that nearly every modded
 * setup needs: {@code fabric-api} for Fabric and {@code quilted-fabric-api} for
 * Quilt. It is not part of the loader itself, so it cannot be implied by the
 * loader version; the user decides.
 *
 * <p>This type exists so that decision does not have to be threaded through
 * {@link LoaderProvider#prepare} as a bare {@code boolean}, which reads terribly
 * at every call site and cannot grow: a second option later would otherwise
 * change the signature again.
 *
 * @param includeApi whether the loader's companion API mod should be installed
 *     alongside the loader
 */
public record LoaderOptions(boolean includeApi, boolean versionIsolation, String customVersionId) {

    public LoaderOptions {
        customVersionId = customVersionId == null ? "" : customVersionId.trim();
    }

    /** Backward-compatible constructor keeping non-isolated path placement. */
    public LoaderOptions(boolean includeApi) {
        this(includeApi, false, "");
    }

    /** Backward-compatible constructor using the default generated version ID. */
    public LoaderOptions(boolean includeApi, boolean versionIsolation) {
        this(includeApi, versionIsolation, "");
    }

    /**
     * The default used when nobody passes options.
     *
     * <p>The API mod is on by default because the overwhelming majority of Fabric
     * mods refuse to load without it, and a user who does not know what it is gets
     * a broken modded game either way. Only loaders that actually publish such an
     * artifact act on this flag; for the others it is inert.
     */
    public static LoaderOptions defaults() {
        return new LoaderOptions(true, false, "");
    }

    /** Options for a version-isolated install where companion mods land under {@code versions/<id>/mods/}. */
    public static LoaderOptions isolated(boolean includeApi) {
        return new LoaderOptions(includeApi, true, "");
    }

    /** Options for a plain loader install with no companion artifact. */
    public static LoaderOptions none() {
        return new LoaderOptions(false, false, "");
    }
}
