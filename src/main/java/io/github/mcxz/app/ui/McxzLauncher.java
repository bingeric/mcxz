package io.github.mcxz.app.ui;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Pure-JDK entry point for MCXZ.
 *
 * <h2>Why this class has zero JavaFX imports</h2>
 *
 * <ol>
 *   <li>When JavaFX is on the unnamed classpath, launching a class that directly
 *       extends {@code javafx.application.Application} fails with "JavaFX runtime
 *       components are missing".</li>
 *   <li>In the universal cross-platform {@code mcxz.jar}, JavaFX artifacts for
 *       Windows, Linux (x64 &amp; ARM64), and macOS (Intel &amp; Apple Silicon)
 *       are bundled separately under {@code META-INF/javafx/<platform>/} alongside
 *       {@code META-INF/app/mcxz-core.jar}. This prevents identical native library
 *       filenames (such as {@code libglass.dylib} across macOS architectures) from
 *       overwriting each other. At startup, this launcher detects the host OS/CPU,
 *       extracts only the matching platform's jars to a local cache directory, and
 *       launches {@link McxzApplication} in a clean {@link URLClassLoader}.</li>
 * </ol>
 */
public final class McxzLauncher {

    private static final String APP_CLASS = "io.github.mcxz.app.ui.McxzApplication";
    private static final String CORE_JAR_ENTRY = "META-INF/app/mcxz-core.jar";
    private static final String JAVAFX_PREFIX = "META-INF/javafx/";

    private McxzLauncher() {
    }

    public static void main(String[] args) throws Exception {
        boolean verifyOnly = hasFlag(args, "--verify-runtime");
        String platform = detectPlatform(
                System.getProperty("os.name", ""),
                System.getProperty("os.arch", ""));

        if (isJavaFxAvailable(McxzLauncher.class.getClassLoader())) {
            if (verifyOnly) {
                Class.forName(APP_CLASS);
                System.out.println("MCXZ runtime verified (classpath JavaFX, platform=" + platform + ")");
                return;
            }
            invokeLaunchApp(McxzLauncher.class.getClassLoader(), args);
            return;
        }

        Path selfJar = locateSelfJar();
        if (selfJar == null || !Files.isRegularFile(selfJar)) {
            throw new IllegalStateException(
                    "JavaFX runtime is not on the classpath and MCXZ is not running from a universal JAR.");
        }

        List<URL> runtimeUrls = extractUniversalRuntime(
                selfJar, platform, resolveWritableCacheRoot(selfJar));
        URLClassLoader loader = new URLClassLoader(
                runtimeUrls.toArray(URL[]::new),
                ClassLoader.getPlatformClassLoader());
        Thread.currentThread().setContextClassLoader(loader);

        if (verifyOnly) {
            Class.forName("javafx.application.Application", false, loader);
            Class.forName(APP_CLASS, false, loader);
            System.out.println("MCXZ universal runtime verified (platform=" + platform
                    + ", jars=" + runtimeUrls.size() + ")");
            loader.close();
            return;
        }

        invokeLaunchApp(loader, args);
    }

    private static boolean hasFlag(String[] args, String flag) {
        if (args == null) {
            return false;
        }
        for (String arg : args) {
            if (flag.equals(arg)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isJavaFxAvailable(ClassLoader loader) {
        try {
            Class.forName("javafx.application.Application", false, loader);
            Class.forName(APP_CLASS, false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static void invokeLaunchApp(ClassLoader loader, String[] args) throws Exception {
        try {
            Class<?> appClass = Class.forName(APP_CLASS, true, loader);
            Method method = appClass.getMethod("launchApp", String[].class);
            method.invoke(null, (Object) (args == null ? new String[0] : args));
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw e;
        }
    }

    /**
     * Maps {@code os.name} and {@code os.arch} to OpenJFX's platform classifier.
     */
    static String detectPlatform(String osName, String osArch) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        String arch = osArch == null ? "" : osArch.toLowerCase(Locale.ROOT);
        boolean aarch64 = arch.contains("aarch64") || arch.contains("arm64");
        if (os.contains("win")) {
            return "win";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return aarch64 ? "mac-aarch64" : "mac";
        }
        if (os.contains("linux") || os.contains("nix") || os.contains("nux")) {
            return aarch64 ? "linux-aarch64" : "linux";
        }
        throw new UnsupportedOperationException(
                "Unsupported operating system for JavaFX: " + osName + " (" + osArch + ")");
    }

    /**
     * Extracts {@code META-INF/app/mcxz-core.jar} and {@code META-INF/javafx/<platform>/*.jar}
     * from {@code universalJar} into a versioned subdirectory under {@code cacheRoot}.
     */
    static List<URL> extractUniversalRuntime(Path universalJar, String platform, Path cacheRoot)
            throws IOException {
        long size = Files.size(universalJar);
        long mtime = Files.getLastModifiedTime(universalJar).toMillis();
        String fingerprint = platform + "-" + Long.toHexString(size) + "-" + Long.toHexString(mtime);
        Path targetDir = cacheRoot.resolve(fingerprint);
        Files.createDirectories(targetDir);

        String platformPrefix = JAVAFX_PREFIX + platform + "/";
        List<URL> urls = new ArrayList<>();
        boolean foundCore = false;
        int javafxCount = 0;

        try (JarFile jar = new JarFile(universalJar.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                boolean isCore = CORE_JAR_ENTRY.equals(name);
                boolean isFx = name.startsWith(platformPrefix) && name.endsWith(".jar");
                if (!isCore && !isFx) {
                    continue;
                }
                String fileName = name.substring(name.lastIndexOf('/') + 1);
                if (fileName.isBlank() || fileName.contains("..")) {
                    continue;
                }
                Path out = targetDir.resolve(fileName);
                extractIfNeeded(jar, entry, out);
                urls.add(out.toUri().toURL());
                if (isCore) {
                    foundCore = true;
                } else {
                    javafxCount++;
                }
            }
        }

        if (!foundCore || javafxCount == 0) {
            throw new IllegalStateException(
                    "Universal JAR " + universalJar.getFileName()
                            + " does not bundle runtime artifacts for platform '" + platform
                            + "' (foundCore=" + foundCore + ", javafxJars=" + javafxCount + ").");
        }
        return List.copyOf(urls);
    }

    private static void extractIfNeeded(JarFile jar, JarEntry entry, Path out) throws IOException {
        long expectedSize = entry.getSize();
        if (Files.isRegularFile(out) && expectedSize >= 0 && Files.size(out) == expectedSize) {
            return;
        }
        Path tmp = Files.createTempFile(out.getParent(), out.getFileName().toString() + ".", ".tmp");
        try (InputStream in = jar.getInputStream(entry)) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static Path locateSelfJar() {
        try {
            var codeSource = McxzLauncher.class.getProtectionDomain().getCodeSource();
            if (codeSource == null || codeSource.getLocation() == null) {
                return null;
            }
            URI uri = codeSource.getLocation().toURI();
            return Path.of(uri).toAbsolutePath().normalize();
        } catch (URISyntaxException | IllegalArgumentException e) {
            return null;
        }
    }

    private static Path resolveWritableCacheRoot(Path selfJar) {
        String override = System.getProperty("mcxz.runtime.dir");
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim()).toAbsolutePath().normalize();
        }
        List<Path> candidates = new ArrayList<>();
        candidates.add(runtimeCacheRoot());
        String tmp = System.getProperty("java.io.tmpdir");
        if (tmp != null && !tmp.isBlank()) {
            candidates.add(Path.of(tmp, "mcxz-runtime").toAbsolutePath().normalize());
        }
        if (selfJar != null && selfJar.getParent() != null) {
            candidates.add(selfJar.getParent().resolve("MCXZ-runtime").toAbsolutePath().normalize());
        }
        for (Path candidate : candidates) {
            if (isWritableDirectory(candidate)) {
                return candidate;
            }
        }
        return candidates.get(0);
    }

    private static boolean isWritableDirectory(Path dir) {
        try {
            Files.createDirectories(dir);
            Path probe = Files.createTempFile(dir, ".mcxz-probe-", ".tmp");
            Files.deleteIfExists(probe);
            return true;
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static Path runtimeCacheRoot() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", "");
        if (os.contains("win")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.isBlank()) {
                return Path.of(localAppData, "MCXZ", "runtime").toAbsolutePath().normalize();
            }
            return Path.of(home, "AppData", "Local", "MCXZ", "runtime").toAbsolutePath().normalize();
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return Path.of(home, "Library", "Caches", "MCXZ", "runtime").toAbsolutePath().normalize();
        }
        String xdgCache = System.getenv("XDG_CACHE_HOME");
        if (xdgCache != null && !xdgCache.isBlank()) {
            return Path.of(xdgCache, "mcxz", "runtime").toAbsolutePath().normalize();
        }
        return Path.of(home, ".cache", "mcxz", "runtime").toAbsolutePath().normalize();
    }

    /** Where the default game directory is guessed from, for the first launch. */
    public static Path defaultGameDirectory() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home");
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            if (appData != null && !appData.isBlank()) {
                return Path.of(appData, ".minecraft").toAbsolutePath().normalize();
            }
            if (home != null && !home.isBlank()) {
                return Path.of(home, "AppData", "Roaming", ".minecraft").toAbsolutePath().normalize();
            }
        } else if (os.contains("mac") || os.contains("darwin")) {
            if (home != null && !home.isBlank()) {
                return Path.of(home, "Library", "Application Support", "minecraft")
                        .toAbsolutePath().normalize();
            }
        }
        if (home == null || home.isBlank()) {
            return Path.of(".minecraft").toAbsolutePath().normalize();
        }
        return Path.of(home, ".minecraft").toAbsolutePath().normalize();
    }
}
