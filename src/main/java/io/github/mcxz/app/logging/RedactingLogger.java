package io.github.mcxz.app.logging;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Fans log lines out to a file sink and to any number of UI subscribers, and
 * redacts user-specific paths on the way out.
 *
 * <p>Thread-safe: {@link #log} may be called from download workers and loader
 * subprocess readers at the same time as the UI reads the tail.
 */
public final class RedactingLogger implements AppLogger {

    private final List<Consumer<String>> sinks;
    private final List<String> redactions;
    private final Level minimumLevel;
    private final Object lock = new Object();
    private final List<String> buffer = new ArrayList<>();

    private RedactingLogger(Level minimumLevel, List<String> redactions, List<Consumer<String>> sinks) {
        this.minimumLevel = Objects.requireNonNull(minimumLevel, "minimumLevel");
        this.redactions = List.copyOf(redactions);
        this.sinks = List.copyOf(sinks);
    }

    /**
     * @param minimumLevel lines below this level are dropped
     * @param redactions literal substrings to replace with {@code <redacted>};
     *     typically absolute paths to the user's home and game directories
     * @param sinks consumers of already-formatted lines
     */
    public static RedactingLogger create(
            Level minimumLevel, List<String> redactions, List<Consumer<String>> sinks) {
        return new RedactingLogger(minimumLevel, redactions, sinks);
    }

    @Override
    public void log(Level level, String message, Throwable error) {
        if (level.ordinal() < minimumLevel.ordinal()) {
            return;
        }
        String safe = redact(message);
        StringBuilder line = new StringBuilder()
                .append(java.time.LocalTime.now().withNano(0))
                .append(' ')
                .append(level.name().charAt(0))
                .append(" [")
                .append(Thread.currentThread().getName())
                .append("] ")
                .append(safe);
        if (error != null) {
            line.append(" :: ").append(error.getClass().getSimpleName());
            if (error.getMessage() != null) {
                line.append(": ").append(redact(error.getMessage()));
            }
        }
        String rendered = line.toString();
        synchronized (lock) {
            buffer.add(rendered);
            for (Consumer<String> sink : sinks) {
                try {
                    sink.accept(rendered);
                } catch (RuntimeException sinkFailure) {
                    // A broken sink must never take down the operation being logged.
                    buffer.add("<sink failed: " + sinkFailure.getClass().getSimpleName() + ">");
                }
            }
        }
    }

    /** The lines logged so far. Used by the UI when the window opens late. */
    public List<String> lines() {
        synchronized (lock) {
            return List.copyOf(buffer);
        }
    }

    /**
     * Replaces known-sensitive substrings.
     *
     * <p>Public so tests can assert the substitution without going through a log
     * call, and so the caller can pass the same redactions to other components.
     */
    public String redact(String raw) {
        if (raw == null) {
            return "";
        }
        String out = raw;
        for (String secret : redactions) {
            if (secret != null && !secret.isBlank()) {
                out = out.replace(secret, "<redacted>");
            }
        }
        return out;
    }

    /** Keeps only the last {@code max} lines so a long install cannot grow unbounded. */
    public void trimTo(int max) {
        synchronized (lock) {
            if (buffer.size() > max) {
                buffer.subList(0, buffer.size() - max).clear();
            }
        }
    }
}
