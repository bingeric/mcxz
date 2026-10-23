package io.github.mcxz.app.metadata;

import java.util.Locale;
import java.util.Set;

/**
 * Identifies the April Fools' snapshot releases.
 *
 * <p>The official version manifest carries no marker for these: every April
 * Fools' release is published as an ordinary {@code snapshot}, so there is
 * nothing in the metadata to detect. They can therefore only be recognised by
 * name, and this class is that list.
 *
 * <p>A whitelist is used rather than a heuristic on purpose. The April Fools'
 * releases are published during the first week of April, but so are ordinary
 * snapshots ({@code 24w14a}, {@code 20w14a}, {@code 19w14a} and {@code 1.21.1}
 * all fall in that window), so a date rule mislabels real snapshots. Guessing
 * wrong here is worse than not classifying at all: a version filed under
 * "April Fools" that is really a normal snapshot, or one hidden from the
 * snapshots tab, is a user-visible lie about the version list.
 *
 * <p>The list is fixed history — no future release can appear in it by accident
 * — so it is safe to keep as a constant. When Mojang publishes a new April
 * Fools' release, add its exact id (as it appears in the manifest) and extend
 * {@code AprilFoolsTest}.
 */
public final class AprilFools {

    /**
     * Exact manifest ids of the April Fools' releases.
     *
     * <p>Ids are case-sensitive as published: {@code 1.RV-Pre1},
     * {@code 3D Shareware v1.34} and {@code 2.0} contain capitals and spaces,
     * while {@code 22w13oneblockatatime} is stored lowercase in the manifest.
     * Comparison is normalised (see {@link #isAprilFools(String)}) so that a
     * launcher-rewritten lowercase copy of {@code 1.RV-Pre1} still matches.
     */
    private static final Set<String> IDS = Set.of(
            "2.0",
            "15w14a",
            "1.RV-Pre1",
            "3D Shareware v1.34",
            "20w14infinite",
            "22w13oneblockatatime",
            "23w13a_or_b",
            "24w14potato",
            "25w14craftmine");

    /**
     * {@link #IDS} in {@link #normalize} form.
     *
     * <p>Both sides of the lookup must be normalised: normalising only the query
     * would make {@code 1.RV-Pre1} and {@code 22w13oneblockatatime} unmatchable
     * (their stored form differs from their normalised form), which is exactly
     * the kind of bug that looks like "the whitelist simply does not work".
     */
    private static final Set<String> NORMALIZED_IDS = IDS.stream()
            .map(AprilFools::normalize)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private AprilFools() {
    }

    /**
     * Returns whether the given manifest id belongs to an April Fools' release.
     *
     * <p>Comparison ignores case and treats underscores, spaces and hyphens as
     * interchangeable, because the same release is written differently across
     * sources ({@code 22w13oneBlockAtATime} in the wiki, {@code 22w13oneblockatatime}
     * in the manifest, {@code 22w13_one_block_at_a_time} in some mirrors).
     *
     * @param versionId the manifest id, may be {@code null}
     * @return {@code true} only for a known April Fools' id
     */
    public static boolean isAprilFools(String versionId) {
        if (versionId == null || versionId.isBlank()) {
            return false;
        }
        return NORMALIZED_IDS.contains(normalize(versionId));
    }

    /**
     * Folds the spelling differences between sources into one comparable form.
     *
     * <p>Case, underscores, hyphens and dots are all folded to one another. The
     * dot matters for a concrete case: {@code 1.RV-Pre1} is published with a dot
     * after the {@code 1}, and a source that rewrote the id with an underscore
     * ({@code 1_RV_Pre1}) would otherwise not match — the lookup would fail
     * silently and the release would be filed as an ordinary snapshot.
     *
     * @param versionId the raw id
     * @return lowercase id with every separator turned into a space
     */
    static String normalize(String versionId) {
        return versionId.trim()
                .toLowerCase(Locale.ROOT)
                .replace('_', ' ')
                .replace('-', ' ')
                .replace('.', ' ');
    }

    /**
     * Returns the number of known April Fools' releases.
     *
     * <p>Exposed so a test can pin the size: silently shrinking the list would
     * hide versions from the April Fools' tab, and silently growing it would
     * pull ordinary snapshots out of the snapshots tab.
     *
     * @return the count of whitelisted ids
     */
    public static int count() {
        return IDS.size();
    }
}
