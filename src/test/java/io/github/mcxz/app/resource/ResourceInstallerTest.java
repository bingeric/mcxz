package io.github.mcxz.app.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.download.DownloadEngine;
import io.github.mcxz.app.download.FileDownloader;
import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.filesystem.StagingArea;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.source.DefaultSourceResolver;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResourceInstallerTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("downloads into isolated version folder, skips SHA-512 matches, and surfaces manual items")
    void installsIntoIsolatedVersionAndHandlesManualDownloads() throws IOException {
        Path mcRoot = tempDir.resolve(".minecraft");
        Path versionDir = mcRoot.resolve("versions/1.21.4-fabric");
        Path modsDir = versionDir.resolve("mods");
        Files.createDirectories(modsDir);

        byte[] payload = "mod-jar-content".getBytes(StandardCharsets.UTF_8);
        Path sample = tempDir.resolve("sample.jar");
        Files.write(sample, payload);
        String sha512 = StagingArea.sha512(sample);
        FileIntegrity integrity = FileIntegrity.ofSha512(payload.length, sha512);

        // Pre-populate an existing verified file to verify skip behavior.
        Files.write(modsDir.resolve("already.jar"), payload);

        AtomicInteger fetchCount = new AtomicInteger();
        DownloadEngine engine = new DownloadEngine(
                new DownloadEngine.HttpClientFacade() {
                    @Override
                    public FileDownloader.Outcome fetch(
                            URI url,
                            FileIntegrity expected,
                            Path tempFile,
                            FileDownloader.ProgressListener progress,
                            AtomicBoolean cancelled) {
                        fetchCount.incrementAndGet();
                        try {
                            Files.write(tempFile, payload);
                            return FileDownloader.Outcome.success(tempFile, payload.length, true);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    @Override
                    public int statusOf(URI url) {
                        return 200;
                    }
                },
                DefaultSourceResolver.forMode(io.github.mcxz.app.domain.SourceMode.OFFICIAL_FIRST),
                AppLogger.noop(),
                4,
                "MCXZ-test");

        InstalledVersion target = new InstalledVersion(
                "1.21.4-fabric", "1.21.4", "Fabric", versionDir, modsDir, true, false, 1);

        ResourceInstaller installer = new ResourceInstaller(engine, AppLogger.noop());
        ResourceInstaller.Outcome outcome = installer.install(
                mcRoot,
                target,
                ResourceType.MOD,
                List.of(
                        new ResourceVersion.FileEntry("already.jar", URI.create("https://cdn.modrinth.com/a.jar"),
                                integrity, true, ""),
                        new ResourceVersion.FileEntry("fresh.jar", URI.create("https://cdn.modrinth.com/b.jar"),
                                integrity, true, ""),
                        new ResourceVersion.FileEntry("restricted.jar", null,
                                FileIntegrity.UNKNOWN, false, "https://www.curseforge.com/projects/1/files/2")),
                null,
                new AtomicBoolean());

        assertTrue(outcome.ok());
        assertEquals(modsDir.toAbsolutePath().normalize(), outcome.targetDirectory());
        assertEquals(1, outcome.downloadedCount());
        assertEquals(1, outcome.skippedCount());
        assertEquals(1, fetchCount.get(), "already-verified file must not be re-downloaded");
        assertTrue(Files.isRegularFile(modsDir.resolve("fresh.jar")));
        assertEquals(1, outcome.manualDownloads().size());
        assertEquals("https://www.curseforge.com/projects/1/files/2",
                outcome.manualDownloads().get(0).webUrl());
    }

    @Test
    @DisplayName("rejects unsafe traversal filenames before downloading")
    void rejectsTraversalFileName() {
        DownloadEngine engine = new DownloadEngine(
                new DownloadEngine.HttpClientFacade() {
                    @Override
                    public FileDownloader.Outcome fetch(
                            URI url, FileIntegrity expected, Path tempFile,
                            FileDownloader.ProgressListener progress, AtomicBoolean cancelled) {
                        throw new AssertionError("must not download unsafe filename");
                    }

                    @Override
                    public int statusOf(URI url) {
                        return -1;
                    }
                },
                DefaultSourceResolver.forMode(io.github.mcxz.app.domain.SourceMode.OFFICIAL_FIRST),
                AppLogger.noop(),
                2,
                "MCXZ-test");

        ResourceInstaller installer = new ResourceInstaller(engine, AppLogger.noop());
        ResourceInstaller.Outcome outcome = installer.install(
                tempDir.resolve(".minecraft"),
                null,
                ResourceType.SHADER,
                List.of(new ResourceVersion.FileEntry(
                        "../evil.zip", URI.create("https://cdn.modrinth.com/evil.zip"),
                        FileIntegrity.UNKNOWN, true, "")),
                null,
                new AtomicBoolean());

        assertFalse(outcome.ok());
        assertEquals("err.resource.invalidFileName", outcome.error().messageKey());
    }
}
