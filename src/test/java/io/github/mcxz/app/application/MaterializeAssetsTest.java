package io.github.mcxz.app.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.metadata.AssetIndexFile;
import io.github.mcxz.app.metadata.VersionJson;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Covers the legacy asset copy step: planning it for the versions that need it
 * and executing it without duplicating content.
 */
class MaterializeAssetsTest {

    private static final String HASH_A = "a".repeat(40);
    private static final String HASH_B = "b".repeat(40);

    private static final String LEGACY_JSON = """
            {
              "id": "1.6.4",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "assets": "legacy",
              "assetIndex": {
                "id": "legacy",
                "url": "https://example.invalid/legacy.json",
                "sha1": "%s",
                "size": 400
              },
              "libraries": []
            }
            """.formatted("c".repeat(40));

    private static AssetIndexFile legacyIndex() {
        return new AssetIndexFile(
                "legacy",
                new java.util.TreeMap<>(Map.of(
                        "lang/en_US.lang", new AssetIndexFile.AssetObject(HASH_A, 12),
                        "sound/click.ogg", new AssetIndexFile.AssetObject(HASH_B, 34))),
                true,
                false);
    }

    private static InstallPlan plan(AssetIndexFile index) throws Exception {
        VersionJson json = VersionJson.parse(LEGACY_JSON);
        return new InstallPlanner()
                .plan(Path.of("games").toAbsolutePath(), "1.6.4", json, LEGACY_JSON, index,
                        LoaderId.VANILLA, null, null, null)
                .plan();
    }

    @Test
    @DisplayName("a legacy index produces a materialisation step")
    void legacyIndexProducesAStep() throws Exception {
        InstallPlan planned = plan(legacyIndex());

        InstallPlan.MaterializeAssetsStep step = planned.steps().stream()
                .filter(InstallPlan.MaterializeAssetsStep.class::isInstance)
                .map(InstallPlan.MaterializeAssetsStep.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no materialisation step in " + planned.steps()));

        assertEquals("legacy", step.assetIndexId());
        assertTrue(step.virtual());
        assertFalse(step.mapToResources());
        assertEquals(2, step.objects().size());
    }

    @Test
    @DisplayName("a modern index produces no step at all")
    void modernIndexProducesNoStep() throws Exception {
        AssetIndexFile modern = new AssetIndexFile(
                "5",
                new java.util.TreeMap<>(Map.of(
                        "icons/icon_16x16.png", new AssetIndexFile.AssetObject(HASH_A, 12))),
                false,
                false);
        InstallPlan planned = plan(modern);
        assertTrue(planned.steps().stream()
                .noneMatch(InstallPlan.MaterializeAssetsStep.class::isInstance));
    }

    @Test
    @DisplayName("map_to_resources alone also produces a step")
    void mapToResourcesProducesAStep() throws Exception {
        AssetIndexFile index = new AssetIndexFile(
                "pre-1.6",
                new java.util.TreeMap<>(Map.of(
                        "title/splash.txt", new AssetIndexFile.AssetObject(HASH_A, 5))),
                false,
                true);
        InstallPlan planned = plan(index);
        InstallPlan.MaterializeAssetsStep step = planned.steps().stream()
                .filter(InstallPlan.MaterializeAssetsStep.class::isInstance)
                .map(InstallPlan.MaterializeAssetsStep.class::cast)
                .findFirst()
                .orElseThrow();
        assertFalse(step.virtual());
        assertTrue(step.mapToResources());
    }

    @Test
    @DisplayName("an empty legacy index still produces no step")
    void emptyLegacyIndexProducesNoStep() throws Exception {
        // Nothing to copy; adding the step would only fail its own validation.
        AssetIndexFile empty = new AssetIndexFile("legacy", Map.of(), true, false);
        InstallPlan planned = plan(empty);
        assertTrue(planned.steps().stream()
                .noneMatch(InstallPlan.MaterializeAssetsStep.class::isInstance));
    }

    @Test
    @DisplayName("the step rejects a name that escapes its directory")
    void stepRejectsEscapingNames() {
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.AssetLink("../etc/passwd", HASH_A));
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.AssetLink("a/../../b", HASH_A));
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.AssetLink("/absolute", HASH_A));
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.AssetLink("back\\slash", HASH_A));
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.AssetLink("a//b", HASH_A));
    }

    @Test
    @DisplayName("the step rejects a step that would copy nothing")
    void stepRejectsBothFlagsFalse() {
        // Both false means the caller lost the flag the index carried; a silent
        // no-op would look like a successful install of a silent game.
        assertThrows(IllegalArgumentException.class, () -> new InstallPlan.MaterializeAssetsStep(
                "legacy", false, false, List.of(new InstallPlan.AssetLink("a", HASH_A))));
        assertThrows(IllegalArgumentException.class, () -> new InstallPlan.MaterializeAssetsStep(
                "legacy", true, false, List.of()));
    }

    @Test
    @DisplayName("the object path is derived from the hash prefix")
    void objectPathUsesTheHashPrefix() {
        InstallPlan.AssetLink link = new InstallPlan.AssetLink("deep/name.txt", HASH_A);
        assertEquals("assets/objects/aa/" + HASH_A, link.objectPath());
    }
}
