package io.github.mcxz.app.domain;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.i18n.Messages;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests for the three-way download source choice.
 *
 * <p>These matter because the mode is a user preference that has to reach three
 * different layers consistently: metadata lookups, the download engine's URL
 * ordering, and the settings file. A mode that only affected one of them would
 * look like it worked while silently ignoring the setting.
 */
class SourceModeTest {

    @AfterEach
    void restoreLocale() {
        Messages.setLocale(Messages.fromTag("en"));
    }

    @Test
    @DisplayName("auto and mirror-first use mirrors for metadata, official-first does not")
    void metadataPreference() {
        assertAll(
                () -> assertTrue(SourceMode.AUTO.prefersMirrorMetadata(),
                        "auto must be allowed to choose a mirror per route"),
                () -> assertTrue(SourceMode.MIRROR_FIRST.prefersMirrorMetadata(),
                        "mirror-first must consult the mirror before the vendor host"),
                () -> assertFalse(SourceMode.OFFICIAL_FIRST.prefersMirrorMetadata(),
                        "official-first must reach the vendor host before any mirror"));
    }

    @Test
    @DisplayName("every mode has a display name in both languages")
    void everyModeIsTranslatable() {
        for (SourceMode mode : SourceMode.values()) {
            Messages.setLocale(Messages.ENGLISH);
            String english = mode.displayName();
            Messages.setLocale(Messages.CHINESE);
            String chinese = mode.displayName();
            assertAll(
                    () -> assertFalse(english.isBlank(), mode + " needs an English label"),
                    () -> assertFalse(chinese.isBlank(), mode + " needs a Chinese label"),
                    () -> assertFalse(english.equals(mode.messageKey()),
                            mode + " must resolve, not fall back to its key"),
                    () -> assertFalse(chinese.equals(mode.messageKey()),
                            mode + " must resolve in Chinese too"));
        }
    }

    @Test
    @DisplayName("the Chinese and English labels actually differ")
    void labelsAreTranslated() {
        Messages.setLocale(Messages.ENGLISH);
        String english = SourceMode.OFFICIAL_FIRST.displayName();
        Messages.setLocale(Messages.CHINESE);
        String chinese = SourceMode.OFFICIAL_FIRST.displayName();
        // Identical strings would mean the Chinese bundle simply repeats English,
        // which is the failure mode a key-only test cannot catch.
        assertFalse(english.equals(chinese),
                "expected a Chinese label, got the English one twice: " + english);
    }

    @Test
    @DisplayName("a stored name round-trips, ignoring case and padding")
    void fromNameRoundTrips() {
        for (SourceMode mode : SourceMode.values()) {
            assertAll(
                    () -> assertEquals(mode, SourceMode.fromName(mode.name())),
                    () -> assertEquals(mode, SourceMode.fromName("  " + mode.name() + "  ")),
                    () -> assertEquals(mode, SourceMode.fromName(mode.name().toLowerCase(Locale.ROOT))));
        }
    }

    @Test
    @DisplayName("an unknown or missing stored name falls back to auto rather than failing")
    void unknownFallsBackToAuto() {
        // A settings file written by a newer build, or hand-edited, must not stop
        // the application from starting; the safest fallback is the default mode.
        assertAll(
                () -> assertEquals(SourceMode.AUTO, SourceMode.fromName(null)),
                () -> assertEquals(SourceMode.AUTO, SourceMode.fromName("")),
                () -> assertEquals(SourceMode.AUTO, SourceMode.fromName("   ")),
                () -> assertEquals(SourceMode.AUTO, SourceMode.fromName("turbo")),
                () -> assertEquals(SourceMode.AUTO, SourceMode.fromName("MIRROR")));
    }
}
