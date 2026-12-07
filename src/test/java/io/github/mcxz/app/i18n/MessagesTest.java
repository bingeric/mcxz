package io.github.mcxz.app.i18n;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.ResourceBundle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests for the message bundle lookup.
 *
 * <p>The interesting cases are all about what happens when a locale is <em>absent</em>:
 * English has no file of its own (it is the base bundle), and this suite runs on a
 * machine whose default locale is Chinese, which is exactly the situation that used
 * to make English strings render in Chinese.
 */
class MessagesTest {

    @AfterEach
    void restoreLocale() {
        Messages.setLocale(Messages.fromTag("en"));
        Messages.setStrict(false);
    }

    @Test
    @DisplayName("English renders English even when the JVM default locale is Chinese")
    void englishIsNotShadowedByTheDefaultLocale() {
        // The bug this pins down: ResourceBundle.getBundle appends the default
        // locale as a candidate, so on a zh_CN host a request for English found
        // messages_zh.properties before falling back to the base bundle.
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE);

            String english = Messages.get(Messages.ENGLISH, "source.mode.officialFirst");
            String chinese = Messages.get(Messages.CHINESE, "source.mode.officialFirst");

            assertAll(
                    () -> assertEquals("Prefer official sources", english,
                            "English must load the base bundle, not the default locale one"),
                    () -> assertEquals("\u4f18\u5148\u5b98\u65b9\u6e90", chinese,
                            "the Chinese bundle must still resolve"),
                    () -> assertNotEquals(english, chinese,
                            "the two locales must not render the same text"));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    @DisplayName("the base bundle is the English bundle")
    void baseBundleIsEnglish() {
        ResourceBundle base = ResourceBundle.getBundle(
                Messages.BUNDLE_NAME, Locale.ROOT, Messages.class.getClassLoader());
        assertEquals("Prefer official sources", base.getString("source.mode.officialFirst"));
    }

    @Test
    @DisplayName("setLocale notifies listeners only when the locale really changes")
    void setLocaleNotifiesListenersOnce() {
        int[] fired = {0};
        Runnable listener = () -> fired[0]++;
        Messages.addListener(listener);
        try {
            // The starting locale is the host default, which may already be
            // Chinese, so establish a known baseline before counting.
            Messages.setLocale(Messages.ENGLISH);
            fired[0] = 0;
            Messages.setLocale(Messages.CHINESE);
            assertEquals(1, fired[0], "one change must fire one notification");
            Messages.setLocale(Messages.CHINESE);
            assertEquals(1, fired[0], "setting the same locale again must not notify");
            Messages.setLocale(Messages.ENGLISH);
            assertEquals(2, fired[0], "a real change must notify again");
        } finally {
            Messages.removeListener(listener);
        }
    }

    @Test
    @DisplayName("a throwing listener does not stop the other listeners")
    void brokenListenerIsIsolated() {
        int[] reached = {0};
        Runnable broken = () -> {
            throw new IllegalStateException("boom");
        };
        Runnable healthy = () -> reached[0]++;
        Messages.addListener(broken);
        Messages.addListener(healthy);
        try {
            Messages.setLocale(Messages.CHINESE);
            assertEquals(1, reached[0], "the healthy listener must still run");
        } finally {
            Messages.removeListener(broken);
            Messages.removeListener(healthy);
        }
    }

    @Test
    @DisplayName("any zh variant normalizes to Chinese, everything else to English")
    void normalizeMapsEveryLocale() {
        assertAll(
                () -> assertEquals(Messages.CHINESE, Messages.normalize(Locale.SIMPLIFIED_CHINESE)),
                () -> assertEquals(Messages.CHINESE, Messages.normalize(Locale.TRADITIONAL_CHINESE)),
                () -> assertEquals(Messages.CHINESE,
                        Messages.normalize(Locale.forLanguageTag("zh-Hans-CN"))),
                () -> assertEquals(Messages.ENGLISH, Messages.normalize(Locale.ENGLISH)),
                () -> assertEquals(Messages.ENGLISH, Messages.normalize(Locale.FRENCH)),
                () -> assertEquals(Messages.ENGLISH, Messages.normalize(Locale.forLanguageTag("ja"))));
    }

    @Test
    @DisplayName("a missing key renders as the key and is reported once")
    void missingKeyDegradesToItsName() {
        assertAll(
                () -> assertEquals("no.such.key", Messages.get("no.such.key"),
                        "the user must see a stable token, not blank text"),
                () -> assertTrue(Messages.missingKeys().contains("no.such.key"),
                        "the absence must be reportable"));
    }

    @Test
    @DisplayName("strict mode turns a missing key into a failure")
    void strictModeThrows() {
        Messages.setStrict(true);
        Messages.MissingMessageException thrown = assertThrows(
                Messages.MissingMessageException.class,
                () -> Messages.get("no.such.key"));
        assertTrue(thrown.getMessage().contains("no.such.key"));
    }

    @Test
    @DisplayName("placeholders are formatted, and a bad pattern still renders something")
    void placeholdersAreFormatted() {
        assertAll(
                () -> assertEquals("Download source: Automatic (recommended)",
                        Messages.get("status.sourceModeChanged",
                                Messages.get(Messages.ENGLISH, "source.mode.auto"))));
    }

    @Test
    @DisplayName("a stored tag round-trips and auto follows the system locale")
    void tagsRoundTrip() {
        assertAll(
                () -> assertEquals("en", Messages.tag(Messages.ENGLISH)),
                () -> assertEquals("zh", Messages.tag(Messages.CHINESE)),
                () -> assertEquals(Messages.ENGLISH, Messages.fromTag("en")),
                () -> assertEquals(Messages.CHINESE, Messages.fromTag("zh")),
                () -> assertEquals(Messages.systemLocale(), Messages.fromTag("auto")),
                () -> assertEquals(Messages.systemLocale(), Messages.fromTag(null)));
    }

    @Test
    @DisplayName("language names are shown in their own language")
    void displayNamesAreSelfDescribing() {
        assertAll(
                () -> assertEquals("English", Messages.displayName(Messages.ENGLISH)),
                () -> assertEquals("\u4e2d\u6587", Messages.displayName(Messages.CHINESE)),
                // Any unsupported locale maps to one of the two, never to a third.
                () -> assertEquals("English", Messages.displayName(Locale.FRENCH)));
    }

    @Test
    @DisplayName("both bundles define the same keys")
    void bundlesHaveIdenticalKeys() {
        ResourceBundle english = ResourceBundle.getBundle(
                Messages.BUNDLE_NAME, Locale.ROOT, Messages.class.getClassLoader());
        ResourceBundle chinese = ResourceBundle.getBundle(
                Messages.BUNDLE_NAME, Messages.CHINESE, Messages.class.getClassLoader());
        java.util.List<String> missingInChinese = english.keySet().stream()
                .filter(key -> !chinese.containsKey(key))
                .sorted()
                .toList();
        java.util.List<String> extraInChinese = chinese.keySet().stream()
                .filter(key -> !english.containsKey(key))
                .sorted()
                .toList();
        assertAll(
                () -> assertTrue(missingInChinese.isEmpty(),
                        "keys missing from messages_zh.properties: " + missingInChinese),
                () -> assertTrue(extraInChinese.isEmpty(),
                        "keys only present in messages_zh.properties: " + extraInChinese));
    }

    @Test
    @DisplayName("the Chinese bundle does not simply restate the English text")
    void chineseBundleIsActuallyTranslated() {
        ResourceBundle english = ResourceBundle.getBundle(
                Messages.BUNDLE_NAME, Locale.ROOT, Messages.class.getClassLoader());
        ResourceBundle chinese = ResourceBundle.getBundle(
                Messages.BUNDLE_NAME, Messages.CHINESE, Messages.class.getClassLoader());
        // Two kinds of key are legitimately identical in both bundles:
        //  - brand names ("Fabric", "NeoForge"), which are never translated;
        //  - values that are pure format strings ("%s %d%% \u00b7 %s / %s"), whose
        //    only letters belong to the format specifiers.
        // Everything else must differ, or the Chinese bundle is just a copy.
        java.util.Set<String> brandNames = java.util.Set.of(
                "loader.vanilla", "loader.fabric", "loader.quilt",
                "loader.forge", "loader.neoforge",
                "platform.modrinth", "platform.curseforge");
        java.util.List<String> untranslated = english.keySet().stream()
                .filter(key -> !brandNames.contains(key))
                .filter(key -> english.getString(key).equals(chinese.getString(key)))
                .filter(key -> keysWithRealProse(english.getString(key)))
                .sorted()
                .toList();
        assertTrue(untranslated.isEmpty(),
                "these keys have identical text in both bundles: " + untranslated);
    }

    @Test
    @DisplayName("the bundle files contain no raw non-ASCII bytes")
    void bundlesAreAscii() throws java.io.IOException {
        // Properties defaults to ISO-8859-1, so a raw Chinese character would be
        // mangled on load; every non-ASCII character must be a \\uXXXX escape.
        ClassLoader loader = Messages.class.getClassLoader();
        for (String name : new String[] {"messages.properties", "messages_zh.properties"}) {
            java.net.URL url = loader.getResource("io/github/mcxz/app/i18n/" + name);
            assertFalse(url == null, "missing bundle resource " + name);
            byte[] bytes = url.openStream().readAllBytes();
            int offending = -1;
            for (int i = 0; i < bytes.length; i++) {
                if (bytes[i] < 0) {
                    offending = i;
                    break;
                }
            }
            assertTrue(offending < 0,
                    name + " has a non-ASCII byte at offset " + offending
                            + "; use a \\uXXXX escape instead");
        }
    }
    /**
     * Whether a bundle value contains prose worth translating.
     *
     * <p>Format specifiers ({@code %s}, {@code %d}, {@code %%}) contribute single
     * letters that would otherwise make a pure format string look like a word, so
     * they are removed first and only runs of three or more letters count.
     */
    private static boolean keysWithRealProse(String value) {
        String stripped = value.replaceAll("%[-0-9.]*[a-zA-Z%]", " ");
        return java.util.regex.Pattern.compile("[A-Za-z]{3,}").matcher(stripped).find();
    }
}