package io.github.mcxz.app.download;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.Progress;
import io.github.mcxz.app.domain.TaskState;
import io.github.mcxz.app.filesystem.StagingArea;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downloads a single file into the staging area and verifies it.
 *
 * <p>The invariant this class exists to protect: <strong>a file that reaches the
 * game directory has been verified, or the caller explicitly accepted that no
 * hash was published.</strong> There is no code path that moves an unverified
 * file into place while claiming success.
 */
public final class FileDownloader {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(60);
    /**
     * How long the body may stop producing bytes before the transfer is abandoned.
     *
     * <p>{@link HttpRequest.Builder#timeout} does not bound this case: with a
     * streaming body handler the timeout covers receiving the response headers, and
     * the subsequent reads are unbounded. A mirror that accepts the connection and
     * then never sends the body left a real install blocked in {@code read()} for
     * over half an hour with a zero-byte temp file. The watchdog turns that silent
     * hang into a retryable timeout.
     */
    private static final Duration STALL_TIMEOUT = Duration.ofSeconds(45);
    /** How often the watchdog samples activity. */
    private static final Duration WATCHDOG_TICK = Duration.ofSeconds(5);

    private final HttpClient client;
    private final String userAgent;

    public FileDownloader(HttpClient client, String userAgent) {
        this.client = Objects.requireNonNull(client, "client");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
    }

    /**
     * Downloads one file.
     *
     * @param url where to fetch it
     * @param integrity the expected size/hashes
     * @param tempFile where to write the body; must be inside a staging area
     * @param progress receives byte counts; may be {@code null}
     * @param cancelled polled between chunks; may be {@code null}
     * @return the temp file when the body is complete and whatever verification
     *     was possible succeeded
     */
    public Outcome download(
            URI url,
            FileIntegrity integrity,
            Path tempFile,
            ProgressListener progress,
            AtomicBoolean cancelled) {

        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(integrity, "integrity");
        Objects.requireNonNull(tempFile, "tempFile");

        try {
            Files.createDirectories(tempFile.getParent());
        } catch (IOException e) {
            return Outcome.failed(StagingArea.ioError("err.io.createTempDirectory", e));
        }

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(url)
                    .timeout(READ_TIMEOUT)
                    .header("User-Agent", userAgent)
                    .GET()
                    .build();
        } catch (IllegalArgumentException e) {
            return Outcome.failed(new AppError(
                    ErrorType.INTERNAL_ERROR, "err.download.invalidUrl",
                    String.valueOf(e.getMessage()), e));
        }

        try {
            HttpResponse<InputStream> response =
                    client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            if (status != 200) {
                closeQuietly(response.body());
                return Outcome.failed(statusError(status, url));
            }

            long contentLength = response.headers()
                    .firstValueAsLong("content-length")
                    .orElse(-1L);
            if (integrity.hasSize() && contentLength > 0 && contentLength != integrity.size()) {
                // The server says it will send a different number of bytes than the
                // metadata promised. Bailing before writing avoids wasting the
                // transfer and surfaces a mirror/mismatch problem early.
                closeQuietly(response.body());
                return Outcome.failed(new AppError(
                        ErrorType.CHECKSUM_MISMATCH,
                        "err.download.sizeMismatch",
                        "expected " + integrity.size() + " got " + contentLength
                                + " from " + url.getHost()));
            }

            long written = copyBody(response.body(), tempFile, progress, cancelled);
            if (written < 0) {
                deleteQuietly(tempFile);
                return Outcome.failed(new AppError(
                        ErrorType.CANCELLED, "err.download.cancelled", "cancelled by user"));
            }

            Optional<AppError> verifyError = verify(tempFile, integrity, written);
            if (verifyError.isPresent()) {
                deleteQuietly(tempFile);
                return Outcome.failed(verifyError.get());
            }

            return Outcome.success(tempFile, written, integrity.isVerifiable());
        } catch (StallException e) {
            deleteQuietly(tempFile);
            return Outcome.failed(new AppError(
                    ErrorType.TIMEOUT,
                    "err.download.stalled",
                    "no data for " + STALL_TIMEOUT.toSeconds() + "s after "
                            + e.bytesReceived() + " bytes from " + url.getHost(),
                    e));
        } catch (java.net.http.HttpConnectTimeoutException e) {
            return Outcome.failed(new AppError(
                    ErrorType.TIMEOUT, "err.download.connectTimeout", "connect timeout", e));
        } catch (java.net.http.HttpTimeoutException e) {
            deleteQuietly(tempFile);
            return Outcome.failed(new AppError(
                    ErrorType.TIMEOUT, "err.download.timeout", "read timeout", e));
        } catch (IOException e) {
            deleteQuietly(tempFile);
            return Outcome.failed(AppError.of(
                    ErrorType.NETWORK_UNREACHABLE,
                    "err.download.failed",
                    e, url.getHost()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            deleteQuietly(tempFile);
            return Outcome.failed(new AppError(
                    ErrorType.CANCELLED, "err.download.interrupted", "interrupted", e));
        }
    }

    /**
     * Streams the body to disk.
     *
     * <p>A watchdog thread closes the stream when the peer stops sending. Checking
     * the deadline inside this loop would be useless: {@code read()} is exactly the
     * call that blocks forever, so the check would never run. Closing the body from
     * another thread is what actually unblocks it.
     *
     * @return bytes written, or -1 when cancelled
     * @throws StallException when no bytes arrived for {@link #STALL_TIMEOUT}
     */
    private long copyBody(
            InputStream body, Path target, ProgressListener progress, AtomicBoolean cancelled)
            throws IOException {
        long count = 0;
        byte[] buffer = new byte[64 * 1024];
        AtomicLong lastActivity = new AtomicLong(System.nanoTime());
        AtomicBoolean stalled = new AtomicBoolean(false);
        AtomicBoolean finished = new AtomicBoolean(false);

        Thread watchdog = new Thread(() -> {
            while (!finished.get()) {
                try {
                    Thread.sleep(WATCHDOG_TICK.toMillis());
                } catch (InterruptedException e) {
                    return;
                }
                if (System.nanoTime() - lastActivity.get() > STALL_TIMEOUT.toNanos()) {
                    stalled.set(true);
                    closeQuietly(body);
                    return;
                }
            }
        }, "mcxz-download-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        try (InputStream in = body;
                OutputStream out = Files.newOutputStream(
                        target,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING)) {
            int read;
            while ((read = in.read(buffer)) >= 0) {
                if (cancelled != null && cancelled.get()) {
                    return -1;
                }
                out.write(buffer, 0, read);
                count += read;
                lastActivity.set(System.nanoTime());
                if (progress != null) {
                    progress.onBytes(count);
                }
            }
            if (stalled.get()) {
                throw new StallException(count);
            }
        } catch (IOException e) {
            if (stalled.get()) {
                // The watchdog closed the stream; the read error is a symptom, the
                // stall is the cause. Report the cause so the caller retries.
                throw new StallException(count);
            }
            throw e;
        } finally {
            finished.set(true);
            watchdog.interrupt();
        }
        return count;
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // We are already abandoning this transfer.
        }
    }

    /** Signals that the peer stopped sending body bytes. */
    static final class StallException extends IOException {
        private static final long serialVersionUID = 1L;

        private final long bytesReceived;

        StallException(long bytesReceived) {
            super("no data received for " + STALL_TIMEOUT.toSeconds() + "s after "
                    + bytesReceived + " bytes");
            this.bytesReceived = bytesReceived;
        }

        long bytesReceived() {
            return bytesReceived;
        }
    }

    /**
     * Checks size and hashes.
     *
     * <p>A file with no published hash is accepted <em>but reported as
     * unverified</em>; the caller must decide whether that is acceptable. It is
     * never silently treated as verified.
     */
    private Optional<AppError> verify(Path file, FileIntegrity integrity, long written) {
        if (integrity.hasSize() && written != integrity.size()) {
            return Optional.of(new AppError(
                    ErrorType.CHECKSUM_MISMATCH,
                    "err.download.incomplete",
                    "expected " + integrity.size() + " bytes, wrote " + written));
        }
        try {
            if (!integrity.sha1().isEmpty()) {
                String actual = StagingArea.sha1(file);
                if (!actual.equalsIgnoreCase(integrity.sha1())) {
                    return Optional.of(new AppError(
                            ErrorType.CHECKSUM_MISMATCH,
                            "err.download.sha1Mismatch",
                            "expected " + integrity.sha1() + " got " + actual));
                }
            }
            if (!integrity.sha256().isEmpty()) {
                String actual = StagingArea.sha256(file);
                if (!actual.equalsIgnoreCase(integrity.sha256())) {
                    return Optional.of(new AppError(
                            ErrorType.CHECKSUM_MISMATCH,
                            "err.download.sha256Mismatch",
                            "expected " + integrity.sha256() + " got " + actual));
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            return Optional.of(StagingArea.ioError("err.io.verify", e));
        }
    }

    private static AppError statusError(int status, URI url) {
        if (status == 404) {
            return new AppError(
                    ErrorType.NOT_FOUND,
                    "err.download.notFound",
                    java.util.List.of(String.valueOf(url.getHost())),
                    "HTTP 404 for " + url.getPath());
        }
        if (status == 429) {
            return new AppError(
                    ErrorType.HTTP_ERROR, "err.download.tooManyRequests", "HTTP 429");
        }
        if (status >= 500) {
            return new AppError(
                    ErrorType.HTTP_ERROR, "err.download.serverError",
                    java.util.List.of(status), "HTTP " + status);
        }
        return new AppError(
                ErrorType.HTTP_ERROR, "err.download.rejected",
                java.util.List.of(status), "HTTP " + status);
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // A stale temp file is overwritten on the next attempt.
        }
    }

    /** Byte-count callback, invoked on the download thread. */
    @FunctionalInterface
    public interface ProgressListener {
        void onBytes(long totalBytes);
    }

    /**
     * The result of one download attempt.
     *
     * @param tempFile the verified file, or {@code null} on failure
     * @param bytes how many bytes were written
     * @param hashVerified whether a published hash was actually checked
     * @param error the failure, or {@code null} on success
     */
    public record Outcome(Path tempFile, long bytes, boolean hashVerified, AppError error) {
        public Outcome {
            if (error != null && tempFile != null) {
                throw new IllegalArgumentException("a failed outcome must not carry a file");
            }
        }

        public boolean ok() {
            return error == null;
        }

        static Outcome success(Path file, long bytes, boolean hashVerified) {
            return new Outcome(file, bytes, hashVerified, null);
        }

        static Outcome failed(AppError error) {
            return new Outcome(null, 0, false, error);
        }
    }

    /** Builds a progress snapshot for a task, for convenience in the engine. */
    static Progress running(String taskId, long done, long total, int attempt) {
        return new Progress(taskId, TaskState.RUNNING, done, total, attempt, null);
    }
}
