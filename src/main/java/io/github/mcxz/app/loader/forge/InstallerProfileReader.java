package io.github.mcxz.app.loader.forge;

import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;

/**
 * Reads {@code version.json} and {@code install_profile.json} out of a Forge or
 * NeoForge installer jar.
 *
 * <h2>Why this cannot go through {@code MetadataFetcher}</h2>
 *
 * <p>{@code MetadataFetcher} is a text interface ({@code String fetch(URI)}) with a
 * 32 MB body cap, and the download layer only ever streams into a file. Both JSON
 * documents, however, live <em>inside</em> a 4–7 MB binary jar and are published
 * nowhere else — measured: {@code forge-1.20.1-47.4.0-install_profile.json},
 * {@code -version.json}, {@code -profile.json} and the NeoForge equivalents all
 * return HTTP 404 on the Maven mirror, while
 * {@code forge-1.20.1-47.4.0-installer.jar.sha1} returns 200. So the jar has to be
 * read as bytes by the provider; {@link BinaryFetcher} is that capability.
 *
 * <p>The jar is read into memory and discarded, so nothing here touches the disk:
 * the game directory only ever receives the files the plan lists.
 */
public final class InstallerProfileReader {

    /** Entry name of the launch profile inside the jar. */
    public static final String VERSION_JSON_ENTRY = "version.json";

    /** Entry name of the installation recipe inside the jar. */
    public static final String INSTALL_PROFILE_ENTRY = "install_profile.json";

    /** Refuse to buffer anything larger than this; the real jars are 3.5–7.5 MB. */
    public static final long MAX_INSTALLER_BYTES = 32L * 1024 * 1024;

    private InstallerProfileReader() {
    }

    /**
     * Reads both documents from an installer jar already on disk.
     *
     * @param installerJar path to the jar
     * @throws IOException when the jar cannot be read or lacks either document
     */
    public static InstallerProfile read(Path installerJar) throws IOException {
        Objects.requireNonNull(installerJar, "installerJar");
        Map<String, String> entries = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(installerJar.toFile(), true)) {
            for (String name : new String[] {VERSION_JSON_ENTRY, INSTALL_PROFILE_ENTRY}) {
                JarEntry entry = jar.getJarEntry(name);
                if (entry == null) {
                    throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.jarMissingEntry", name, installerJar.getFileName()));
                }
                try (InputStream in = jar.getInputStream(entry)) {
                    entries.put(name, readUtf8(in, name));
                }
            }
        }
        return build(entries);
    }

    /**
     * Reads both documents from an in-memory installer jar.
     *
     * @param installerJar the raw jar bytes
     * @throws IOException when the bytes are not a jar or lack either document
     */
    public static InstallerProfile read(byte[] installerJar) throws IOException {
        Objects.requireNonNull(installerJar, "installerJar");
        if (installerJar.length == 0) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.jarEmpty"));
        }
        if (installerJar.length > MAX_INSTALLER_BYTES) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.jarTooLarge", installerJar.length));
        }
        Map<String, String> entries = new LinkedHashMap<>();
        try (JarInputStream jar = new JarInputStream(new ByteArrayInputStream(installerJar))) {
            JarEntry entry;
            while ((entry = jar.getNextJarEntry()) != null) {
                String name = entry.getName();
                if (VERSION_JSON_ENTRY.equals(name) || INSTALL_PROFILE_ENTRY.equals(name)) {
                    entries.put(name, readUtf8(jar, name));
                }
                if (entries.size() == 2) {
                    // Both documents sit at the root; nothing after them is needed.
                    break;
                }
            }
        }
        return build(entries);
    }

    /**
     * Reads a single entry out of an installer jar already on disk.
     *
     * @param installerJar path to the jar
     * @param entryName entry name, with or without a leading {@code /}
     * @return the entry text
     * @throws IOException when the jar or the entry cannot be read
     */
    public static String readEntry(Path installerJar, String entryName) throws IOException {
        Objects.requireNonNull(installerJar, "installerJar");
        String name = normalizeEntry(entryName);
        try (JarFile jar = new JarFile(installerJar.toFile(), true)) {
            JarEntry entry = jar.getJarEntry(name);
            if (entry == null) {
                throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.jarMissingEntry", name, installerJar.getFileName()));
            }
            try (InputStream in = jar.getInputStream(entry)) {
                return readUtf8(in, name);
            }
        }
    }

    /**
     * Reads a single entry out of an in-memory installer jar.
     *
     * @param installerJar the raw jar bytes
     * @param entryName entry name, with or without a leading {@code /}
     * @param maxBytes refuse to buffer more than this
     * @return the entry bytes
     * @throws IOException when the jar or the entry cannot be read
     */
    public static byte[] readEntry(byte[] installerJar, String entryName, long maxBytes) throws IOException {
        Objects.requireNonNull(installerJar, "installerJar");
        String name = normalizeEntry(entryName);
        try (JarInputStream jar = new JarInputStream(new ByteArrayInputStream(installerJar))) {
            JarEntry entry;
            while ((entry = jar.getNextJarEntry()) != null) {
                if (name.equals(entry.getName())) {
                    return readLimited(jar, name, maxBytes);
                }
            }
        }
        throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.jarMissingEntry", name, "installer jar"));
    }

    private static InstallerProfile build(Map<String, String> entries) throws IOException {
        String versionJson = entries.get(VERSION_JSON_ENTRY);
        String installProfile = entries.get(INSTALL_PROFILE_ENTRY);
        if (versionJson == null || installProfile == null) {
            String missing = versionJson == null ? VERSION_JSON_ENTRY : INSTALL_PROFILE_ENTRY;
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.jarMissingEntry", missing, "installer jar"));
        }
        try {
            return InstallerProfile.parse(installProfile, versionJson);
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.metadataUnparsable", String.valueOf(e.getMessage())), e);
        }
    }

    private static String normalizeEntry(String entryName) {
        String name = entryName == null ? "" : entryName.trim();
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        return name;
    }

    private static String readUtf8(InputStream in, String what) throws IOException {
        return new String(readLimited(in, what, MAX_INSTALLER_BYTES), StandardCharsets.UTF_8);
    }

    private static byte[] readLimited(InputStream in, String what, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) >= 0) {
            total += read;
            if (total > maxBytes) {
                throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.entryTooLarge", what, maxBytes));
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /**
     * Fetches a binary document by its Maven path.
     *
     * <p>Deliberately separate from {@link io.github.mcxz.app.loader.MetadataFetcher},
     * which is text-only. Implementations are expected to be stateless and
     * thread-safe.
     */
    @FunctionalInterface
    public interface BinaryFetcher {

        /**
         * @param source candidate Maven roots; the implementation tries them in
         *     order, so the provider still never names a mirror itself
         * @param relativePath path below the Maven root
         * @return the body, never {@code null}
         * @throws IOException when every candidate failed
         */
        byte[] fetch(io.github.mcxz.app.loader.LoaderMetaSource source, String relativePath)
                throws IOException;
    }

    /**
     * The fetcher used when a caller does not supply one: plain {@code java.net.http}
     * over HTTPS, with a bounded body and no redirects to other schemes.
     *
     * <p>The candidate roots come from the injected
     * {@link io.github.mcxz.app.loader.LoaderMetaSource}, so this class holds no
     * mirror knowledge of its own.
     *
     * @param userAgent UA header value
     * @param connectTimeout per-candidate connect timeout
     * @return a reusable fetcher
     */
    public static BinaryFetcher defaultBinaryFetcher(String userAgent, Duration connectTimeout) {
        Objects.requireNonNull(userAgent, "userAgent");
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        Duration requestTimeout = connectTimeout.multipliedBy(4);
        return (source, relativePath) -> {
            if (source == null) {
                throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.noMavenSource"));
            }
            java.util.List<URI> endpoints = source.endpoints(relativePath);
            if (endpoints.isEmpty()) {
                throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.noMavenSource"));
            }
            IOException last = null;
            for (URI endpoint : endpoints) {
                if (endpoint == null || !"https".equalsIgnoreCase(endpoint.getScheme())) {
                    last = new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.mavenSourceNotSecure", endpoint));
                    continue;
                }
                try {
                    HttpRequest request = HttpRequest.newBuilder(endpoint)
                            .timeout(requestTimeout)
                            .header("User-Agent", userAgent)
                            .GET()
                            .build();
                    HttpResponse<byte[]> response =
                            client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                    int status = response.statusCode();
                    if (status == 200) {
                        byte[] body = response.body();
                        if (body == null || body.length == 0) {
                            last = new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.downloadEmpty", endpoint.getHost()));
                            continue;
                        }
                        if (body.length > MAX_INSTALLER_BYTES) {
                            last = new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.downloadTooLarge", endpoint.getHost()));
                            continue;
                        }
                        return body;
                    }
                    last = new IOException("HTTP " + status + ": " + endpoint.getHost());
                } catch (IOException e) {
                    last = e;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.installer.downloadInterrupted", relativePath), e);
                }
            }
            throw new IOException(
                    io.github.mcxz.app.i18n.Messages.english("err.installer.downloadFailed", relativePath) + ": "
                            + (last == null
                                    ? io.github.mcxz.app.i18n.Messages.english("err.installer.allSourcesFailed")
                                    : last.getMessage()),
                    last);
        };
    }
}
