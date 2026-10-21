package io.github.mcxz.app.domain;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * The outcome of an install run.
 *
 * <p>Use {@link #success} or {@link #failure} rather than the constructor so that
 * the "no error on success / error present on failure" invariant cannot be
 * violated.
 *
 * @param ok whether every step of the plan completed and verified
 * @param versionId the version id that was installed, or {@code null} on failure
 * @param gameDirectory the directory installed into, or {@code null} on failure
 *           before the target was resolved
 * @param fileCount how many files were committed
 * @param warnings non-fatal issues the user should know about
 * @param error the failure, or {@code null} when {@code ok}
 */
public record InstallResult(
        boolean ok,
        String versionId,
        Path gameDirectory,
        int fileCount,
        List<String> warnings,
        AppError error) {

    public InstallResult {
        Objects.requireNonNull(warnings, "warnings");
        warnings = List.copyOf(warnings);
        if (ok && error != null) {
            throw new IllegalArgumentException("a successful result must not carry an error");
        }
        if (!ok && error == null) {
            throw new IllegalArgumentException("a failed result must carry an error");
        }
        if (fileCount < 0) {
            throw new IllegalArgumentException("fileCount must be >= 0");
        }
    }

    public static InstallResult success(String versionId, Path gameDirectory, int fileCount) {
        return new InstallResult(true, versionId, gameDirectory, fileCount, List.of(), null);
    }

    public static InstallResult success(
            String versionId, Path gameDirectory, int fileCount, List<String> warnings) {
        return new InstallResult(true, versionId, gameDirectory, fileCount, warnings, null);
    }

    public static InstallResult failure(AppError error) {
        return new InstallResult(false, null, null, 0, List.of(), error);
    }

    public static InstallResult failure(AppError error, List<String> warnings) {
        return new InstallResult(false, null, null, 0, warnings, error);
    }
}
