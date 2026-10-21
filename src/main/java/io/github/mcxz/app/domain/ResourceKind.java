package io.github.mcxz.app.domain;

/**
 * The kinds of remote resource this installer fetches.
 *
 * <p>Sources do not all serve the same things. Knowing the kind lets the source
 * resolver reject a mirror that cannot possibly answer a request, instead of
 * sending it a request that will 404.
 */
public enum ResourceKind {
    /** The Mojang version manifest. */
    VERSION_MANIFEST,
    /** A per-version JSON document. */
    VERSION_JSON,
    /** A game asset (sound, language file, texture). */
    ASSET,
    /** A library JAR. */
    LIBRARY,
    /** A game client or log config entry produced by Mojang. */
    CLIENT_JAR,
    /** Loader metadata: version lists, loader profiles. */
    LOADER_METADATA,
    /** A loader's own installer JAR. */
    LOADER_INSTALLER;

    public boolean isMetadata() {
        return this == VERSION_MANIFEST || this == VERSION_JSON || this == LOADER_METADATA;
    }

    public boolean isBulkPayload() {
        return this == ASSET || this == LIBRARY || this == CLIENT_JAR || this == LOADER_INSTALLER;
    }
}
