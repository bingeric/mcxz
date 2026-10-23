package io.github.mcxz.app.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the installer's plan invariants.
 *
 * <p>{@link InstallPlan} rejects combinations that cannot be installed, so that a
 * bad plan fails at construction rather than halfway through writing files.
 */
class InstallPlanTest {

    private static InstallPlan plan(
            String versionId, String mcVersion, LoaderId loader, String loaderVersion,
            java.util.List<ManagedFile> files, java.util.List<InstallPlan.InstallStep> steps) {
        return new InstallPlan(versionId, mcVersion, loader, loaderVersion,
                java.nio.file.Path.of("/games/.minecraft").toAbsolutePath(),
                files, steps, 21);
    }

    @Test
    @DisplayName("a vanilla plan needs no loader version")
    void vanillaHasNoLoaderVersion() {
        InstallPlan created = plan("1.21.4", "1.21.4", LoaderId.VANILLA, "",
                java.util.List.of(ManagedFile.produced("versions/1.21.4/1.21.4.json")),
                java.util.List.of());
        assertFalse(created.loader().isModLoader());
    }

    @Test
    @DisplayName("a mod loader plan without a loader version is rejected")
    void modLoaderNeedsVersion() {
        assertThrows(IllegalArgumentException.class, () -> plan(
                "fabric-loader-0.16.10-1.21.4", "1.21.4", LoaderId.FABRIC, null,
                java.util.List.of(ManagedFile.produced("versions/x/x.json")),
                java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> plan(
                "fabric-loader-0.16.10-1.21.4", "1.21.4", LoaderId.FABRIC, "  ",
                java.util.List.of(ManagedFile.produced("versions/x/x.json")),
                java.util.List.of()));
    }

    @Test
    @DisplayName("a vanilla plan carrying a loader version is rejected")
    void vanillaRejectsLoaderVersion() {
        assertThrows(IllegalArgumentException.class, () -> plan(
                "1.21.4", "1.21.4", LoaderId.VANILLA, "0.16.10",
                java.util.List.of(ManagedFile.produced("versions/1.21.4/1.21.4.json")),
                java.util.List.of()));
    }

    @Test
    @DisplayName("a plan with no files is rejected")
    void emptyPlanIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> plan(
                "1.21.4", "1.21.4", LoaderId.VANILLA, "",
                java.util.List.of(), java.util.List.of()));
    }

    @Test
    @DisplayName("the game directory must be absolute")
    void relativeDirectoryIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new InstallPlan(
                "1.21.4", "1.21.4", LoaderId.VANILLA, "",
                java.nio.file.Path.of(".minecraft"),
                java.util.List.of(ManagedFile.produced("versions/1.21.4/1.21.4.json")),
                java.util.List.of(), 21));
    }

    @Test
    @DisplayName("the download total only counts files that need downloading")
    void totalBytesCountsOnlyDownloads() {
        // A locally produced file contributes nothing, otherwise the progress bar
        // would never reach 100%.
        InstallPlan created = plan("1.21.4", "1.21.4", LoaderId.VANILLA, "",
                java.util.List.of(
                        ManagedFile.produced("versions/1.21.4/1.21.4.json"),
                        ManagedFile.downloadable("versions/1.21.4/1.21.4.jar", 1000,
                                "0123456789abcdef0123456789abcdef01234567",
                                java.net.URI.create("https://example.invalid/a.jar")),
                        ManagedFile.downloadable("libraries/a.jar", 500,
                                "0123456789abcdef0123456789abcdef01234567",
                                java.net.URI.create("https://example.invalid/b.jar"))),
                java.util.List.of());
        assertTrue(created.totalDownloadBytes() == 1500,
                "expected 1500 bytes, got " + created.totalDownloadBytes());
    }

    @Test
    @DisplayName("WriteTextStep paths may not escape the game directory")
    void writeTextStepPathIsRelative() {
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.WriteTextStep("/etc/passwd", "{}", Note.of("step.writeFile", "x")));
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.WriteTextStep("versions\\x\\x.json", "{}", Note.of("step.writeFile", "x")));
        assertThrows(IllegalArgumentException.class,
                () -> new InstallPlan.WriteTextStep("", "{}", Note.of("step.writeFile", "x")));
    }

    @Test
    @DisplayName("a null size window in FileIntegrity is not a verification pass")
    void unknownIntegrityCannotPass() {
        assertFalse(FileIntegrity.UNKNOWN.isVerifiable());
        // Size alone must never be treated as verification: a truncated file of
        // the right length would pass.
        assertFalse(FileIntegrity.ofSha1(100, "").isVerifiable());
        assertTrue(FileIntegrity.ofSha1(100,
                "0123456789abcdef0123456789abcdef01234567").isVerifiable());
    }
}
