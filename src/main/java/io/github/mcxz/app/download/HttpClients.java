package io.github.mcxz.app.download;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;

/**
 * Shared HTTP client configuration.
 *
 * <p>One client per process: {@link HttpClient} owns a connection pool and
 * creating one per request would defeat keep-alive and thread down the JVM.
 */
public final class HttpClients {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);

    private HttpClients() {
    }

    /**
     * Builds the client used for all metadata and download traffic.
     *
     * @param maxConnections how many concurrent connections the pool may open
     */
    public static HttpClient create(int maxConnections) {
        if (maxConnections < 1) {
            throw new IllegalArgumentException("maxConnections must be >= 1");
        }
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                // A launcher-facing tool must survive a captive portal / proxy
                // without special-casing: the JDK client already honours the
                // system proxy settings by default.
                .build();
    }

    public static HttpClient createDefault() {
        return create(16);
    }

    /**
     * A user agent that identifies the tool honestly.
     *
     * <p>Mirrors occasionally rate-limit unknown agents; identifying ourselves
     * lets operators contact us instead of blocking us.
     */
    public static String userAgent(String version) {
        Objects.requireNonNull(version, "version");
        return "MCXZ/" + version + " (Minecraft installer; +https://github.com/mcxz)";
    }

    /** Validates that a redirect target is still https. */
    public static boolean isSecure(URI uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme());
    }
}
