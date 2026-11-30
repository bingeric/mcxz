package io.github.mcxz.app.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.filesystem.GameDirectory;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallVerifierTest {

    @Test
    @DisplayName("verification failure preserves problem details on AppError.detail()")
    void verificationErrorPreservesDetail(@TempDir Path tempDir) throws IOException {
        GameDirectory gameDir = GameDirectory.open(tempDir);
        Path versionDir = tempDir.resolve("versions/1.21.4");
        Files.createDirectories(versionDir);
        Files.writeString(versionDir.resolve("1.21.4.json"), "{\"id\":\"1.21.4\"}", StandardCharsets.UTF_8);

        ManagedFile missingClient = ManagedFile.downloadable(
                "versions/1.21.4/1.21.4.jar",
                1234,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                URI.create("https://example.invalid/client.jar"));

        InstallPlan plan = new InstallPlan(
                "1.21.4",
                "1.21.4",
                LoaderId.VANILLA,
                "",
                tempDir,
                List.of(missingClient),
                List.of(),
                21);

        AppError error = InstallVerifier.verify(plan, gameDir);
        assertNotNull(error);
        assertEquals(ErrorType.VERIFICATION_FAILED, error.type());
        assertTrue(error.detail().contains("versions/1.21.4/1.21.4.jar"),
                "detail must identify the missing file, got: " + error.detail());
    }

    @Test
    @DisplayName("verification succeeds when version JSON and planned files exist with matching sizes")
    void verificationPassesWhenAllFilesPresent(@TempDir Path tempDir) throws IOException {
        GameDirectory gameDir = GameDirectory.open(tempDir);
        Path versionDir = tempDir.resolve("versions/1.21.4");
        Files.createDirectories(versionDir);
        Files.writeString(versionDir.resolve("1.21.4.json"), "{\"id\":\"1.21.4\"}", StandardCharsets.UTF_8);
        byte[] clientBytes = new byte[] {1, 2, 3, 4};
        Files.write(versionDir.resolve("1.21.4.jar"), clientBytes);

        ManagedFile client = ManagedFile.downloadable(
                "versions/1.21.4/1.21.4.jar",
                clientBytes.length,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                URI.create("https://example.invalid/client.jar"));

        InstallPlan plan = new InstallPlan(
                "1.21.4",
                "1.21.4",
                LoaderId.VANILLA,
                "",
                tempDir,
                List.of(client),
                List.of(),
                21);

        assertNull(InstallVerifier.verify(plan, gameDir));
    }
}
