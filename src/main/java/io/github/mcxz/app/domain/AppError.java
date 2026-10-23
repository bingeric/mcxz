package io.github.mcxz.app.domain;

import io.github.mcxz.app.i18n.Messages;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A domain error: what went wrong, where, and whether retrying helps.
 *
 * <p>This is a value type, not an exception, so that failures can be carried in
 * results and aggregated across a whole install. Stack traces belong in the log,
 * not in this object; {@link #detail()} holds a short diagnostic string.
 *
 * <h2>Why this holds a key and not a sentence</h2>
 *
 * <p>Errors are created deep inside the download and loader layers, but they are
 * read by a user who may be running the UI in either language, and by a log that
 * is always English. Storing a finished sentence would freeze the language at the
 * moment of failure. Instead {@link #messageKey()} names a resource key and
 * {@link #args()} carries its arguments; {@link #describe()} renders the text at
 * the moment it is shown.
 *
 * <p>{@link #detail()} stays a literal: it holds exception class names, HTTP
 * statuses, and file names, none of which are translated. Diagnostics are for
 * whoever reads the log, and translating them would make them harder to search.
 *
 * @param type the error category
 * @param messageKey the resource key of a short, user-facing explanation
 * @param args arguments substituted into that key's pattern; may be empty
 * @param detail a diagnostic string for the log; may be empty
 * @param cause the underlying throwable, or {@code null}; used for logging only
 */
public record AppError(
        ErrorType type,
        String messageKey,
        List<Object> args,
        String detail,
        Throwable cause) {

    public AppError {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(messageKey, "messageKey");
        args = args == null ? List.of() : List.copyOf(args);
        detail = detail == null ? "" : detail;
    }

    /** An error with no arguments and no detail. */
    public AppError(ErrorType type, String messageKey) {
        this(type, messageKey, List.of(), "", null);
    }

    /** An error with no arguments but a diagnostic detail. */
    public AppError(ErrorType type, String messageKey, String detail) {
        this(type, messageKey, List.of(), detail, null);
    }

    /** An error with no arguments, a diagnostic detail, and a cause. */
    public AppError(ErrorType type, String messageKey, String detail, Throwable cause) {
        this(type, messageKey, List.of(), detail, cause);
    }

    /** An error with substituted arguments and a diagnostic detail, without a cause. */
    public AppError(ErrorType type, String messageKey, List<Object> args, String detail) {
        this(type, messageKey, args, detail, null);
    }

    /**
     * An error with substituted arguments.
     *
     * <p>Named rather than overloaded so that {@code of(type, key, someString)}
     * stays unambiguous: a bare string is a detail, never an argument.
     */
    public static AppError translated(ErrorType type, String messageKey, Object... args) {
        return new AppError(type, messageKey, Arrays.asList(args), "", null);
    }

    /** An error with substituted arguments and a diagnostic detail. */
    public static AppError translated(
            ErrorType type, String messageKey, List<Object> args, String detail) {
        return new AppError(type, messageKey, args, detail, null);
    }

    /** An error whose detail is derived from a throwable. */
    public static AppError of(ErrorType type, String messageKey, Throwable cause) {
        String detail = cause == null ? "" : cause.getClass().getSimpleName();
        return new AppError(type, messageKey, List.of(), detail, cause);
    }

    /** An error with substituted arguments whose detail is derived from a throwable. */
    public static AppError of(ErrorType type, String messageKey, Throwable cause, Object... args) {
        String detail = cause == null ? "" : cause.getClass().getSimpleName();
        return new AppError(type, messageKey, Arrays.asList(args), detail, cause);
    }

    /**
     * Renders the user-facing text in the UI's current language.
     *
     * <p>Call this at display time, never at creation time: an install that failed
     * before the user switched language must still report in the new language.
     */
    public String describe() {
        return Messages.get(messageKey, args.toArray());
    }

    /** Renders the user-facing text in an explicit language. Logs use English. */
    public String describe(Locale target) {
        return Messages.get(target, messageKey, args.toArray());
    }

    public boolean isRetryable() {
        return type.isRetryable();
    }

    public boolean isUserActionable() {
        return type.isUserActionable();
    }
}
