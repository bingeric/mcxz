package io.github.mcxz.app.domain;

/**
 * How aggressively to prefer mirrors over the vendor's own hosts.
 *
 * <p>This is a user-visible setting rather than an internal constant because no
 * single ordering is right for every network. Measured on one machine, the asset
 * mirror served 2.5 files/s while the official CDN served 26.5 files/s; on
 * another, every vendor host was unreachable and only the mirror answered. A
 * policy that hard-codes either answer is wrong half the time.
 *
 * <p>All three modes keep the mirror available as a fallback. "Official first"
 * means the vendor host is tried first, not that a mirror is refused: an install
 * that cannot reach Mojang must still finish, or the setting turns a preference
 * into a failure.
 */
public enum SourceMode {

    /**
     * Mirrors first, except for routes where the official host was measured to be
     * dramatically faster. This is the default because it is the only mode that
     * can be tuned per route without asking the user.
     */
    AUTO("source.mode.auto", true),

    /** Always try the vendor host first, falling back to a mirror on failure. */
    OFFICIAL_FIRST("source.mode.officialFirst", false),

    /** Always try a mirror first, falling back to the vendor host on failure. */
    MIRROR_FIRST("source.mode.mirrorFirst", true);

    private final String messageKey;
    private final boolean prefersMirrorMetadata;

    SourceMode(String messageKey, boolean prefersMirrorMetadata) {
        this.messageKey = messageKey;
        this.prefersMirrorMetadata = prefersMirrorMetadata;
    }

    /** The message key naming this mode in the UI. */
    public String messageKey() {
        return messageKey;
    }

    /** The display name in the current UI language. */
    public String displayName() {
        return io.github.mcxz.app.i18n.Messages.get(messageKey);
    }

    /**
     * Whether metadata documents should be fetched from a mirror before the
     * vendor host.
     *
     * <p>Kept on the enum so the UI does not have to encode this rule itself:
     * "official first" is a single user intent, and every layer has to interpret
     * it the same way.
     */
    public boolean prefersMirrorMetadata() {
        return prefersMirrorMetadata;
    }

    /** Round-trips a stored name; unknown values fall back to {@link #AUTO}. */
    public static SourceMode fromName(String name) {
        if (name != null) {
            for (SourceMode mode : values()) {
                if (mode.name().equalsIgnoreCase(name.trim())) {
                    return mode;
                }
            }
        }
        return AUTO;
    }
}
