package io.github.mcxz.app.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RedactingLoggerTest {

    @Test
    @DisplayName("sensitive paths are replaced before any sink sees the line")
    void redactsBeforeSink() {
        List<String> seen = new ArrayList<>();
        RedactingLogger logger = RedactingLogger.create(
                AppLogger.Level.INFO, List.of("C:\\Users\\alice"), List.of(seen::add));

        logger.info("installing into C:\\Users\\alice\\.minecraft");

        assertEquals(1, seen.size());
        assertFalse(seen.get(0).contains("alice"), seen.get(0));
        assertTrue(seen.get(0).contains("<redacted>"), seen.get(0));
        assertTrue(seen.get(0).contains("\\.minecraft"), seen.get(0));
    }

    @Test
    @DisplayName("the in-memory buffer holds the redacted text")
    void bufferIsRedacted() {
        RedactingLogger logger =
                RedactingLogger.create(AppLogger.Level.DEBUG, List.of("secret-token"), List.of());

        logger.debug("token is secret-token");

        assertEquals(1, logger.lines().size());
        assertFalse(logger.lines().get(0).contains("secret-token"));
    }

    @Test
    @DisplayName("lines below the minimum level are dropped")
    void levelFilter() {
        RedactingLogger logger = RedactingLogger.create(AppLogger.Level.WARN, List.of(), List.of());

        logger.debug("d");
        logger.info("i");
        logger.warn("w");
        logger.error("e");

        assertEquals(2, logger.lines().size());
        assertTrue(logger.lines().get(0).contains("w"));
        assertTrue(logger.lines().get(1).contains("e"));
    }

    @Test
    @DisplayName("a throwing sink does not break the caller or other sinks")
    void brokenSinkIsContained() {
        List<String> good = new ArrayList<>();
        RedactingLogger logger = RedactingLogger.create(AppLogger.Level.INFO, List.of(),
                List.of(line -> {
                    throw new IllegalStateException("boom");
                }, good::add));

        logger.info("still works");

        assertEquals(1, good.size());
        assertTrue(logger.lines().stream().anyMatch(line -> line.contains("sink failed")));
    }

    @Test
    @DisplayName("a throwable is rendered as type plus redacted message")
    void throwableIsRendered() {
        RedactingLogger logger =
                RedactingLogger.create(AppLogger.Level.INFO, List.of("/home/bob"), List.of());

        logger.error("download failed at /home/bob/x.jar",
                new java.io.IOException("cannot read /home/bob/x.jar"));

        String line = logger.lines().get(0);
        assertTrue(line.contains("IOException"), line);
        assertFalse(line.contains("/home/bob"), line);
    }

    @Test
    @DisplayName("trimTo keeps only the newest lines")
    void trimKeepsTail() {
        RedactingLogger logger = RedactingLogger.create(AppLogger.Level.INFO, List.of(), List.of());
        for (int i = 0; i < 10; i++) {
            logger.info("line " + i);
        }

        logger.trimTo(3);

        assertEquals(3, logger.lines().size());
        assertTrue(logger.lines().get(2).contains("line 9"));
    }

    @Test
    @DisplayName("redact handles null and blank inputs")
    void redactEdgeCases() {
        RedactingLogger logger =
                RedactingLogger.create(AppLogger.Level.INFO, List.of("", "  ", "x"), List.of());

        assertEquals("", logger.redact(null));
        assertEquals("nothing to hide", logger.redact("nothing to hide"));
        assertEquals("<redacted>", logger.redact("x"));
    }

    @Test
    @DisplayName("concurrent writers produce no lost or torn lines")
    void concurrentLoggingIsSafe() throws Exception {
        RedactingLogger logger = RedactingLogger.create(AppLogger.Level.INFO, List.of(), List.of());
        int threads = 8;
        int perThread = 50;
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            int id = t;
            workers[t] = new Thread(() -> {
                for (int i = 0; i < perThread; i++) {
                    logger.info("t" + id + " " + i);
                }
            });
            workers[t].start();
        }
        for (Thread worker : workers) {
            worker.join();
        }

        assertEquals(threads * perThread, logger.lines().size());
        assertTrue(logger.lines().stream().allMatch(line -> line.matches(
                "^\\d{2}:\\d{2}:\\d{2} I \\[.+\\] t\\d+ \\d+$")));
    }

    @Test
    @DisplayName("the noop logger swallows everything")
    void noopLogger() {
        AppLogger logger = AppLogger.noop();

        logger.error("nothing happens", new RuntimeException("ignored"));
    }
}
