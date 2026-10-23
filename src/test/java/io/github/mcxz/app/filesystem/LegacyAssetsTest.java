package io.github.mcxz.app.filesystem;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.logging.AppLogger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises the legacy asset copier against a real temporary directory. */
class LegacyAssetsTest {

    private static final String HASH_A = "a".repeat(40);
    private static final String HASH_B = "b".repeat(40);

    private final List<String> log = new ArrayList<>();
    private final AppLogger logger = (level, message, error) -> log.add(level + " " + message);

    /** Writes one fake object under {@code assets/objects/<ab>/<hash>}. */
    private static Path object(Path gameDirectory, String hash, String content) throws Exception {
        String path = "assets/objects/" + hash.substring(0, 2) + "/" + hash;
        Path file = gameDirectory.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static InstallPlan.MaterializeAssetsStep virtualStep(String index, String... names) {
        List<InstallPlan.AssetLink> links = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            links.add(new InstallPlan.AssetLink(names[i], i % 2 == 0 ? HASH_A : HASH_B));
        }
        return new InstallPlan.MaterializeAssetsStep(index, true, false, links);
    }

    @Test
    @DisplayName("objects are placed under assets/virtual/<index>")
    void virtualTreesAreBuilt(@TempDir Path gameDirectory) throws Exception {
        object(gameDirectory, HASH_A, "language file");
        InstallPlan.MaterializeAssetsStep step =
                virtualStep("legacy", "lang/en_US.lang");
        LegacyAssets.Summary summary = new LegacyAssets(logger).materialize(step, gameDirectory);

        assertTrue(summary.ok(), summary.failures().toString());
        assertEquals(1, summary.total());
        Path placed = gameDirectory.resolve("assets/virtual/legacy/lang/en_US.lang");
        assertTrue(Files.isRegularFile(placed));
        assertEquals("language file", Files.readString(placed, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("map_to_resources places objects under resources/")
    void resourcesTreeIsBuilt(@TempDir Path gameDirectory) throws Exception {
        object(gameDirectory, HASH_B, "splash");
        InstallPlan.MaterializeAssetsStep step = new InstallPlan.MaterializeAssetsStep(
                "pre-1.6", false, true,
                List.of(new InstallPlan.AssetLink("title/splash.txt", HASH_B)));

        LegacyAssets.Summary summary = new LegacyAssets(logger).materialize(step, gameDirectory);

        assertTrue(summary.ok(), summary.failures().toString());
        assertTrue(Files.isRegularFile(gameDirectory.resolve("resources/title/splash.txt")));
    }

    @Test
    @DisplayName("both flags are honoured in one run")
    void bothTreesCanBeBuiltAtOnce(@TempDir Path gameDirectory) throws Exception {
        object(gameDirectory, HASH_A, "shared");
        InstallPlan.MaterializeAssetsStep step = new InstallPlan.MaterializeAssetsStep(
                "legacy", true, true,
                List.of(new InstallPlan.AssetLink("icon.png", HASH_A)));

        LegacyAssets.Summary summary = new LegacyAssets(logger).materialize(step, gameDirectory);

        assertTrue(summary.ok(), summary.failures().toString());
        assertEquals(2, summary.total());
        assertTrue(Files.isRegularFile(gameDirectory.resolve("resources/icon.png")));
        assertTrue(Files.isRegularFile(gameDirectory.resolve("assets/virtual/legacy/icon.png")));
    }

    @Test
    @DisplayName("a placed copy holds exactly the object bytes")
    void contentIsPreserved(@TempDir Path gameDirectory) throws Exception {
        byte[] original = new byte[] {0, 1, 2, 3, (byte) 0xff, 65, 66};
        String path = "assets/objects/" + HASH_A.substring(0, 2) + "/" + HASH_A;
        Path source = gameDirectory.resolve(path);
        Files.createDirectories(source.getParent());
        Files.write(source, original);

        new LegacyAssets(logger).materialize(virtualStep("legacy", "blob.bin"), gameDirectory);

        Path placed = gameDirectory.resolve("assets/virtual/legacy/blob.bin");
        assertArrayEquals(original, Files.readAllBytes(placed));
    }

    @Test
    @DisplayName("running twice is a no-op the second time")
    void secondRunSkipsEverything(@TempDir Path gameDirectory) throws Exception {
        object(gameDirectory, HASH_A, "x");
        InstallPlan.MaterializeAssetsStep step = virtualStep("legacy", "a.txt");
        LegacyAssets assets = new LegacyAssets(logger);

        LegacyAssets.Summary first = assets.materialize(step, gameDirectory);
        LegacyAssets.Summary second = assets.materialize(step, gameDirectory);

        assertTrue(first.ok());
        assertTrue(second.ok());
        assertEquals(1, second.skipped());
        assertEquals(0, second.linked() + second.copied());
    }

    @Test
    @DisplayName("a stale target of the wrong size is replaced")
    void staleTargetIsReplaced(@TempDir Path gameDirectory) throws Exception {
        object(gameDirectory, HASH_A, "correct");
        Path placed = gameDirectory.resolve("assets/virtual/legacy/a.txt");
        Files.createDirectories(placed.getParent());
        Files.writeString(placed, "wrong size and content", StandardCharsets.UTF_8);

        new LegacyAssets(logger).materialize(virtualStep("legacy", "a.txt"), gameDirectory);

        assertEquals("correct", Files.readString(placed, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("a missing object is reported instead of silently skipped")
    void missingObjectIsReported(@TempDir Path gameDirectory) {
        // HASH_A was never written: the download layer lost it.
        LegacyAssets.Summary summary =
                new LegacyAssets(logger).materialize(virtualStep("legacy", "a.txt"), gameDirectory);

        assertFalse(summary.ok());
        assertEquals(1, summary.failures().size());
        assertTrue(summary.failures().get(0).contains(HASH_A), summary.failures().get(0));
    }

    @Test
    @DisplayName("one missing object does not stop the others")
    void oneFailureDoesNotAbortTheRest(@TempDir Path gameDirectory) throws Exception {
        object(gameDirectory, HASH_B, "ok");
        InstallPlan.MaterializeAssetsStep step = new InstallPlan.MaterializeAssetsStep(
                "legacy", true, false,
                List.of(
                        new InstallPlan.AssetLink("missing.txt", HASH_A),
                        new InstallPlan.AssetLink("present.txt", HASH_B)));

        LegacyAssets.Summary summary = new LegacyAssets(logger).materialize(step, gameDirectory);

        assertEquals(1, summary.failures().size());
        assertEquals(1, summary.linked() + summary.copied());
        assertTrue(Files.isRegularFile(gameDirectory.resolve("assets/virtual/legacy/present.txt")));
    }

    @Test
    @DisplayName("an escaping asset name cannot write outside the game directory")
    void escapingNamesAreRefused(@TempDir Path root) throws Exception {
        Path gameDirectory = root.resolve("game");
        // The object must exist where the step expects it, so create the hash
        // file first, then try to place it at an escaping name. AssetLink already
        // rejects "..", so this drives the second line of defence in place().
        object(gameDirectory, HASH_A, "payload");

        LegacyAssets assets = new LegacyAssets(logger);
        LegacyAssets.Placement placement =
                assets.place(gameDirectory.resolve("assets/objects/aa/" + HASH_A),
                        gameDirectory, "../escaped.txt");

        assertEquals(LegacyAssets.Placement.FAILED, placement);
        assertFalse(Files.exists(root.resolve("escaped.txt")),
                "an escaping path must not create a file");
    }

    @Test
    @DisplayName("a linked target shares content with the object")
    void linksShareStorageWhereSupported(@TempDir Path gameDirectory) throws Exception {
        Path source = object(gameDirectory, HASH_A, "shared");
        LegacyAssets assets = new LegacyAssets(logger);
        LegacyAssets.Placement placement =
                assets.place(source, gameDirectory, "resources/shared.txt");

        // Either outcome is correct: some filesystems (and some CI sandboxes)
        // refuse hard links. What must hold is that the content is readable and
        // that a copy is only made when the link fails.
        assertTrue(placement == LegacyAssets.Placement.LINKED
                || placement == LegacyAssets.Placement.COPIED, placement.toString());
        Path placed = gameDirectory.resolve("resources/shared.txt");
        assertEquals("shared", Files.readString(placed, StandardCharsets.UTF_8));
        if (placement == LegacyAssets.Placement.COPIED) {
            assertNotSame(source, placed);
        }
    }

    @Test
    @DisplayName("the summary counts add up to the number of targets")
    void summaryTotalsAreConsistent(@TempDir Path gameDirectory) throws Exception {
        object(gameDirectory, HASH_A, "a");
        object(gameDirectory, HASH_B, "b");
        InstallPlan.MaterializeAssetsStep step = new InstallPlan.MaterializeAssetsStep(
                "legacy", true, true,
                List.of(
                        new InstallPlan.AssetLink("one.txt", HASH_A),
                        new InstallPlan.AssetLink("two.txt", HASH_B)));

        LegacyAssets.Summary summary = new LegacyAssets(logger).materialize(step, gameDirectory);

        // Two objects x two trees.
        assertEquals(4, summary.total());
        assertTrue(summary.ok());
    }
}
