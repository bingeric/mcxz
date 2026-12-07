package io.github.mcxz.app.modpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.LoaderId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModpackParsersTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("MrpackParser reads loader, filters server-only files, and counts overrides")
    void parsesModrinthMrpack() throws Exception {
        String sha1 = "a".repeat(40);
        String sha512 = "b".repeat(128);
        String index = """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "versionId": "6.2.1",
                  "name": "Fabulously: Optimized",
                  "summary": "Fast pack",
                  "dependencies": {
                    "minecraft": "1.21.4",
                    "fabric-loader": "0.16.10"
                  },
                  "files": [
                    {
                      "path": "mods/sodium.jar",
                      "hashes": {"sha1": "%s", "sha512": "%s"},
                      "env": {"client": "required", "server": "unsupported"},
                      "downloads": ["https://cdn.modrinth.com/sodium.jar"],
                      "fileSize": 1024
                    },
                    {
                      "path": "mods/server-only.jar",
                      "hashes": {"sha1": "%s"},
                      "env": {"client": "unsupported", "server": "required"},
                      "downloads": ["https://cdn.modrinth.com/server-only.jar"],
                      "fileSize": 512
                    }
                  ]
                }
                """.formatted(sha1, sha512, sha1);

        Path pack = tempDir.resolve("fo.mrpack");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(pack))) {
            put(zos, "modrinth.index.json", index);
            put(zos, "overrides/config/a.toml", "k=v");
            put(zos, "client-overrides/options.txt", "fov:1.0");
        }

        ModpackManifest manifest = ModpackParser.inspect(pack);
        assertEquals(ModpackFormat.MODRINTH_MRPACK, manifest.format());
        assertEquals("1.21.4", manifest.minecraftVersion());
        assertEquals(LoaderId.FABRIC, manifest.loader());
        assertEquals("0.16.10", manifest.loaderVersion());
        assertEquals(1, manifest.files().size(), "server-only mod must be excluded");
        assertEquals("mods/sodium.jar", manifest.files().get(0).relativePath());
        assertEquals(sha512, manifest.files().get(0).integrity().sha512());
        assertEquals(List.of("overrides/", "client-overrides/"), manifest.overridePrefixes());
        assertEquals(2, manifest.overrideFileCount());
        assertEquals("Fabulously- Optimized 6.2.1", manifest.suggestedVersionId());
    }

    @Test
    @DisplayName("MrpackParser rejects unsafe traversal paths inside index")
    void rejectsTraversalPathInMrpack() throws IOException {
        String index = """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "name": "BadPack",
                  "dependencies": {"minecraft": "1.21.4"},
                  "files": [
                    {
                      "path": "../outside.jar",
                      "hashes": {},
                      "downloads": ["https://cdn.modrinth.com/evil.jar"]
                    }
                  ]
                }
                """;
        Path pack = tempDir.resolve("bad.mrpack");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(pack))) {
            put(zos, "modrinth.index.json", index);
        }

        assertThrows(ModpackParser.ModpackException.class, () -> ModpackParser.inspect(pack));
    }

    @Test
    @DisplayName("CurseForgePackParser reads primary loader, overrides, and surfaces manual mod entries")
    void parsesCurseForgeZip() throws Exception {
        String manifestJson = """
                {
                  "name": "All The Mods 10",
                  "version": "2.4.0",
                  "author": "ATMTeam",
                  "overrides": "overrides",
                  "minecraft": {
                    "version": "1.21.1",
                    "modLoaders": [
                      {"id": "neoforge-21.1.90", "primary": true}
                    ]
                  },
                  "files": [
                    {"projectID": 238222, "fileID": 5550001, "required": true},
                    {"projectID": 32274, "fileID": 5550002, "required": true}
                  ]
                }
                """;
        Path pack = tempDir.resolve("atm10.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(pack))) {
            put(zos, "manifest.json", manifestJson);
            put(zos, "overrides/config/common.toml", "ok=true");
        }

        ModpackManifest manifest = ModpackParser.inspect(pack);
        assertEquals(ModpackFormat.CURSEFORGE_ZIP, manifest.format());
        assertEquals("1.21.1", manifest.minecraftVersion());
        assertEquals(LoaderId.NEOFORGE, manifest.loader());
        assertEquals("21.1.90", manifest.loaderVersion());
        assertTrue(manifest.files().isEmpty());
        assertEquals(2, manifest.manualFiles().size());
        assertEquals("https://www.curseforge.com/projects/238222/files/5550001",
                manifest.manualFiles().get(0).webUrl());
        assertEquals(1, manifest.overrideFileCount());
        assertEquals("All The Mods 10 2.4.0", manifest.suggestedVersionId());
    }

    private static void put(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
