package io.github.mcxz.app.modpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.application.Installer;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.SourceMode;
import io.github.mcxz.app.download.DownloadEngine;
import io.github.mcxz.app.download.FileDownloader;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModpackInstallerTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("installs base version, downloads mrpack files with fallback URLs, and extracts overrides")
    void installsMrpackEndToEndOffline() throws IOException {
        byte[] modBytes = "sodium-binary".getBytes(StandardCharsets.UTF_8);
        Path tmp = tempDir.resolve("mod.bin");
        Files.write(tmp, modBytes);
        String sha1 = StagingArea.sha1(tmp);
        String sha512 = StagingArea.sha512(tmp);

        String index = """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "versionId": "1.0",
                  "name": "TestPack",
                  "dependencies": {"minecraft": "1.21.4", "fabric-loader": "0.16.10"},
                  "files": [
                    {
                      "path": "mods/sodium.jar",
                      "hashes": {"sha1": "%s", "sha512": "%s"},
                      "downloads": [
                        "https://primary.invalid/sodium.jar",
                        "https://fallback.invalid/sodium.jar"
                      ],
                      "fileSize": %d
                    }
                  ]
                }
                """.formatted(sha1, sha512, modBytes.length);

        Path archive = tempDir.resolve("testpack.mrpack");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(archive))) {
            put(zos, "modrinth.index.json", index);
            put(zos, "overrides/config/pack.cfg", "mode=default");
            put(zos, "client-overrides/config/pack.cfg", "mode=client");
        }

        DownloadEngine engine = new DownloadEngine(
                new DownloadEngine.HttpClientFacade() {
                    @Override
                    public FileDownloader.Outcome fetch(
                            URI url, FileIntegrity integrity, Path tempFile,
                            FileDownloader.ProgressListener progress, AtomicBoolean cancelled) {
                        if ("primary.invalid".equals(url.getHost())) {
                            return FileDownloader.Outcome.failed(new AppError(
                                    ErrorType.NOT_FOUND, "err.download.notFound", List.of("primary.invalid"), "404"));
                        }
                        try {
                            Files.write(tempFile, modBytes);
                            return FileDownloader.Outcome.success(tempFile, modBytes.length, true);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    @Override
                    public int statusOf(URI url) {
                        return 200;
                    }
                },
                DefaultSourceResolver.forMode(SourceMode.OFFICIAL_FIRST),
                AppLogger.noop(),
                4,
                "MCXZ-test");

        Path gameDir = tempDir.resolve(".minecraft");
        ModpackInstaller installer = new ModpackInstaller(engine, AppLogger.noop());
        ModpackInstaller.Outcome outcome = installer.install(
                gameDir,
                archive,
                "MyPack",
                false,
                (dir, mc, loader, loaderVer, verId, mirror, progress, cancelled) -> {
                    try {
                        Path verDir = dir.resolve("versions").resolve(verId);
                        Files.createDirectories(verDir);
                        Files.writeString(verDir.resolve(verId + ".json"), "{\"id\":\"" + verId + "\"}");
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    return new Installer.Outcome(true, dir, List.of(), null, 1);
                },
                null,
                new AtomicBoolean());

        assertTrue(outcome.ok());
        assertEquals("MyPack", outcome.versionId());
        assertEquals(1, outcome.downloadedFiles());
        assertEquals(2, outcome.extractedOverrides());
        assertTrue(Files.isRegularFile(gameDir.resolve("versions/MyPack/mods/sodium.jar")));
        assertEquals("mode=client", Files.readString(gameDir.resolve("versions/MyPack/config/pack.cfg")));
    }

    @Test
    @DisplayName("fails safely when a modpack file cannot be downloaded while keeping verified files for retry")
    void failsSafelyOnBrokenModpackFileAndPreservesCompletedFiles() throws IOException {
        byte[] okBytes = "ok-mod".getBytes(StandardCharsets.UTF_8);
        Path tmp = tempDir.resolve("ok.bin");
        Files.write(tmp, okBytes);
        String sha1 = StagingArea.sha1(tmp);

        String index = """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "name": "PartialPack",
                  "dependencies": {"minecraft": "1.21.4"},
                  "files": [
                    {
                      "path": "mods/ok.jar",
                      "hashes": {"sha1": "%s"},
                      "downloads": ["https://good.invalid/ok.jar"],
                      "fileSize": %d
                    },
                    {
                      "path": "mods/broken.jar",
                      "hashes": {"sha1": "%s"},
                      "downloads": ["https://dead.invalid/broken.jar"],
                      "fileSize": 99
                    }
                  ]
                }
                """.formatted(sha1, okBytes.length, "c".repeat(40));

        Path archive = tempDir.resolve("partial.mrpack");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(archive))) {
            put(zos, "modrinth.index.json", index);
        }

        DownloadEngine engine = new DownloadEngine(
                new DownloadEngine.HttpClientFacade() {
                    @Override
                    public FileDownloader.Outcome fetch(
                            URI url, FileIntegrity integrity, Path tempFile,
                            FileDownloader.ProgressListener progress, AtomicBoolean cancelled) {
                        if ("dead.invalid".equals(url.getHost())) {
                            return FileDownloader.Outcome.failed(new AppError(
                                    ErrorType.NOT_FOUND, "err.download.notFound", List.of("dead.invalid"), "404"));
                        }
                        try {
                            Files.write(tempFile, okBytes);
                            return FileDownloader.Outcome.success(tempFile, okBytes.length, true);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    @Override
                    public int statusOf(URI url) {
                        return 200;
                    }
                },
                DefaultSourceResolver.forMode(SourceMode.OFFICIAL_FIRST),
                AppLogger.noop(),
                2,
                "MCXZ-test");

        Path gameDir = tempDir.resolve(".minecraft");
        ModpackInstaller installer = new ModpackInstaller(engine, AppLogger.noop());
        ModpackInstaller.Outcome outcome = installer.install(
                gameDir, archive, "Partial", false,
                (dir, mc, loader, lv, verId, mirror, p, c) -> new Installer.Outcome(true, dir, List.of(), null, 1),
                null, new AtomicBoolean());

        assertFalse(outcome.ok(), "missing modpack file must never report success");
        assertEquals("err.modpack.downloadIncomplete", outcome.error().messageKey());
        assertEquals(1, outcome.downloadedFiles());
        assertTrue(Files.isRegularFile(gameDir.resolve("versions/Partial/mods/ok.jar")),
                "verified completed file should remain on disk for resume");
        assertEquals(1, outcome.manualDownloads().size());
        assertEquals("https://dead.invalid/broken.jar", outcome.manualDownloads().get(0).webUrl());
    }

    private static void put(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
