package io.github.mcxz.app.domain;

import java.util.Objects;

/**
 * A domain error: what went wrong, where, and whether retrying helps.
 *
 * <p>This is a value type, not an exception, so that failures can be carried in
 * results and aggregated across a whole install. Stack traces belong in the log,
 * not in this object; {@link #detail()} holds a short diagnostic string.
 *
 * <p>{@link #message()} is shown to users, so it must never contain tokens,
 * absolute user-home paths, or raw server payloads.
 *
 * @param type the error category
 * @param message a short, user-facing explanation
 * @param detail a diagnostic string for the log; may be empty
 * @param cause the underlying throwable, or {@code null}; used for logging only
 */
public record AppError(ErrorType type, String message, String detail, Throwable cause) {

    public AppError {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(message, "message");
        detail = detail == null ? "" : detail;
    }

    public AppError(ErrorType type, String message) {
        this(type, message, "", null);
    }

    public AppError(ErrorType type, String message, String detail) {
        this(type, message, detail, null);
    }

    public static AppError of(ErrorType type, String message, Throwable cause) {
        String detail = cause == null ? "" : cause.getClass().getSimpleName();
        return new AppError(type, message, detail, cause);
    }

    public boolean isRetryable() {
        return type.isRetryable();
    }

    public boolean isUserActionable() {
        return type.isUserActionable();
    }
}
