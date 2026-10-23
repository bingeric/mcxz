package io.github.mcxz.app.domain;

import java.util.Locale;

/**
 * How the version list is grouped in the UI.
 *
 * <p>The manifest reports four raw types ({@code release}, {@code snapshot},
 * {@code old_beta}, {@code old_alpha}), but the four groups users care about do
 * not line up with them:
 *
 * <ul>
 *   <li>April Fools' releases are published as ordinary snapshots, so they hide
 *       inside {@link #SNAPSHOT} unless they are called out separately;</li>
 *   <li>{@code old_beta} and {@code old_alpha} are both "versions from before
 *       1.0" and nobody looks for them under two separate headings.</li>
 * </ul>
 *
 * <p>This enum keeps that mapping in one place so the filter, the tab labels and
 * the tests cannot drift apart.
 */
public enum VersionCategory {
    RELEASE("version.release"),
    SNAPSHOT("version.snapshot"),
    OLD("version.old"),
    APRIL_FOOLS("version.aprilFools"),
    ALL("version.all");

    private final String messageKey;

    VersionCategory(String messageKey) {
        this.messageKey = messageKey;
    }

    /**
     * Returns the message key of the tab label.
     *
     * @return a key present in both message bundles
     */
    public String messageKey() {
        return messageKey;
    }

    /**
     * Returns the localised tab label.
     *
     * @return the label in the current UI language
     */
    public String displayName() {
        return io.github.mcxz.app.i18n.Messages.get(messageKey);
    }

    /**
     * Returns whether a manifest entry belongs to this group.
     *
     * <p>{@link #ALL} accepts everything; every other group accepts exactly one
     * category. {@link #SNAPSHOT} deliberately excludes April Fools' releases:
     * they would otherwise be indistinguishable from real snapshots, which is
     * the whole reason this grouping exists.
     *
     * @param version the manifest entry
     * @param aprilFools whether {@code version} is a known April Fools' release
     * @return whether the entry is shown under this group
     */
    public boolean accepts(MinecraftVersion version, boolean aprilFools) {
        if (version == null) {
            return false;
        }
        if (this == ALL) {
            return true;
        }
        if (this == APRIL_FOOLS) {
            return aprilFools;
        }
        if (aprilFools) {
            return false;
        }
        return switch (this) {
            case RELEASE -> version.type() == VersionType.RELEASE;
            case SNAPSHOT -> version.type() == VersionType.SNAPSHOT;
            case OLD -> version.type() == VersionType.OLD_BETA
                    || version.type() == VersionType.OLD_ALPHA;
            case APRIL_FOOLS, ALL -> throw new IllegalStateException(
                    "handled above: " + this);
        };
    }

    /**
     * Classifies a version into the single group it is listed under.
     *
     * <p>Used to build the per-tab counts and the badge next to each row, so it
     * must agree with {@link #accepts} — that agreement is asserted by
     * {@code VersionCategoryTest}.
     *
     * @param version the manifest entry
     * @param aprilFools whether {@code version} is a known April Fools' release
     * @return one of {@link #RELEASE}, {@link #SNAPSHOT}, {@link #OLD},
     *     {@link #APRIL_FOOLS}; never {@link #ALL}
     */
    public static VersionCategory classify(MinecraftVersion version, boolean aprilFools) {
        if (version == null) {
            throw new IllegalArgumentException("version");
        }
        if (aprilFools) {
            return APRIL_FOOLS;
        }
        return switch (version.type()) {
            case RELEASE -> RELEASE;
            case SNAPSHOT -> SNAPSHOT;
            case OLD_BETA, OLD_ALPHA -> OLD;
        };
    }

    /**
     * Parses a stored category name, falling back to {@link #ALL}.
     *
     * <p>Persisted settings must never be able to stop the window from opening:
     * an unknown value is treated as "no filter" rather than as an error.
     *
     * @param name the stored name, may be {@code null}
     * @return the matching category, or {@link #ALL}
     */
    public static VersionCategory fromName(String name) {
        if (name == null || name.isBlank()) {
            return ALL;
        }
        String trimmed = name.trim().toUpperCase(Locale.ROOT);
        for (VersionCategory category : values()) {
            if (category.name().equals(trimmed)) {
                return category;
            }
        }
        return ALL;
    }
}
