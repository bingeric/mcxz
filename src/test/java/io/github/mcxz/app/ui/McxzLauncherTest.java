package io.github.mcxz.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McxzLauncherTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("detectPlatform maps Windows, Linux, and macOS architectures to OpenJFX classifiers")
    void detectsAllSupportedPlatforms() {
        assertEquals("win", McxzLauncher.detectPlatform("Windows 11", "amd64"));
        assertEquals("linux", McxzLauncher.detectPlatform("Linux", "amd64"));
        assertEquals("linux-aarch64", McxzLauncher.detectPlatform("Linux", "aarch64"));
        assertEquals("mac", McxzLauncher.detectPlatform("Mac OS X", "x86_64"));
        assertEquals("mac-aarch64", McxzLauncher.detectPlatform("Mac OS X", "aarch64"));
        assertThrows(UnsupportedOperationException.class,
                () -> McxzLauncher.detectPlatform("Solaris", "sparc"));
    }

    @Test
    @DisplayName("extractUniversalRuntime unpacks only the matching platform's jars and reuses cached files")
    void extractsOnlyCurrentPlatformFromUniversalJar() throws IOException {
        Path universalJar = tempDir.resolve("mcxz-universal.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(universalJar))) {
            putEntry(jos, "META-INF/app/mcxz-core.jar", "core-bytes");
            putEntry(jos, "META-INF/javafx/win/javafx-base-win.jar", "win-base");
            putEntry(jos, "META-INF/javafx/win/javafx-graphics-win.jar", "win-gfx");
            putEntry(jos, "META-INF/javafx/linux/javafx-base-linux.jar", "linux-base");
            putEntry(jos, "META-INF/javafx/mac-aarch64/javafx-base-mac.jar", "mac-base");
        }

        Path cacheRoot = tempDir.resolve("cache");
        List<URL> winUrls = McxzLauncher.extractUniversalRuntime(universalJar, "win", cacheRoot);
        assertEquals(3, winUrls.size());
        assertTrue(winUrls.stream().anyMatch(u -> u.getPath().endsWith("mcxz-core.jar")));
        assertTrue(winUrls.stream().anyMatch(u -> u.getPath().endsWith("javafx-base-win.jar")));
        assertTrue(winUrls.stream().anyMatch(u -> u.getPath().endsWith("javafx-graphics-win.jar")));

        // Second extraction should reuse the same cached directory cleanly.
        List<URL> secondWinUrls = McxzLauncher.extractUniversalRuntime(universalJar, "win", cacheRoot);
        assertEquals(winUrls, secondWinUrls);

        List<URL> macUrls = McxzLauncher.extractUniversalRuntime(universalJar, "mac-aarch64", cacheRoot);
        assertEquals(2, macUrls.size());
        assertTrue(macUrls.stream().anyMatch(u -> u.getPath().endsWith("javafx-base-mac.jar")));
    }

    private static void putEntry(JarOutputStream jos, String name, String content) throws IOException {
        jos.putNextEntry(new JarEntry(name));
        jos.write(content.getBytes(StandardCharsets.UTF_8));
        jos.closeEntry();
    }
}
