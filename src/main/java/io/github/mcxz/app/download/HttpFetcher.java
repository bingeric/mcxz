package io.github.mcxz.app.download;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * Fetches small textual resources: the version manifest, version JSONs, loader
 * metadata. Payload downloads go through {@link DownloadEngine} instead.
 *
 * <p>All reads are bounded by a body-size cap and by a stall watchdog. A metadata
 * endpoint that suddenly returns a 2 GB stream must not be allowed to exhaust the
 * heap of a desktop app, and a host that accepts the connection and then goes
 * silent must not be allowed to hang the install forever — see
 * {@link StreamWatchdog} for why the per-request timeout cannot do that job.
 */
public final class HttpFetcher {

    /** No metadata document in Minecraft's ecosystem is anywhere near this big. */
    private static final long MAX_BODY_BYTES = 32L * 1024 * 1024;

    /**
     * A loader installer jar is the largest object this class will ever pull into
     * memory: Forge and NeoForge ship their install profile inside it, around 7 MB
     * each. The cap is deliberately close to the real size so a mirror that starts
     * streaming something huge is cut off rather than allowed to exhaust the heap.
     */
    private static final long MAX_INSTALLER_BYTES = 64L * 1024 * 1024;

    private final HttpClient client;
    private final Duration requestTimeout;
    private final String userAgent;
    private final Duration stallTimeout;

    public HttpFetcher(HttpClient client, Duration requestTimeout, String userAgent) {
        this(client, requestTimeout, userAgent, StreamWatchdog.STALL_TIMEOUT);
    }

    /**
     * @param stallTimeout how long a silent peer is tolerated; tests pass a short
     *     value so the watchdog path can be exercised without a 45 second wait
     */
    HttpFetcher(HttpClient client, Duration requestTimeout, String userAgent, Duration stallTimeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
        this.stallTimeout = Objects.requireNonNull(stallTimeout, "stallTimeout");
    }

    public static HttpFetcher create(String userAgent) {
        return new HttpFetcher(HttpClients.createDefault(), Duration.ofSeconds(30), userAgent);
    }

    /**
     * Result of a fetch: either text or a typed error, never both.
     *
     * @param text the body, or {@code null} on failure
     * @param error the failure, or {@code null} on success
     * @param status the HTTP status, or -1 when the request never completed
     */
    public record FetchResult(String text, AppError error, int status, URI finalUri) {
        public boolean ok() {
            return error == null;
        }

        public static FetchResult of(String text, int status, URI finalUri) {
            return new FetchResult(text, null, status, finalUri);
        }

        public static FetchResult failed(AppError error, int status) {
            return new FetchResult(null, error, status, null);
        }
    }

    /**
     * Fetches {@code uri} as UTF-8 text.
     *
     * <p>Never throws for network conditions; the caller decides whether to try
     * the next source. Programming errors (bad URI) also come back as errors so
     * a single bad URL cannot abort a whole install.
     */
    public FetchResult fetchText(URI uri) {
        Objects.requireNonNull(uri, "uri");
        if (!HttpClients.isSecure(uri)) {
            // Mirrors are https-only; a plain-http URL means a bug upstream and
            // must be refused rather than downgraded.
            return FetchResult.failed(notSecure(uri), -1);
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json, text/plain, */*")
                .GET()
                .build();
        BytesResult result = readBounded(request, uri, MAX_BODY_BYTES);
        if (!result.ok()) {
            return FetchResult.failed(result.error(), result.status());
        }
        return FetchResult.of(new String(result.body(), StandardCharsets.UTF_8),
                result.status(), result.finalUri());
    }

    /**
     * Fetches {@code uri} into memory as bytes.
     *
     * <p>This exists for loader installers that carry their own metadata: Forge and
     * NeoForge publish {@code install_profile.json} and {@code version.json} only
     * inside the jar, with no text endpoint beside it. Reading the jar is reading
     * metadata, not downloading a payload — the payload still goes through
     * {@link DownloadEngine} so it lands verified on disk.
     *
     * <p>Never throws for network conditions; inspect {@link BytesResult#ok()}.
     */
    public BytesResult fetchBytes(URI uri) {
        Objects.requireNonNull(uri, "uri");
        if (!HttpClients.isSecure(uri)) {
            return BytesResult.failed(notSecure(uri), -1);
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("User-Agent", userAgent)
                .header("Accept", "application/java-archive, application/octet-stream, */*")
                .GET()
                .build();
        return readBounded(request, uri, MAX_INSTALLER_BYTES);
    }

    /**
     * Sends the request and reads the body with both a size cap and a stall
     * watchdog.
     *
     * <p>The body is consumed as a stream rather than with
     * {@code BodyHandlers.ofByteArray()} precisely so the watchdog can intervene:
     * the byte-array handler gives no handle on the transfer while it is stuck, and
     * a stalled peer would hold the calling thread forever. Measured against
     * {@code maven.minecraftforge.net}, a request that declared a 30 second timeout
     * was still blocked after three minutes because the body had stalled.
     */
    private BytesResult readBounded(HttpRequest request, URI uri, long maxBytes) {
        HttpResponse<InputStream> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.http.HttpConnectTimeoutException e) {
            return BytesResult.failed(new AppError(
                    ErrorType.TIMEOUT,
                    "err.http.connectTimeout",
                    java.util.List.of(String.valueOf(uri.getHost())),
                    "connect timeout", e), -1);
        } catch (java.net.http.HttpTimeoutException e) {
            return BytesResult.failed(new AppError(
                    ErrorType.TIMEOUT,
                    "err.http.readTimeout",
                    java.util.List.of(String.valueOf(uri.getHost())),
                    "request timeout", e), -1);
        } catch (java.net.ConnectException e) {
            return BytesResult.failed(new AppError(
                    ErrorType.NETWORK_UNREACHABLE,
                    "err.http.unreachable",
                    java.util.List.of(String.valueOf(uri.getHost())),
                    "connect refused/unreachable", e), -1);
        } catch (java.io.IOException e) {
            // Also covers SSLHandshakeException, UnknownHostException, etc.
            return BytesResult.failed(AppError.of(
                    ErrorType.NETWORK_UNREACHABLE,
                    "err.http.failed",
                    e, uri.getHost()), -1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return BytesResult.failed(new AppError(
                    ErrorType.CANCELLED,
                    "err.interrupted",
                    "interrupted during fetch", e), -1);
        }

        int status = response.statusCode();
        URI finalUri = response.uri();
        StreamWatchdog watchdog = null;
        try (InputStream body = response.body()) {
            if (status != 200) {
                // The body of an error response is not worth reading, and we do
                // not need a stall watchdog thread when we are not streaming it.
                return BytesResult.failed(errorForStatus(status, uri), status);
            }
            watchdog = new StreamWatchdog(body, stallTimeout);
            ReadOutcome outcome = readAll(body, watchdog, maxBytes);
            if (outcome.bytes() == null) {
                return BytesResult.failed(watchdog.stalled()
                        ? new AppError(ErrorType.TIMEOUT,
                                "err.http.stalled",
                                java.util.List.of(String.valueOf(uri.getHost())),
                                watchdog.describe(outcome.total()))
                        : new AppError(ErrorType.HTTP_ERROR,
                                "err.http.tooLarge",
                                "body exceeds " + maxBytes + " bytes from " + uri.getHost()),
                        status);
            }
            return BytesResult.of(outcome.bytes(), status, finalUri);
        } catch (IOException e) {
            // The watchdog unblocks a stuck read by closing the stream, which
            // surfaces here as an IOException. Without this check a stall would be
            // misreported as a plain network failure and never retried against the
            // next mirror.
            if (watchdog != null && watchdog.stalled()) {
                return BytesResult.failed(new AppError(ErrorType.TIMEOUT,
                        "err.http.stalled",
                        java.util.List.of(String.valueOf(uri.getHost())),
                        watchdog.describe(0), e), status);
            }
            return BytesResult.failed(AppError.of(
                    ErrorType.NETWORK_UNREACHABLE,
                    "err.http.readFailed",
                    e, uri.getHost()), -1);
        } finally {
            if (watchdog != null) {
                watchdog.close();
            }
        }
    }

    /**
     * Bytes read so far, or {@code null} when the cap was exceeded or the peer
     * stalled.
     */
    private record ReadOutcome(byte[] bytes, long total) {}

    /**
     * Reads at most {@code maxBytes}; returns a null byte array when the cap is
     * exceeded or the peer stalls. The byte count is reported either way so the
     * error message can say how far the transfer got.
     */
    private static ReadOutcome readAll(InputStream body, StreamWatchdog watchdog, long maxBytes)
            throws IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream(64 * 1024);
        byte[] chunk = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = body.read(chunk)) >= 0) {
            total += read;
            if (total > maxBytes) {
                return new ReadOutcome(null, total);
            }
            watchdog.touch();
            buffer.write(chunk, 0, read);
        }
        return new ReadOutcome(buffer.toByteArray(), total);
    }

    /**
     * Result of a binary fetch.
     *
     * @param body the bytes, or {@code null} on failure
     * @param error the failure, or {@code null} on success
     * @param status the HTTP status, or -1 when the request never completed
     * @param finalUri the URI actually read, after redirects
     */
    public record BytesResult(byte[] body, AppError error, int status, URI finalUri) {

        public boolean ok() {
            return error == null && body != null;
        }

        public static BytesResult of(byte[] body, int status, URI finalUri) {
            return new BytesResult(body, null, status, finalUri);
        }

        public static BytesResult failed(AppError error, int status) {
            return new BytesResult(null, error, status, null);
        }
    }

    private static AppError notSecure(URI uri) {
        return new AppError(
                ErrorType.INTERNAL_ERROR,
                "err.http.notSecure",
                "non-https URI: " + uri.getHost());
    }

    private static AppError errorForStatus(int status, URI uri) {
        if (status == 404) {
            return new AppError(
                    ErrorType.NOT_FOUND,
                    "err.http.notFound",
                    java.util.List.of(String.valueOf(uri.getHost())),
                    "HTTP 404 for " + uri.getPath());
        }
        if (status == 401 || status == 403) {
            return new AppError(
                    ErrorType.HTTP_ERROR,
                    "err.http.forbidden",
                    java.util.List.of(status),
                    "HTTP " + status + " for " + uri.getHost(), null);
        }
        if (status == 429) {
            return new AppError(
                    ErrorType.HTTP_ERROR,
                    "err.http.tooManyRequests",
                    "HTTP 429 from " + uri.getHost(), null);
        }
        if (status >= 500) {
            return new AppError(
                    ErrorType.HTTP_ERROR,
                    "err.http.serverError",
                    java.util.List.of(status),
                    "HTTP " + status + " from " + uri.getHost(), null);
        }
        return new AppError(
                ErrorType.HTTP_ERROR,
                "err.http.unexpectedStatus",
                java.util.List.of(status),
                "HTTP " + status + " for " + uri.getPath(), null);
    }

    /** Fetches and reports only whether the resource exists. */
    public int statusOf(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("User-Agent", userAgent)
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    public int maxBodyBytes() {
        return (int) Math.min(Integer.MAX_VALUE, MAX_BODY_BYTES);
    }
}
