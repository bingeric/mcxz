package io.github.mcxz.app.domain;

/**
 * Classification of a Minecraft version, mirroring the {@code type} field of
 * the official version manifest.
 */
public enum VersionType {
    RELEASE("release"),
    SNAPSHOT("snapshot"),
    OLD_BETA("old_beta"),
    OLD_ALPHA("old_alpha");

    private final String id;

    VersionType(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /**
     * Maps the raw manifest string to a type.
     *
     * <p>Unknown types are mapped to {@link #SNAPSHOT} rather than throwing:
     * Mojang has introduced new type strings before, and refusing to start over
     * an unrecognised label would be worse than treating it as "not a stable
     * release". The original string is preserved on
     * {@link MinecraftVersion#rawType()}.
     */
    public static VersionType fromManifest(String raw) {
        if (raw == null) {
            return SNAPSHOT;
        }
        for (VersionType candidate : values()) {
            if (candidate.id.equalsIgnoreCase(raw)) {
                return candidate;
            }
        }
        return SNAPSHOT;
    }

    public boolean isStable() {
        return this == RELEASE;
    }
}
