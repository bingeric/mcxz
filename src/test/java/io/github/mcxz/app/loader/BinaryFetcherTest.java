package io.github.mcxz.app.loader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Covers {@link BinaryFetcher#fetchFirst(List)} — the candidate race that keeps a
 * stalling vendor host from blocking a plan.
 *
 * <p>These tests use no network: the fetcher is a lambda, which is exactly the
 * seam the interface exists for.
 */
class BinaryFetcherTest {

    private static final URI VENDOR = URI.create("https://maven.minecraftforge.net/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar");
    private static final URI MIRROR = URI.create("https://maven.creeperhost.net/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar");
    private static final URI SECOND_MIRROR = URI.create("https://bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar");

    @Test
    @DisplayName("an empty candidate list fails with NOT_FOUND instead of attempting a request")
    void emptyCandidatesFailSafely() {
        BinaryFetcher never = uri -> {
            throw new AssertionError("must not fetch without a candidate");
        };

        var thrown = assertThrows(IOException.class, () -> never.fetchFirst(List.of()));

        var metadata = assertInstanceOf(MetadataFetcher.MetadataIOException.class, thrown);
        assertEquals(ErrorType.NOT_FOUND, metadata.error().type());
    }

    @Test
    @DisplayName("a null candidate list behaves like an empty one")
    void nullCandidatesFailSafely() {
        BinaryFetcher never = uri -> {
            throw new AssertionError("must not fetch without a candidate");
        };

        var thrown = assertThrows(IOException.class, () -> never.fetchFirst(null));

        var metadata = assertInstanceOf(MetadataFetcher.MetadataIOException.class, thrown);
        assertEquals(ErrorType.NOT_FOUND, metadata.error().type());
    }

    @Test
    @DisplayName("a single candidate is fetched directly, without a worker thread")
    void singleCandidateSkipsTheRace() throws Exception {
        Set<String> threads = ConcurrentHashMap.newKeySet();
        BinaryFetcher only = uri -> {
            threads.add(Thread.currentThread().getName());
            return new byte[] {1, 2, 3};
        };

        assertArrayEquals(new byte[] {1, 2, 3}, only.fetchFirst(List.of(VENDOR)));
        assertEquals(Set.of(Thread.currentThread().getName()), threads);
    }

    @Test
    @DisplayName("the first answer wins even when it is not the first candidate")
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void fastestCandidateWins() throws Exception {
        CountDownLatch releaseMirror = new CountDownLatch(1);
        BinaryFetcher fetcher = uri -> {
            if (uri.equals(VENDOR)) {
                // The measured failure mode: completes TCP, never finishes TLS.
                try {
                    releaseMirror.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", e);
                }
                throw new IOException("vendor host stalled");
            }
            return ("body of " + uri).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        };

        long started = System.nanoTime();
        byte[] body = fetcher.fetchFirst(List.of(VENDOR, MIRROR), Duration.ofSeconds(20));
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

        assertEquals("body of " + MIRROR, new String(body, java.nio.charset.StandardCharsets.UTF_8));
        // A sequential walk would have blocked on the vendor until the latch opened;
        // the race must return as soon as the mirror answers.
        assertTrue(elapsedMillis < 5_000, "race waited " + elapsedMillis + " ms on the stalled candidate");
        releaseMirror.countDown();
    }

    @Test
    @DisplayName("when every candidate fails the last failure is rethrown, not a timeout")
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void allCandidatesFailingRethrowsTheLastFailure() {
        AtomicInteger calls = new AtomicInteger();
        BinaryFetcher fetcher = uri -> {
            calls.incrementAndGet();
            throw new IOException("HTTP 404 for " + uri);
        };

        var thrown = assertThrows(IOException.class,
                () -> fetcher.fetchFirst(List.of(VENDOR, MIRROR), Duration.ofSeconds(20)));

        assertEquals(2, calls.get(), "both candidates must be attempted");
        assertTrue(thrown.getMessage().startsWith("HTTP 404"), thrown.getMessage());
    }

    @Test
    @DisplayName("a stalled candidate alone produces a TIMEOUT AppError after the deadline")
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void aStalledCandidateProducesATimeoutError() {
        BinaryFetcher stalled = uri -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            return new byte[0];
        };

        long started = System.nanoTime();
        var thrown = assertThrows(IOException.class,
                () -> stalled.fetchFirst(List.of(VENDOR, MIRROR), Duration.ofMillis(300)));
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

        var metadata = assertInstanceOf(MetadataFetcher.MetadataIOException.class, thrown);
        assertEquals(ErrorType.TIMEOUT, metadata.error().type());
        assertTrue(elapsedMillis < 10_000, "deadline was not honoured: " + elapsedMillis + " ms");
    }

    @Test
    @DisplayName("an unchecked exception from one candidate does not lose the race")
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void uncheckedFailureFromOneCandidateStillLetsAMirrorWin() {
        BinaryFetcher fetcher = uri -> {
            if (uri.equals(VENDOR)) {
                throw new IllegalStateException("provider blew up");
            }
            return new byte[] {7};
        };

        assertArrayEquals(new byte[] {7}, assertDoesNotThrowRacing(fetcher));
    }

    private static byte[] assertDoesNotThrowRacing(BinaryFetcher fetcher) {
        try {
            return fetcher.fetchFirst(List.of(VENDOR, MIRROR), Duration.ofSeconds(20));
        } catch (IOException e) {
            throw new AssertionError("race must survive an unchecked candidate failure", e);
        }
    }

    @Test
    @DisplayName("the production timeout is a wall-clock bound, not the HTTP client's")
    void productionTimeoutIsBounded() {
        // Guards the constant the Javadoc justifies: 60 s is far above the 0.8 s a
        // healthy mirror needs, and it is the only bound the JDK client honours.
        assertEquals(Duration.ofSeconds(60), BinaryFetcher.CANDIDATE_TIMEOUT);
    }

    @Test
    @DisplayName("of(fetcher) rejects a missing client instead of failing later on a plan")
    void ofRejectsAMissingClient() {
        assertThrows(IllegalArgumentException.class, () -> BinaryFetcher.of(null));
    }

    @Test
    @DisplayName("of(fetcher) converts a real connection failure into a typed MetadataIOException")
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void ofHttpFetcherConvertsFailuresToAppErrors() {
        // Loopback on a port nothing listens on: the connection is refused
        // immediately, so this exercises the error mapping without touching the
        // internet and without depending on any host being reachable.
        URI unreachable = URI.create("https://127.0.0.1:1/never.jar");
        io.github.mcxz.app.download.HttpFetcher fetcher = io.github.mcxz.app.download.HttpFetcher.create("MCXZ/test");

        BinaryFetcher binaries = BinaryFetcher.of(fetcher);

        var thrown = assertThrows(IOException.class, () -> binaries.fetch(unreachable));
        var metadata = assertInstanceOf(MetadataFetcher.MetadataIOException.class, thrown);
        assertInstanceOf(AppError.class, metadata.error());
        assertTrue(metadata.getMessage().contains("127.0.0.1"), metadata.getMessage());
    }
}
