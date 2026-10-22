package io.github.mcxz.app.download;

import io.github.mcxz.app.domain.ErrorType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link HttpFetcher}.
 *
 * <p>The seam is a hand-written {@link HttpClient} subclass, so no socket is ever
 * opened. Two behaviours matter most and are both regressions of real failures:
 * a peer that stops sending must not hang the caller forever, and a body that is
 * far larger than any legitimate document must be refused instead of buffered.
 */
class HttpFetcherTest {

    private static final URI HTTPS = URI.create("https://example.invalid/mc/game/version.json");

    private static final String JSON = "{\"id\":\"1.20.1\"}";

    @Test
    @DisplayName("a 200 response is decoded as UTF-8 text")
    void fetchTextReturnsBody() {
        HttpFetcher fetcher = fetcher(FakeClient.ok(JSON.getBytes(StandardCharsets.UTF_8)));

        HttpFetcher.FetchResult result = fetcher.fetchText(HTTPS);

        assertAll(
                () -> assertTrue(result.ok(), "a 200 with a small body must succeed"),
                () -> assertEquals(JSON, result.text(), "the body must be returned verbatim"),
                () -> assertEquals(200, result.status()),
                () -> assertNull(result.error(), "success carries no error"));
    }

    @Test
    @DisplayName("non-https sources are refused without touching the network")
    void plainHttpIsRefused() {
        FakeClient client = FakeClient.ok(JSON.getBytes(StandardCharsets.UTF_8));
        HttpFetcher fetcher = fetcher(client);

        HttpFetcher.FetchResult result =
                fetcher.fetchText(URI.create("http://example.invalid/version.json"));

        assertAll(
                () -> assertFalse(result.ok(), "plain http must never be used as a silent downgrade"),
                () -> assertEquals(ErrorType.INTERNAL_ERROR, result.error().type(),
                        "a non-https URI is an upstream bug, not a network condition"),
                () -> assertEquals(0, client.requestCount(),
                        "the request must not even be attempted"));
    }

    @Test
    @DisplayName("404 becomes a non-retryable NOT_FOUND so the caller can try another source")
    void notFoundIsDeterministic() {
        HttpFetcher fetcher = fetcher(FakeClient.status(404));

        HttpFetcher.FetchResult result = fetcher.fetchText(HTTPS);

        assertAll(
                () -> assertFalse(result.ok()),
                () -> assertEquals(ErrorType.NOT_FOUND, result.error().type()),
                () -> assertFalse(result.error().isRetryable(),
                        "retrying the same 404 is pointless; the caller must switch sources"),
                () -> assertEquals(404, result.status()));
    }

    @Test
    @DisplayName("5xx becomes a retryable HTTP_ERROR")
    void serverErrorIsRetryable() {
        HttpFetcher fetcher = fetcher(FakeClient.status(503));

        HttpFetcher.FetchResult result = fetcher.fetchText(HTTPS);

        assertAll(
                () -> assertEquals(ErrorType.HTTP_ERROR, result.error().type()),
                () -> assertTrue(result.error().isRetryable(),
                        "a transient server error is worth another attempt"));
    }

    @Test
    @DisplayName("fetchBytes returns the raw bytes of an installer jar")
    void fetchBytesReturnsRawBody() {
        byte[] jar = {(byte) 0x50, (byte) 0x4b, 0x03, 0x04, 0x00, (byte) 0xff};
        HttpFetcher fetcher = fetcher(FakeClient.ok(jar));

        HttpFetcher.BytesResult result = fetcher.fetchBytes(HTTPS);

        assertAll(
                () -> assertTrue(result.ok()),
                () -> assertArrayEquals(jar, result.body(),
                        "binary content must survive intact; a UTF-8 round trip would corrupt it"));
    }

    @Test
    @DisplayName("a body beyond the size cap is refused rather than buffered")
    void oversizedBodyIsRefused() {
        // Generates bytes on demand: allocating the whole body would defeat the
        // purpose of the test.
        HttpFetcher fetcher = fetcher(FakeClient.okStream(new EndlessStream()));

        HttpFetcher.FetchResult result = fetcher.fetchText(HTTPS);

        assertAll(
                () -> assertFalse(result.ok(), "an endless body must not be swallowed"),
                () -> assertEquals(ErrorType.HTTP_ERROR, result.error().type()),
                () -> assertTrue(result.error().detail().contains("exceeds"),
                        "the detail must explain that the size cap was hit, got: "
                                + result.error().detail()));
    }

    @Test
    @DisplayName("a peer that stops sending is abandoned as a retryable TIMEOUT")
    void stalledBodyIsAbandoned() {
        // The watchdog is given 150ms instead of the production 45s so the test is
        // quick while exercising exactly the same code path.
        HttpFetcher fetcher = new HttpFetcher(
                FakeClient.okStream(new StallingStream()),
                Duration.ofSeconds(5),
                "MCXZ/test",
                Duration.ofMillis(150));

        long start = System.nanoTime();
        HttpFetcher.FetchResult result = fetcher.fetchText(HTTPS);
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertAll(
                () -> assertFalse(result.ok(), "a stalled transfer must never be reported as success"),
                () -> assertEquals(ErrorType.TIMEOUT, result.error().type(),
                        "a stall must map to TIMEOUT so the download layer retries another source"),
                () -> assertTrue(result.error().isRetryable(), "a stall is transient"),
                () -> assertTrue(elapsedMillis < 10_000,
                        "the watchdog must unblock the read, took " + elapsedMillis + "ms"),
                () -> assertNotNull(result.error().cause(),
                        "the cancelled read should be preserved for diagnostics"));
    }

    @Test
    @DisplayName("statusOf reports -1 instead of throwing when the host fails")
    void statusOfSwallowsTransportFailures() {
        HttpFetcher fetcher = fetcher(FakeClient.failing());

        assertEquals(-1, fetcher.statusOf(HTTPS),
                "a probe must return a sentinel, not explode into the caller");
    }

    // ------------------------------------------------------------------
    // Helpers.
    // ------------------------------------------------------------------

    private static HttpFetcher fetcher(HttpClient client) {
        return new HttpFetcher(client, Duration.ofSeconds(5), "MCXZ/test");
    }

    /** Yields 64 KiB chunks forever, so a size cap is reached without allocating. */
    private static final class EndlessStream extends InputStream {

        @Override
        public int read() {
            return 0x41;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return length;
        }
    }

    /**
     * Sends a few bytes and then blocks forever, exactly like a mirror that
     * accepts a connection and goes silent. Closing the stream — which is what the
     * watchdog does — makes the blocked read fail with an {@link IOException},
     * which is the same thing the JDK client does on a closed body.
     */
    private static final class StallingStream extends InputStream {

        private final CountDownLatch released = new CountDownLatch(1);

        private int prefix = 8;

        private volatile boolean closed;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int read = read(one, 0, 1);
            return read < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            synchronized (released) {
                if (prefix > 0) {
                    int written = Math.min(prefix, length);
                    for (int i = 0; i < written; i++) {
                        buffer[offset + i] = 0x41;
                    }
                    prefix -= written;
                    return written;
                }
                if (closed) {
                    throw new IOException("stream closed by watchdog");
                }
            }
            try {
                // Block until the watchdog closes us. The latch is a safety net so a
                // broken test fails instead of hanging CI forever.
                if (!released.await(30, TimeUnit.SECONDS)) {
                    throw new IOException("test safety timeout");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            throw new IOException("stream closed by watchdog");
        }

        @Override
        public void close() {
            closed = true;
            released.countDown();
        }
    }

    /**
     * An {@link HttpClient} that answers from memory and never opens a socket.
     */
    private static final class FakeClient extends HttpClient {

        private final int status;

        private final byte[] body;

        private final InputStream bodyStream;

        private final boolean transportFailure;

        private final AtomicInteger requests = new AtomicInteger();

        private FakeClient(int status, byte[] body, InputStream bodyStream, boolean transportFailure) {
            this.status = status;
            this.body = body;
            this.bodyStream = bodyStream;
            this.transportFailure = transportFailure;
        }

        static FakeClient ok(byte[] body) {
            return new FakeClient(200, body, null, false);
        }

        static FakeClient okStream(InputStream stream) {
            return new FakeClient(200, null, stream, false);
        }

        static FakeClient status(int status) {
            return new FakeClient(status, new byte[0], null, false);
        }

        static FakeClient failing() {
            return new FakeClient(0, null, null, true);
        }

        int requestCount() {
            return requests.get();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
                throws IOException {
            requests.incrementAndGet();
            if (transportFailure) {
                throw new java.net.ConnectException("simulated connection refused");
            }
            InputStream stream = bodyStream != null
                    ? bodyStream
                    : new ByteArrayInputStream(body == null ? new byte[0] : body);
            HttpHeaders headers = HttpHeaders.of(Map.of(), (name, value) -> true);
            HttpResponse<InputStream> response =
                    new FakeResponse<>(status, request, headers, stream, request.uri());
            return (HttpResponse<T>) response;
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            throw new UnsupportedOperationException("tests use the synchronous send");
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request,
                HttpResponse.BodyHandler<T> handler,
                HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            throw new UnsupportedOperationException("tests use the synchronous send");
        }

        @Override
        public Optional<CookieHandler> cookieHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return Optional.empty();
        }

        @Override
        public Redirect followRedirects() {
            return Redirect.NEVER;
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return Optional.empty();
        }

        @Override
        public SSLContext sslContext() {
            return ssl();
        }

        @Override
        public SSLParameters sslParameters() {
            return new SSLParameters();
        }

        @Override
        public Optional<Authenticator> authenticator() {
            return Optional.empty();
        }

        @Override
        public Version version() {
            return Version.HTTP_1_1;
        }

        @Override
        public Optional<Executor> executor() {
            return Optional.empty();
        }
    }

    private record FakeResponse<T>(
            int statusCode,
            HttpRequest request,
            HttpHeaders headers,
            T body,
            URI uri) implements HttpResponse<T> {

        @Override
        public Optional<HttpResponse<T>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }

    private static SSLContext ssl() {
        try {
            return SSLContext.getDefault();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("the JDK must ship a default SSLContext", e);
        }
    }

    /** Kept unused-import free: referenced by the helper signatures above. */
    @SuppressWarnings("unused")
    private static List<String> headerNames() {
        return List.of();
    }
}
