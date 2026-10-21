package io.github.mcxz.app.logging;

/**
 * Minimal logging seam.
 *
 * <p>Deliberately not {@code java.util.logging} or SLF4J: the UI needs to show
 * the same lines it writes to file, and tests need to assert on them without a
 * logging backend. Implementations must be thread-safe.
 */
public interface AppLogger {

    enum Level {
        DEBUG,
        INFO,
        WARN,
        ERROR
    }

    void log(Level level, String message, Throwable error);

    default void debug(String message) {
        log(Level.DEBUG, message, null);
    }

    default void info(String message) {
        log(Level.INFO, message, null);
    }

    default void warn(String message) {
        log(Level.WARN, message, null);
    }

    default void warn(String message, Throwable error) {
        log(Level.WARN, message, error);
    }

    default void error(String message) {
        log(Level.ERROR, message, null);
    }

    default void error(String message, Throwable error) {
        log(Level.ERROR, message, error);
    }

    /** A logger that discards everything; for tests and default construction. */
    static AppLogger noop() {
        return (level, message, error) -> {
            // intentionally empty
        };
    }
}
