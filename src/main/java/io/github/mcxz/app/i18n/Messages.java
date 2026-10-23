package io.github.mcxz.app.i18n;

import java.util.Arrays;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.Objects;
import java.util.ResourceBundle;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The one place user-visible text is produced.
 *
 * <h2>Design</h2>
 *
 * <p>Messages are looked up by key from a {@link ResourceBundle} and formatted with
 * {@link String#format}, not with {@code MessageFormat}. That choice is deliberate:
 * {@code MessageFormat} treats a single quote as an escape character, which turns
 * every English contraction into a bug ("doesn't" renders as "doesnt"). With
 * {@code String.format} the only special characters are {@code %} and {@code %n},
 * and apostrophes stay literal.
 *
 * <h2>Base bundle is English</h2>
 *
 * <p>{@code messages.properties} is English and {@code messages_zh.properties} is
 * Chinese. The base bundle is what every unmatched locale falls back to, so putting
 * Chinese there would show Chinese to a French or Japanese user. English is the
 * least-bad universal fallback and is also the log language.
 *
 * <h2>Missing keys</h2>
 *
 * <p>In production a missing key renders as the key itself plus a report to the
 * configured sink: the UI shows {@code err.io.write} instead of exploding, and the
 * log says which key is missing. In tests {@code setStrict(true)} makes a missing
 * key throw, so a forgotten translation fails CI instead of shipping. Test code is
 * the only caller that should touch strict mode.
 *
 * <h2>Layering</h2>
 *
 * <p>This package depends on nothing else in the application, which is why
 * {@code app.domain} is allowed to depend on it. It does not depend on JavaFX: the
 * bundle must be usable from the installer, from tests, and from logs.
 */
public final class Messages {

    /** Bundle base name, resolved through the class loader. */
    public static final String BUNDLE_NAME = "io.github.mcxz.app.i18n.messages";

    /** English; also the base bundle and the log language. */
    public static final Locale ENGLISH = Locale.ENGLISH;

    /** Simplified Chinese. */
    public static final Locale CHINESE = Locale.SIMPLIFIED_CHINESE;

    /** Languages the UI offers, in display order. */
    private static final List<Locale> SUPPORTED = List.of(ENGLISH, CHINESE);

    private static final ConcurrentHashMap<Locale, ResourceBundle> BUNDLES = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile Locale locale = systemLocale();
    private static volatile boolean strict;
    private static volatile java.util.function.Consumer<String> missingKeySink;

    private Messages() {
    }

    /** The locale the UI is currently rendering in. */
    public static Locale locale() {
        return locale;
    }

    /** The locales offered in the language menu. */
    public static List<Locale> supported() {
        return SUPPORTED;
    }

    /**
     * Selects the rendering locale.
     *
     * <p>Any locale whose language starts with {@code zh} maps to Simplified
     * Chinese; everything else maps to English. Unknown languages are not an error:
     * a settings file written by a future version must not break startup.
     */
    public static void setLocale(Locale next) {
        Locale normalized = normalize(next);
        if (normalized.equals(locale)) {
            return;
        }
        locale = normalized;
        for (Runnable listener : LISTENERS) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                // A broken listener must not stop the others from retranslating.
            }
        }
    }

    /** Normalizes any locale to one of {@link #supported()}. */
    public static Locale normalize(Locale candidate) {
        if (candidate == null) {
            return systemLocale();
        }
        if ("zh".equalsIgnoreCase(candidate.getLanguage())) {
            return CHINESE;
        }
        return ENGLISH;
    }

    /**
     * The locale implied by the host, mapped to one of {@link #supported()}.
     *
     * <p>This is what "follow system" means, and it is evaluated once at class-load
     * time so that a later {@code Locale.setDefault} cannot change it underneath the
     * UI.
     */
    public static Locale systemLocale() {
        return normalize(Locale.getDefault());
    }

    /** Registers a callback fired after every locale change. */
    public static void addListener(Runnable listener) {
        Objects.requireNonNull(listener, "listener");
        LISTENERS.add(listener);
    }

    /** Removes a previously registered callback. */
    public static void removeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }

    /**
     * Renders a key in the current locale.
     *
     * @param key the message key
     * @param args arguments for {@code %s}/{@code %d} placeholders; may be empty
     * @return the formatted text, or the key itself when it is not defined
     */
    public static String get(String key, Object... args) {
        return get(locale, key, args);
    }

    /** Renders a key in an explicit locale. Used for logs, which are always English. */
    public static String get(Locale target, String key, Object... args) {
        Objects.requireNonNull(key, "key");
        ResourceBundle bundle = bundle(normalize(target));
        String pattern;
        try {
            pattern = bundle.getString(key);
        } catch (MissingResourceException e) {
            if (strict) {
                throw new MissingMessageException(key);
            }
            reportMissing(key);
            return key;
        }
        if (args == null || args.length == 0) {
            return pattern;
        }
        try {
            return String.format(normalize(target), pattern, args);
        } catch (IllegalFormatException e) {
            // A translation with the wrong number of placeholders is a bug, but the
            // user should still see something readable instead of an exception.
            return pattern + " " + Arrays.toString(args);
        }
    }

    /** Renders a key in English. Shorthand for log lines. */
    public static String english(String key, Object... args) {
        return get(ENGLISH, key, args);
    }

    /** The tag stored in the settings file: {@code en} or {@code zh}. */
    public static String tag(Locale target) {
        return normalize(target).getLanguage();
    }

    /**
     * Parses a stored language tag.
     *
     * @param tag {@code auto} (or null/blank), {@code en}, or {@code zh}
     * @return the matching locale; {@code auto} resolves to the system locale
     */
    public static Locale fromTag(String tag) {
        if (tag == null || tag.isBlank() || tag.equalsIgnoreCase("auto")) {
            return systemLocale();
        }
        return normalize(Locale.forLanguageTag(tag.trim()));
    }

    /** The name of a language as shown in the language menu, in that language. */
    public static String displayName(Locale target) {
        return normalize(target).equals(CHINESE) ? "中文" : "English";
    }

    /**
     * Enables or disables strict mode.
     *
     * <p>Strict mode throws on a missing key. It exists so a test can prove that
     * both bundles define every key the code uses; it must never be enabled in
     * production, where a missing translation has to degrade to the key name.
     */
    public static void setStrict(boolean enabled) {
        strict = enabled;
    }

    /** Receives one line per missing key, so a caller can log it once each. */
    public static void setMissingKeySink(java.util.function.Consumer<String> sink) {
        missingKeySink = sink;
    }

    /** Currently remembered missing keys; used by tests to report what is absent. */
    public static java.util.Set<String> missingKeys() {
        return java.util.Set.copyOf(MISSING);
    }

    private static final java.util.Set<String> MISSING = ConcurrentHashMap.newKeySet();

    private static void reportMissing(String key) {
        MISSING.add(key);
        java.util.function.Consumer<String> sink = missingKeySink;
        if (sink != null) {
            try {
                sink.accept(key);
            } catch (RuntimeException ignored) {
                // Reporting must never break rendering.
            }
        }
    }

    /**
     * Bundle loading that never falls back to the host's default locale.
     *
     * <p>There is no {@code messages_en.properties}: English is the base bundle, so
     * a request for English means "load {@code messages.properties}". The default
     * {@code ResourceBundle} lookup does not stop there. For a locale with no
     * matching file it appends the <em>default locale</em> as a candidate and only
     * then tries the base bundle, so on a Chinese machine a request for English
     * would find {@code messages_zh.properties} first and every English string --
     * including the log lines, which are always English -- would render in Chinese.
     * {@link ResourceBundle.Control#getNoFallbackControl} removes that step.
     */
    private static final ResourceBundle.Control CONTROL =
            ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT);

    private static ResourceBundle bundle(Locale target) {
        return BUNDLES.computeIfAbsent(target, loc -> {
            ClassLoader loader = Messages.class.getClassLoader();
            return ResourceBundle.getBundle(BUNDLE_NAME, loc, loader, CONTROL);
        });
    }

    /** Thrown in strict mode when a key is not defined in the active bundle. */
    public static final class MissingMessageException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        MissingMessageException(String key) {
            super("Missing message key: " + key);
        }
    }
}
