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
    VANILLA("vanilla", "loader.vanilla"),
    FABRIC("fabric", "loader.fabric"),
    QUILT("quilt", "loader.quilt"),
    FORGE("forge", "loader.forge"),
    NEOFORGE("neoforge", "loader.neoforge");

    private final String id;
    private final String nameKey;

    LoaderId(String id, String nameKey) {
        this.id = id;
        this.nameKey = nameKey;
    }

    /** Stable machine-readable identifier, used in logs and settings files. */
    public String id() {
        return id;
    }

    /** Resource key of the human-readable name, resolved at display time. */
    public String nameKey() {
        return nameKey;
    }

    /** Human-readable name in the UI's current language. */
    public String displayName() {
        return io.github.mcxz.app.i18n.Messages.get(nameKey);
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
