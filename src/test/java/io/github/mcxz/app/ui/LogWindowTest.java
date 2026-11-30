/*
 * MCXZ -- Minecraft Java Edition installer
 * Copyright (C) 2026 MCXZ contributors
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License only.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */

package io.github.mcxz.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests the part of {@link LogWindow} that does not need a JavaFX toolkit.
 *
 * <p>The window itself needs the FX thread and a real {@code Stage}, which a plain
 * unit test cannot provide, but the line buffer does not: until {@code show()} is
 * called there is no {@code TextArea} and no {@code Stage}, so {@code append} only
 * touches the mirror. That is also the property worth testing — it is what lets a
 * line logged before the user ever opens the window still be there afterwards.
 *
 * <p>Every test here therefore deliberately avoids calling {@code show()}.
 */
class LogWindowTest {

    @Test
    @DisplayName("lines are buffered before the window is ever shown")
    void buffersLinesBeforeTheWindowExists() {
        LogWindow window = new LogWindow();

        window.append("12:00:00 I [main] first");
        window.append("12:00:01 I [main] second");

        assertTrue(window.text().contains("first"), window.text());
        assertTrue(window.text().contains("second"), window.text());
    }

    @Test
    @DisplayName("the buffer keeps insertion order")
    void keepsInsertionOrder() {
        LogWindow window = new LogWindow();

        for (int i = 0; i < 5; i++) {
            window.append("line " + i);
        }

        String text = window.text();
        int first = text.indexOf("line 0");
        int last = text.indexOf("line 4");
        assertTrue(first >= 0 && last > first, "expected in-order lines but got: " + text);
    }

    @Test
    @DisplayName("one line in, one line out, with the platform separator")
    void appendsExactlyOneLinePerCall() {
        LogWindow window = new LogWindow();

        window.append("only line");

        // A trailing separator is expected; nothing else should be added, because the
        // whole point is that the window shows the file's own bytes.
        assertEquals("only line" + System.lineSeparator(), window.text());
    }

    @Test
    @DisplayName("a null line is ignored rather than rendered as \"null\"")
    void ignoresNullLines() {
        LogWindow window = new LogWindow();

        window.append(null);

        assertEquals("", window.text());
    }

    @Test
    @DisplayName("the buffer is bounded, and it drops the oldest lines, not the newest")
    void keepsTheNewestLinesWithinTheBound() {
        LogWindow window = new LogWindow();
        // Well past the 40_000 character ceiling, with fat lines so the test stays fast.
        String filler = "x".repeat(200);
        for (int i = 0; i < 400; i++) {
            window.append("line " + i + " " + filler);
        }

        String text = window.text();
        assertTrue(text.length() <= 40_000, "buffer must stay bounded but was " + text.length());
        assertTrue(text.contains("line 399 "), "the newest line must survive");
        assertFalse(text.contains("line 0 " + filler), "the oldest lines must be dropped");
    }

    @Test
    @DisplayName("an unshown window reports that it is not showing")
    void unshownWindowIsNotShowing() {
        assertFalse(new LogWindow().isShowing());
    }

    @Test
    @DisplayName("clear removes buffered lines so subsequent appends start fresh")
    void clearRemovesBufferedLines() {
        LogWindow window = new LogWindow();
        window.append("first");
        window.append("second");
        window.clear();
        assertEquals("", window.text());

        window.append("after");
        assertEquals("after" + System.lineSeparator(), window.text());
    }
}
