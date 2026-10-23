package io.github.mcxz.app.domain;

import io.github.mcxz.app.i18n.Messages;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A non-fatal remark about an install, such as a library that was skipped.
 *
 * <p>Warnings used to be plain strings. That worked while the UI had one language,
 * but a warning is shown in the confirmation dialog and again in the success
 * dialog, which means every warning would have had to be translated at the moment
 * the plan was built. A key plus arguments is rendered at display time instead, so
 * switching language after planning still shows warnings in the new language.
 *
 * <p>{@link #detail()} is a literal and is never translated: it holds coordinates,
 * version ids, and URLs, which are identical in every language.
 *
 * @param messageKey the resource key of the warning
 * @param args arguments substituted into that key's pattern; may be empty
 * @param detail an untranslated technical suffix, or an empty string
 */
public record Note(String messageKey, List<Object> args, String detail) {

    public Note {
        Objects.requireNonNull(messageKey, "messageKey");
        args = args == null ? List.of() : List.copyOf(args);
        detail = detail == null ? "" : detail;
    }

    /** A warning with no arguments and no detail. */
    public Note(String messageKey) {
        this(messageKey, List.of(), "");
    }

    /** A warning whose pattern takes arguments. */
    public static Note of(String messageKey, Object... args) {
        return new Note(messageKey, Arrays.asList(args), "");
    }

    /** A warning that carries an untranslated technical detail. */
    public static Note withDetail(String messageKey, String detail, Object... args) {
        return new Note(messageKey, Arrays.asList(args), detail);
    }

    /** Renders the warning in the UI's current language. */
    public String describe() {
        return render(Messages.locale());
    }

    /** Renders the warning in an explicit language; logs use English. */
    public String render(Locale target) {
        String text = Messages.get(target, messageKey, args.toArray());
        return detail.isEmpty() ? text : text + " (" + detail + ")";
    }
}
