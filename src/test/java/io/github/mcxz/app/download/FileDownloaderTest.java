package io.github.mcxz.app.download;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link FileDownloader}.
 *
 * <p>The seam is a hand-written {@link HttpClient} subclass, so these tests never
 * open a socket: the request is inspected and a canned response is returned. That
 * makes the class's central invariant testable — <em>a file that is reported as
 * downloaded has been verified against a published hash, or the caller is told the
 * hash was not verified</em>. Every failure mode below is one where a launcher
 * would later load a corrupt or truncated jar while the installer claimed success.
 */
class FileDownloaderTest {

    private static final String ABC = "abc";

    /** Published SHA-1 of {@code "abc"}. */
    private static final String ABC_SHA1 = "a9993e364706816aba3e25717850c26c9cd0d89d";

    private static final URI URL = URI.create("https://example.invalid/libraries/a.jar");

    @TempDir
    Path tempRoot;

    private Path tempFile;

    private final AtomicBoolean cancelled = new AtomicBoolean();

    @BeforeEach
    void setUp() {
        tempFile = tempRoot.resolve("staging/0-abcdef-a.jar");
    }

    @Test
    @DisplayName("a body matching the published SHA-1 is accepted and reported as hash-verified")
    void sha1MatchIsVerified() {
        FakeClient client = FakeClient.ok(ABC.getBytes(StandardCharsets.UTF_8));

        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.ofSha1(ABC.length(), ABC_SHA1),
                tempFile, null, cancelled);

        assertAll(
                () -> assertTrue(outcome.ok(), "a correct download must succeed: "
                        + outcome.error()),
                () -> assertTrue(outcome.hashVerified(),
                        "a checked SHA-1 must be reported as verified"),
                () -> assertEquals(3L, outcome.bytes(), "three bytes must be reported"),
                () -> assertEquals(ABC, Files.readString(outcome.tempFile()),
                        "the temp file must contain the body"),
                () -> assertEquals(1, client.requestCount(),
                        "exactly one request must be made"));
    }

    @Test
    @DisplayName("a body whose SHA-1 does not match is rejected as CHECKSUM_MISMATCH")
    void sha1MismatchIsRejected() {
        FakeClient client = FakeClient.ok(ABC.getBytes(StandardCharsets.UTF_8));

        // Same length, different content: only the hash can catch this.
        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.ofSha1(ABC.length(),
                        "1111111111111111111111111111111111111111"),
                tempFile, null, cancelled);

        assertAll(
                () -> assertFalse(outcome.ok(), "a hash mismatch must not be reported as success"),
                () -> assertEquals(ErrorType.CHECKSUM_MISMATCH, outcome.error().type(),
                        "a corrupt body is a checksum failure"),
                () -> assertFalse(outcome.hashVerified(),
                        "a failed download was not verified"),
                () -> assertFalse(Files.exists(tempFile),
                        "the unverified temp file must be deleted, not left behind"),
                () -> assertEquals(null, outcome.tempFile(),
                        "a failed outcome must not carry a file"));
    }

    @Test
    @DisplayName("a body shorter than the declared size fails instead of being committed")
    void truncatedBodyFailsTheSizeCheck() {
        // No content-length header, so the early header check cannot fire: this is
        // the case where only the post-write size check protects the install.
        FakeClient client = FakeClient.ok(ABC.getBytes(StandardCharsets.UTF_8), false);

        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.ofSha1(10, ABC_SHA1), tempFile, null, cancelled);

        assertAll(
                () -> assertFalse(outcome.ok(), "a short body must not be reported as success"),
                () -> assertEquals(ErrorType.CHECKSUM_MISMATCH, outcome.error().type(),
                        "an incomplete download is a checksum/size failure"),
                () -> assertTrue(outcome.error().detail().contains("expected 10"),
                        "the detail must say what size was expected: "
                                + outcome.error().detail()),
                () -> assertFalse(Files.exists(tempFile),
                        "a partially written temp file must be deleted"));
    }

    @Test
    @DisplayName("a content-length that contradicts the metadata is refused before writing")
    void contradictingContentLengthIsRefusedEarly() {
        FakeClient client = FakeClient.ok(ABC.getBytes(StandardCharsets.UTF_8));

        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.ofSha1(5, ABC_SHA1), tempFile, null, cancelled);

        assertAll(
                () -> assertFalse(outcome.ok(), "a size contradiction must not be committed"),
                () -> assertEquals(ErrorType.CHECKSUM_MISMATCH, outcome.error().type(),
                        "a mirror sending the wrong size is a mismatch, not a network error"),
                () -> assertTrue(outcome.error().detail().contains("expected 5"),
                        "the detail must name the expected size: " + outcome.error().detail()),
                () -> assertFalse(Files.exists(tempFile),
                        "nothing may be written when the size already contradicts"));
    }

    @Test
    @DisplayName("without a published hash the file is accepted but never reported as verified")
    void unknownIntegrityIsAcceptedButNotVerified() {
        FakeClient client = FakeClient.ok(ABC.getBytes(StandardCharsets.UTF_8));

        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.UNKNOWN, tempFile, null, cancelled);

        assertAll(
                () -> assertTrue(outcome.ok(), "a file with no published hash may still be used"),
                () -> assertFalse(outcome.hashVerified(),
                        "with no hash there is nothing to verify, so hashVerified must stay false"),
                () -> assertEquals(3L, outcome.bytes(), "the transferred byte count is reported"),
                () -> assertTrue(Files.exists(outcome.tempFile()),
                        "the accepted body must still be on disk for the caller to commit"));
    }

    @Test
    @DisplayName("progress callbacks never report fewer bytes than the previous callback")
    void progressIsMonotonic() {
        byte[] body = new byte[200_000];
        java.util.Arrays.fill(body, (byte) 'x');
        FakeClient client = FakeClient.ok(body);
        List<Long> seen = new ArrayList<>();

        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.UNKNOWN, tempFile, seen::add, cancelled);

        assertAll(
                () -> assertTrue(outcome.ok(), "the large body must download: " + outcome.error()),
                () -> assertFalse(seen.isEmpty(), "progress must be reported at least once"),
                () -> assertEquals((long) body.length, seen.get(seen.size() - 1),
                        "the final callback must report the complete size"),
                () -> assertEquals(sorted(seen), seen,
                        "progress must never go backwards, otherwise a progress bar jumps"));
    }

    @Test
    @DisplayName("an HTTP 404 is reported as NOT_FOUND rather than as a network failure")
    void notFoundStatusMapsToNotFound() {
        FakeClient client = FakeClient.status(404);

        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.ofSha1(3, ABC_SHA1), tempFile, null, cancelled);

        assertAll(
                () -> assertFalse(outcome.ok(), "a 404 must not be reported as success"),
                () -> assertEquals(ErrorType.NOT_FOUND, outcome.error().type(),
                        "a missing artifact must be NOT_FOUND so the UI can offer another source"),
                () -> assertFalse(outcome.error().isRetryable(),
                        "retrying the same 404 is pointless; NOT_FOUND must be deterministic"),
                () -> assertFalse(Files.exists(tempFile),
                        "a 404 must not leave a temp file behind"));
    }

    @Test
    @DisplayName("a zero content-length contradicts a non-empty expected size")
    void zeroContentLengthIsRefusedEarly() {
        FakeClient client = FakeClient.ok(new byte[0]);

        FileDownloader.Outcome outcome = downloader(client).download(
                URL, FileIntegrity.ofSha1(3, ABC_SHA1), tempFile, null, cancelled);

        assertFalse(outcome.ok());
        assertEquals(ErrorType.CHECKSUM_MISMATCH, outcome.error().type());
        assertTrue(outcome.error().detail().contains("got 0"));
    }

    @Test
    @DisplayName("a blocked stream unblocks promptly when cancelled")
    void blockedStreamUnblocksOnCancel() {
        java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
        java.io.InputStream blockingStream = new java.io.InputStream() {
            @Override
            public int read() throws IOException {
                try {
                    closed.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("stream closed");
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return read();
            }

            @Override
            public void close() {
                closed.countDown();
            }
        };
        HttpClient blockingClient = new FakeClient(200, new byte[0], false) {
            @Override
            @SuppressWarnings("unchecked")
            public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
                return (HttpResponse<T>) new FakeResponse<>(
                        200, request, HttpHeaders.of(Map.of(), (k, v) -> true), blockingStream, request.uri());
            }
        };
        Thread canceller = new Thread(() -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) {
                return;
            }
            cancelled.set(true);
        });
        canceller.setDaemon(true);
        canceller.start();

        long start = System.nanoTime();
        FileDownloader.Outcome outcome = downloader(blockingClient).download(
                URL, FileIntegrity.UNKNOWN, tempFile, null, cancelled);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertFalse(outcome.ok());
        assertEquals(ErrorType.CANCELLED, outcome.error().type());
        assertTrue(elapsedMs < 5_000L,
                "cancellation should unblock promptly instead of waiting 45s, took " + elapsedMs + "ms");
    }

    // ------------------------------------------------------------------
    // Helpers.
    // ------------------------------------------------------------------

    private static FileDownloader downloader(HttpClient client) {
        return new FileDownloader(client, "MCXZ/test");
    }

    private static List<Long> sorted(List<Long> values) {
        List<Long> copy = new ArrayList<>(values);
        copy.sort(null);
        return copy;
    }

    /**
     * An {@link HttpClient} that answers from memory.
     *
     * <p>Overriding {@code send} is the whole point: {@link FileDownloader} only
     * takes a client, so this keeps the test hermetic without a mocking framework.
     */
    private static class FakeClient extends HttpClient {

        private final int status;

        private final byte[] body;

        private final boolean contentLengthHeader;

        private final AtomicInteger requests = new AtomicInteger();

        protected FakeClient(int status, byte[] body, boolean contentLengthHeader) {
            this.status = status;
            this.body = body;
            this.contentLengthHeader = contentLengthHeader;
        }

        static FakeClient ok(byte[] body) {
            return new FakeClient(200, body, true);
        }

        static FakeClient ok(byte[] body, boolean contentLengthHeader) {
            return new FakeClient(200, body, contentLengthHeader);
        }

        static FakeClient status(int status) {
            return new FakeClient(status, new byte[0], false);
        }

        int requestCount() {
            return requests.get();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
                throws IOException {
            requests.incrementAndGet();
            Map<String, List<String>> headerMap = contentLengthHeader
                    ? Map.of("content-length", List.of(Integer.toString(body.length)))
                    : Map.of();
            HttpHeaders headers = HttpHeaders.of(headerMap, (name, value) -> true);
            HttpResponse<java.io.InputStream> response = new FakeResponse<>(
                    status, request, headers, new ByteArrayInputStream(body), request.uri());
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

    /** The body wrapper handed to {@link FileDownloader}. */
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
}
