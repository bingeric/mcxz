package io.github.mcxz.app.download;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Watches a response body and aborts it when the peer stops sending.
 *
 * <h2>Why polling the deadline inside the read loop does not work</h2>
 *
 * <p>{@code HttpRequest.timeout(...)} only bounds the wait for the <em>response
 * headers</em>. Once the body starts streaming, that deadline is gone, and a peer
 * that sends a few bytes and then goes silent leaves {@code InputStream.read()}
 * blocked forever. Checking a deadline between reads cannot help either: the check
 * sits <em>after</em> the blocking call, so it never runs. Measured on
 * {@code maven.minecraftforge.net}, a 6 MB installer jar stalled mid-body and a
 * request declared with a 30 second timeout was still blocked after three minutes.
 *
 * <p>The only reliable cure is to close the stream from another thread, which makes
 * the blocked {@code read()} fail. That is exactly what this class does.
 *
 * <p>The watchdog thread is a daemon and is always stopped by {@link #close()}, so
 * a caller that finishes normally never leaks it.
 */
final class StreamWatchdog implements AutoCloseable {

    /** How long the peer may stay silent before the transfer is abandoned. */
    static final Duration STALL_TIMEOUT = Duration.ofSeconds(45);

    /** How often the watchdog wakes up to check the deadline and cancellation. */
    private static final Duration TICK = Duration.ofMillis(500);

    private final InputStream stream;
    private final Duration stallTimeout;
    private final AtomicBoolean cancelled;
    private final long tickMillis;
    private final AtomicLong lastActivity = new AtomicLong(System.nanoTime());
    private final AtomicBoolean stalled = new AtomicBoolean(false);
    private final AtomicBoolean cancelledByCaller = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final Thread thread;

    StreamWatchdog(InputStream stream) {
        this(stream, STALL_TIMEOUT, null);
    }

    StreamWatchdog(InputStream stream, Duration stallTimeout) {
        this(stream, stallTimeout, null);
    }

    /**
     * @param stallTimeout how long the peer may stay silent; tests use a short
     *     value so the watchdog can be exercised without waiting 45 seconds
     * @param cancelled optional cancellation flag polled by the watchdog so a blocked
     *     {@code read()} unblocks promptly when the user cancels
     */
    StreamWatchdog(InputStream stream, Duration stallTimeout, AtomicBoolean cancelled) {
        this.stream = stream;
        this.stallTimeout = stallTimeout;
        this.cancelled = cancelled;
        // Check often enough that the deadline is honoured promptly, but never so
        // often that an idle watchdog burns CPU.
        this.tickMillis = Math.max(20, Math.min(TICK.toMillis(), stallTimeout.toMillis() / 3));
        this.thread = new Thread(this::watch, "mcxz-stream-watchdog");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    private void watch() {
        while (!stopped.get()) {
            try {
                Thread.sleep(tickMillis);
            } catch (InterruptedException e) {
                return;
            }
            if (stopped.get()) {
                return;
            }
            if (cancelled != null && cancelled.get()) {
                if (stopped.compareAndSet(false, true)) {
                    cancelledByCaller.set(true);
                    closeQuietly(stream);
                }
                return;
            }
            if (System.nanoTime() - lastActivity.get() > stallTimeout.toNanos()) {
                // Closing from this thread is the whole point: it makes the
                // caller's blocked read() fail instead of hanging forever.
                if (stopped.compareAndSet(false, true)) {
                    stalled.set(true);
                    closeQuietly(stream);
                }
                return;
            }
        }
    }

    /** Records that bytes just arrived, resetting the deadline. */
    void touch() {
        lastActivity.set(System.nanoTime());
    }

    /** Whether the watchdog gave up on this transfer. */
    boolean stalled() {
        return stalled.get();
    }

    /** Whether the watchdog aborted the transfer due to caller cancellation. */
    boolean cancelled() {
        return cancelledByCaller.get();
    }

    /**
     * A human-readable reason suitable for an error detail.
     *
     * @param bytesReceived how many bytes had arrived when the transfer was abandoned
     */
    String describe(long bytesReceived) {
        return "no data for " + stallTimeout.toMillis() + "ms after " + bytesReceived + " bytes";
    }

    @Override
    public void close() {
        stopped.set(true);
        thread.interrupt();
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // We are already abandoning this transfer.
        }
    }
}
