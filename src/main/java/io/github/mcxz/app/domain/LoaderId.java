package io.github.mcxz.app.domain;

/**
 * The set of mod loaders this installer knows how to handle.
 *
 * <p>{@link #VANILLA} is not a mod loader; it is modelled here so that a single
 * loader-choice code path covers "install the base game only". Anything that
 * needs to branch on "is this a modded install" should compare against
 * {@link #VANILLA} rather than testing {@code == null}.
 */
public enum LoaderId {
    VANILLA("vanilla", "原版"),
    FABRIC("fabric", "Fabric"),
    QUILT("quilt", "Quilt"),
    FORGE("forge", "Forge"),
    NEOFORGE("neoforge", "NeoForge");

    private final String id;
    private final String displayName;

    LoaderId(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    /** Stable machine-readable identifier, used in logs and settings files. */
    public String id() {
        return id;
    }

    /** Human-readable name for the UI. */
    public String displayName() {
        return displayName;
    }

    /** True when installing this id actually installs a mod loader. */
    public boolean isModLoader() {
        return this != VANILLA;
    }

    /**
     * Parses a loader id.
     *
     * @throws IllegalArgumentException if the id is unknown; callers that read
     *     untrusted input must catch this rather than silently falling back to
     *     {@link #VANILLA}, because a silent fallback would install the wrong
     *     thing.
     */
    public static LoaderId fromId(String id) {
        for (LoaderId candidate : values()) {
            if (candidate.id.equalsIgnoreCase(id)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Unknown loader id: " + id);
    }
}
