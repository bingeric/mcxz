package io.github.mcxz.app.loader;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.download.HttpFetcher;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Fetches loader metadata that is published as a binary document.
 *
 * <h2>Why a second fetcher interface exists</h2>
 *
 * <p>{@link MetadataFetcher} returns {@code String}, which is right for the JSON
 * and XML documents that Fabric, Quilt, Forge and NeoForge publish as text. Forge
 * and NeoForge, however, publish {@code install_profile.json} and
 * {@code version.json} <em>only inside their installer jar</em>: measured against
 * {@code maven.creeperhost.net}, {@code forge-1.20.1-47.4.0-install_profile.json},
 * {@code forge-1.20.1-47.4.0-version.json} and their NeoForge equivalents all
 * return HTTP 404. The installer jar is therefore these loaders' metadata carrier,
 * and reading it is reading metadata — not downloading a payload. The payload
 * (the same jar) still travels through {@code DownloadEngine} so that it lands on
 * disk verified, because the processors later extract {@code data/client.lzma}
 * and {@code /maven/*} entries out of it.
 *
 * <h2>Security note</h2>
 *
 * <p>Bytes returned here are turned into install steps, so a provider must verify
 * them against a published checksum before trusting them; see
 * {@link LoaderSupport#sidecarSha1Url(URI)} and
 * {@link LoaderSupport#parseSidecarSha1(String)}.
 */
@FunctionalInterface
public interface BinaryFetcher {

    /**
     * How long one candidate may take before it is treated as failed.
     *
     * <p>Measured on a network where {@code maven.minecraftforge.net} completes a
     * TCP handshake but never finishes the TLS exchange for the 4-7 MB installer
     * jar: the request was still blocked after 148 s even though it carried a
     * 2-minute {@code HttpRequest.timeout(...)}, i.e. the JDK deadline did not
     * fire. A wall-clock bound owned by this interface is therefore the only
     * dependable one; 60 s is far above the 0.8 s the same jar takes from a
     * healthy mirror, so it cannot reject an honest transfer.
     */
    Duration CANDIDATE_TIMEOUT = Duration.ofSeconds(60);

    /**
     * Fetches one binary document.
     *
     * @param uri absolute HTTPS URI of the document
     * @return the body, never {@code null}
     * @throws IOException carrying an {@link AppError} in its cause chain when the
     *     fetch fails; loaders are not expected to distinguish failure kinds
     */
    byte[] fetch(URI uri) throws IOException;

    /**
     * Adapts the real HTTP client, reusing {@link MetadataFetcher.MetadataIOException}
     * so that the application layer can recover the typed {@link AppError} from a
     * loader's {@code IOException} without a third exception type.
     */
    static BinaryFetcher of(HttpFetcher fetcher) {
        if (fetcher == null) {
            throw new IllegalArgumentException("fetcher must not be null");
        }
        return uri -> {
            HttpFetcher.BytesResult result = fetcher.fetchBytes(uri);
            if (result.ok()) {
                return result.body();
            }
            AppError error = result.error() == null
                    ? new AppError(ErrorType.INTERNAL_ERROR, "err.binary.fetchFailed", uri.toString(), null)
                    : result.error();
            throw new MetadataFetcher.MetadataIOException(
                    error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH) + " (" + uri + ")", error);
        };
    }

    /**
     * Fetches the first of several candidate URIs that works.
     *
     * <p>Exists because the installer jar is looked up through the source layer's
     * candidate list, not through a single hard-coded host.
     *
     * <h2>Why the candidates are raced rather than tried in order</h2>
     *
     * <p>The source layer puts the vendor's Maven repository first because it is
     * authoritative, and mirrors after it. On a network where the vendor host
     * stalls, a sequential walk pays that stall in full <em>before</em> it ever
     * asks a mirror that would have answered in under a second — and because the
     * stall is a TLS handshake that never completes, no per-request timeout in the
     * HTTP layer bounds it (measured: >148 s despite a 2-minute request deadline).
     * Racing all candidates concurrently reduces the cost of a bad candidate to
     * "the slowest candidate only matters when every candidate fails", and the
     * first success cancels the rest.
     *
     * <p>Candidates are tried in parallel, so a caller must not depend on the
     * vendor being asked first; ordering still decides the tie when several
     * candidates are equally fast.
     *
     * @param candidates the URIs to try, in order
     * @return the first successful body
     * @throws IOException from the last candidate when all of them fail
     */
    default byte[] fetchFirst(List<URI> candidates) throws IOException {
        return fetchFirst(candidates, CANDIDATE_TIMEOUT);
    }

    /**
     * Fetches the first working candidate, giving the race {@code timeout} in total.
     *
     * <p>The overload exists so a test can exercise the timeout branch without
     * waiting a real minute; production code uses {@link #CANDIDATE_TIMEOUT}.
     *
     * @param candidates the URIs to try, in order
     * @param timeout how long the whole race may take
     * @return the first successful body
     * @throws IOException from the last candidate when all of them fail
     */
    default byte[] fetchFirst(List<URI> candidates, Duration timeout) throws IOException {
        if (candidates == null || candidates.isEmpty()) {
            throw new MetadataFetcher.MetadataIOException(
                    "no candidate for installer jar",
                    new AppError(ErrorType.NOT_FOUND, "err.binary.noSource", "", null));
        }
        if (candidates.size() == 1) {
            return fetch(candidates.get(0));
        }

        int count = candidates.size();
        BlockingQueue<Attempt> finished = new ArrayBlockingQueue<>(count);
        List<Thread> workers = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            URI candidate = candidates.get(index);
            Thread worker = new Thread(() -> {
                Attempt attempt;
                try {
                    attempt = new Attempt(candidate, fetch(candidate), null);
                } catch (IOException e) {
                    attempt = new Attempt(candidate, null, e);
                } catch (RuntimeException e) {
                    // A provider-supplied fetcher may throw unchecked; treat it as a
                    // failed candidate instead of losing the whole race.
                    attempt = new Attempt(candidate, null, new IOException(e));
                }
                finished.add(attempt);
            }, "mcxz-installer-fetch-" + index);
            worker.setDaemon(true);
            workers.add(worker);
            worker.start();
        }

        long deadline = System.nanoTime() + timeout.toNanos();
        IOException last = null;
        int pending = count;
        try {
            while (pending > 0) {
                long remainingNanos = deadline - System.nanoTime();
                if (remainingNanos <= 0) {
                    break;
                }
                Attempt attempt = finished.poll(remainingNanos, TimeUnit.NANOSECONDS);
                if (attempt == null) {
                    break;
                }
                pending--;
                if (attempt.body() != null) {
                    for (Thread worker : workers) {
                        worker.interrupt();
                    }
                    return attempt.body();
                }
                last = attempt.error();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MetadataFetcher.MetadataIOException(
                    "interrupted while fetching installer jar",
                    new AppError(ErrorType.CANCELLED, "err.cancelled", "interrupted during fetch", e));
        }

        if (pending == 0 && last != null) {
            // Every candidate answered, and every answer was a failure: the caller
            // gets the last one, which is the mirror the source layer trusts least.
            throw last;
        }
        throw new MetadataFetcher.MetadataIOException(
                "no candidate answered within " + timeout.toSeconds() + " s: " + candidates,
                new AppError(ErrorType.TIMEOUT,
                        "err.binary.timeout",
                        candidates.toString()));
    }

    /**
     * One candidate's outcome, so the race can carry success and failure on the
     * same queue.
     *
     * @param uri the candidate that finished
     * @param body the body on success, {@code null} on failure
     * @param error the failure, {@code null} on success
     */
    record Attempt(URI uri, byte[] body, IOException error) {
    }
}
