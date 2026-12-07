package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppContext;
import io.github.mcxz.app.download.HttpClients;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.image.Image;

/**
 * Bounded in-memory LRU icon cache for remote community project thumbnails.
 *
 * <p>Loads icons asynchronously on a small daemon pool with a strict 5-second
 * timeout and a 2 MiB size cap. Any network/decode error degrades silently to
 * the caller's letter-badge fallback without blocking the FX thread.
 */
final class IconCache {

    private static final int MAX_CACHED_ICONS = 120;
    private static final int MAX_ICON_BYTES = 2 * 1024 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient client;
    private final ExecutorService pool;
    private final Map<String, Image> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Image> eldest) {
                    return size() > MAX_CACHED_ICONS;
                }
            });
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    IconCache() {
        this.client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.pool = Executors.newFixedThreadPool(3, runnable -> {
            Thread t = new Thread(runnable, "mcxz-icon");
            t.setDaemon(true);
            return t;
        });
    }

    Image getCached(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        return cache.get(url);
    }

    void loadAsync(String url, Consumer<Image> onLoaded) {
        if (url == null || url.isBlank() || failed.contains(url)) {
            return;
        }
        Image existing = cache.get(url);
        if (existing != null) {
            onLoaded.accept(existing);
            return;
        }
        if (!inFlight.add(url)) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(url);
            if (!HttpClients.isSecure(uri)) {
                failed.add(url);
                inFlight.remove(url);
                return;
            }
        } catch (IllegalArgumentException e) {
            failed.add(url);
            inFlight.remove(url);
            return;
        }

        pool.submit(() -> {
            try {
                HttpRequest req = HttpRequest.newBuilder(uri)
                        .timeout(TIMEOUT)
                        .header("User-Agent", AppContext.USER_AGENT)
                        .GET()
                        .build();
                HttpResponse<InputStream> resp =
                        client.send(req, HttpResponse.BodyHandlers.ofInputStream());
                byte[] bytes;
                try (InputStream in = resp.body()) {
                    if (resp.statusCode() != 200) {
                        failed.add(url);
                        return;
                    }
                    bytes = in.readNBytes(MAX_ICON_BYTES + 1);
                }
                if (bytes.length == 0 || bytes.length > MAX_ICON_BYTES) {
                    failed.add(url);
                    return;
                }
                Image img = new Image(new ByteArrayInputStream(bytes), 44, 44, true, true);
                if (img.isError()) {
                    failed.add(url);
                    return;
                }
                cache.put(url, img);
                Platform.runLater(() -> onLoaded.accept(img));
            } catch (IOException | InterruptedException | RuntimeException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                failed.add(url);
            } finally {
                inFlight.remove(url);
            }
        });
    }

    void shutdown() {
        pool.shutdownNow();
    }
}
