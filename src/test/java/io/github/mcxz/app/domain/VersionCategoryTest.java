package io.github.mcxz.app.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Covers the grouping the version tabs and the row badges share. */
class VersionCategoryTest {

    private static MinecraftVersion version(String id, VersionType type) {
        return new MinecraftVersion(id, type.id(), type,
                "https://example.invalid/" + id + ".json", Instant.EPOCH, "");
    }

    @Test
    void releasesBelongToTheReleaseGroupOnly() {
        MinecraftVersion release = version("1.20.1", VersionType.RELEASE);
        assertTrue(VersionCategory.RELEASE.accepts(release, false));
        assertFalse(VersionCategory.SNAPSHOT.accepts(release, false));
        assertFalse(VersionCategory.OLD.accepts(release, false));
        assertFalse(VersionCategory.APRIL_FOOLS.accepts(release, false));
        assertTrue(VersionCategory.ALL.accepts(release, false));
    }

    @Test
    void bothOldTypesShareTheOldGroup() {
        MinecraftVersion beta = version("b1.7.3", VersionType.OLD_BETA);
        MinecraftVersion alpha = version("a1.2.6", VersionType.OLD_ALPHA);
        assertTrue(VersionCategory.OLD.accepts(beta, false));
        assertTrue(VersionCategory.OLD.accepts(alpha, false));
        assertEquals(VersionCategory.OLD, VersionCategory.classify(beta, false));
        assertEquals(VersionCategory.OLD, VersionCategory.classify(alpha, false));
    }

    @Test
    void aprilFoolsIsPulledOutOfTheSnapshotGroup() {
        // The manifest publishes them as ordinary snapshots, so without the set
        // bit they would be indistinguishable from real snapshots.
        MinecraftVersion prank = version("24w14potato", VersionType.SNAPSHOT);
        assertTrue(VersionCategory.APRIL_FOOLS.accepts(prank, true));
        assertFalse(VersionCategory.SNAPSHOT.accepts(prank, true));
        assertEquals(VersionCategory.APRIL_FOOLS, VersionCategory.classify(prank, true));
        assertTrue(VersionCategory.ALL.accepts(prank, true));
    }

    @Test
    void aPlainSnapshotStaysInTheSnapshotGroup() {
        MinecraftVersion snapshot = version("24w14a", VersionType.SNAPSHOT);
        assertTrue(VersionCategory.SNAPSHOT.accepts(snapshot, false));
        assertFalse(VersionCategory.APRIL_FOOLS.accepts(snapshot, false));
        assertEquals(VersionCategory.SNAPSHOT, VersionCategory.classify(snapshot, false));
    }

    @Test
    void classifyNeverReturnsAll() {
        for (VersionType type : VersionType.values()) {
            VersionCategory category = VersionCategory.classify(version("x", type), false);
            assertTrue(category != VersionCategory.ALL, "classify returned ALL for " + type);
        }
    }

    @Test
    void classifyAndAcceptsAgreeForEveryCombination() {
        // The tab counts use classify() and the list uses accepts(); if they
        // disagreed a tab would say one number and show another.
        for (VersionType type : VersionType.values()) {
            for (boolean april : new boolean[] {false, true}) {
                MinecraftVersion candidate = version("v", type);
                VersionCategory actual = VersionCategory.classify(candidate, april);
                for (VersionCategory group : VersionCategory.values()) {
                    boolean expected = group == VersionCategory.ALL || group == actual;
                    assertEquals(expected, group.accepts(candidate, april),
                            group + " vs " + actual + " type=" + type + " april=" + april);
                }
            }
        }
    }

    @Test
    void nullVersionIsAcceptedNowhereNotEvenByAll() {
        for (VersionCategory group : VersionCategory.values()) {
            assertFalse(group.accepts(null, false), group + " accepted null");
        }
        assertThrows(IllegalArgumentException.class,
                () -> VersionCategory.classify(null, false));
    }

    @Test
    void fromNameFallsBackToAllForUnknownValues() {
        // A corrupt or older settings file must not stop the window opening.
        assertEquals(VersionCategory.RELEASE, VersionCategory.fromName("release"));
        assertEquals(VersionCategory.APRIL_FOOLS, VersionCategory.fromName("  april_fools "));
        assertEquals(VersionCategory.ALL, VersionCategory.fromName(null));
        assertEquals(VersionCategory.ALL, VersionCategory.fromName(""));
        assertEquals(VersionCategory.ALL, VersionCategory.fromName("  "));
        assertEquals(VersionCategory.ALL, VersionCategory.fromName("nonsense"));
    }

    @Test
    void everyTabHasAMessageKey() {
        for (VersionCategory group : VersionCategory.values()) {
            assertTrue(group.messageKey().startsWith("version."),
                    group + " key " + group.messageKey());
        }
    }
}
