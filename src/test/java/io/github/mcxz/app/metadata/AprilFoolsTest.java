package io.github.mcxz.app.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pins the April Fools' whitelist, which is the only way to recognise them. */
class AprilFoolsTest {

    @Test
    void recognisesEveryKnownReleaseInItsPublishedSpelling() {
        // Ids exactly as they appear in the manifest, verified against the live
        // document on 2026-10-22 (920 versions in total).
        String[] known = {
            "15w14a",
            "1.RV-Pre1",
            "3D Shareware v1.34",
            "20w14infinite",
            "22w13oneblockatatime",
            "23w13a_or_b",
            "24w14potato",
            "25w14craftmine"
        };
        for (String id : known) {
            assertTrue(AprilFools.isAprilFools(id), "missed " + id);
        }
    }

    @Test
    void recognisesTheAprilFoolsTwoPointZeroButNotAPlainTwo() {
        // 2.0 is the 2013 April Fools' release; there is no ordinary version
        // named "2.0", but the check must not degrade into "starts with 2".
        assertTrue(AprilFools.isAprilFools("2.0"));
        assertFalse(AprilFools.isAprilFools("2.1"));
        assertFalse(AprilFools.isAprilFools("2"));
    }

    @Test
    void doesNotMistakeRealSnapshotsForPranks() {
        // These all fall in the first week of April and would be caught by a
        // date heuristic, which is exactly why a whitelist is used.
        String[] real = {
            "24w14a", "20w14a", "19w14a", "23w14a", "25w14a",
            "1.21.1", "1.20.1", "26.3", "26.4-snapshot-5", "13w01a"
        };
        for (String id : real) {
            assertFalse(AprilFools.isAprilFools(id), "wrongly flagged " + id);
        }
    }

    @Test
    void toleratesTheSpellingDifferencesBetweenSources() {
        // Mirrors and wikis write the same release differently; the classifier
        // must not depend on which copy the user's manifest came from.
        assertTrue(AprilFools.isAprilFools("1.rv-pre1"));
        assertTrue(AprilFools.isAprilFools("1_RV_Pre1"));
        assertTrue(AprilFools.isAprilFools("22w13oneBlockAtATime"));
        assertTrue(AprilFools.isAprilFools("  24w14potato  "));
        assertTrue(AprilFools.isAprilFools("23w13a-or-b"));
    }

    @Test
    void rejectsNullOrBlankInsteadOfThrowing() {
        // Called from a UI filter on every row, so it must never throw.
        assertFalse(AprilFools.isAprilFools(null));
        assertFalse(AprilFools.isAprilFools(""));
        assertFalse(AprilFools.isAprilFools("   "));
    }

    @Test
    void whitelistSizeIsPinnedSoAnEditCannotGoUnnoticed() {
        // Shrinking the list silently hides versions from the April Fools' tab;
        // growing it silently pulls ordinary snapshots out of the snapshot tab.
        // Either way the change must be deliberate and update this number.
        assertEquals(9, AprilFools.count());
    }

    @Test
    void normalizeFoldsCaseAndSeparators() {
        assertEquals("22w13oneblockatatime", AprilFools.normalize("22W13oneBlockAtATime"));
        assertEquals("23w13a or b", AprilFools.normalize("23w13a_or_b"));
        assertEquals("1 rv pre1", AprilFools.normalize("1.RV-Pre1"));
    }
}
