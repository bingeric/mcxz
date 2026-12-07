package io.github.mcxz.app.filesystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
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

class SafeZipExtractorTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("extracts overrides then client-overrides in precedence order")
    void extractsOverridesInOrder() throws IOException {
        Path zipPath = tempDir.resolve("pack.mrpack");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            put(zos, "overrides/config/options.txt", "base-value");
            put(zos, "overrides/mods/local.jar", "jar-bytes");
            put(zos, "client-overrides/config/options.txt", "client-value");
            put(zos, "ignored/readme.txt", "skip-me");
        }

        Path target = tempDir.resolve("out");
        SafeZipExtractor extractor = new SafeZipExtractor();
        SafeZipExtractor.ExtractionSummary summary = extractor.extractPrefixes(
                zipPath, target, List.of("overrides/", "client-overrides/"), new AtomicBoolean(), null);

        assertFalse(summary.cancelled());
        assertEquals(3, summary.filesExtracted());
        assertEquals("client-value", Files.readString(target.resolve("config/options.txt")));
        assertEquals("jar-bytes", Files.readString(target.resolve("mods/local.jar")));
        assertFalse(Files.exists(target.resolve("readme.txt")));
    }

    @Test
    @DisplayName("rejects Zip-Slip path traversal entries")
    void rejectsPathTraversal() throws IOException {
        Path zipPath = tempDir.resolve("evil.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            put(zos, "overrides/../../escaped.txt", "evil");
        }

        Path target = tempDir.resolve("out");
        SafeZipExtractor extractor = new SafeZipExtractor();
        assertThrows(IOException.class, () -> extractor.extractPrefixes(
                zipPath, target, List.of("overrides/"), new AtomicBoolean(), null));
        assertFalse(Files.exists(tempDir.resolve("escaped.txt")));
    }

    @Test
    @DisplayName("rejects archives exceeding uncompressed byte limits")
    void rejectsZipBombLimit() throws IOException {
        Path zipPath = tempDir.resolve("big.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            put(zos, "overrides/big.bin", "x".repeat(2048));
        }

        SafeZipExtractor strict = new SafeZipExtractor(100, 1024, 1024);
        assertThrows(IOException.class, () -> strict.extractPrefixes(
                zipPath, tempDir.resolve("out"), List.of("overrides/"), new AtomicBoolean(), null));
    }

    private static void put(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
