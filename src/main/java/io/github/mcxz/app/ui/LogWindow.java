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

import io.github.mcxz.app.i18n.Messages;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * The log view, in a window of its own.
 *
 * <p>The main window is a form; a live log is a stream. Sharing one window meant the
 * log took six rows of the form whether or not anything was happening, and the form
 * lost the space permanently. Splitting them gives the form the full height and lets
 * the log be as tall as the user wants it.
 *
 * <h2>Lines survive a closed window</h2>
 *
 * <p>The text is kept in a mirror string, not only in the {@link TextArea}, so a line
 * that arrives while the window is closed is still there when it opens. That keeps
 * the promise the error-handling document makes: the view shows exactly the lines the
 * log file got, and closing the window is not a reason to drop any.
 *
 * <p>The stage itself is created on first {@link #show}, never in the constructor:
 * the window has to be owned by the main stage, and that stage does not exist yet
 * when the controller is built.
 */
final class LogWindow {

    private static final double WIDTH = 780;
    private static final double HEIGHT = 420;
    private static final double MIN_WIDTH = 520;
    private static final double MIN_HEIGHT = 240;

    /**
     * Character ceiling for the view.
     *
     * <p>The file sink keeps everything and rotates at 4 MB; the window only has to
     * stay responsive, so it drops the oldest text past this limit. It trims down to
     * {@link #TRIM_TARGET} so the trim does not run on every single line.
     */
    private static final int MAX_CHARS = 40_000;
    private static final int TRIM_TARGET = 30_000;

    /** Everything ever appended, bounded by {@link #MAX_CHARS}. Source of truth. */
    private final StringBuilder mirror = new StringBuilder();

    private TextArea area;
    private Stage stage;

    /** Appends one already-formatted, already-redacted log line. */
    void append(String line) {
        if (line == null) {
            return;
        }
        mirror.append(line).append(System.lineSeparator());
        if (mirror.length() > MAX_CHARS) {
            mirror.delete(0, mirror.length() - TRIM_TARGET);
            if (area != null) {
                area.setText(mirror.toString());
            }
        } else if (area != null) {
            area.appendText(line + System.lineSeparator());
        }
        if (stage != null && stage.isShowing() && area != null && !area.getText().isEmpty()) {
            scrollToEnd();
        }
    }

    /**
     * Shows the window, creating it the first time.
     *
     * @param owner the main stage, used so the log stays above it and closes with it
     */
    void show(Window owner) {
        if (stage == null) {
            build(owner);
        }
        stage.show();
        stage.toFront();
        scrollToEnd();
    }

    void hide() {
        if (stage != null) {
            stage.hide();
        }
    }

    boolean isShowing() {
        return stage != null && stage.isShowing();
    }

    /** Re-reads the title. The body is log text, never translated. */
    void retranslate() {
        if (stage != null) {
            stage.setTitle(Messages.get("window.log.title"));
        }
    }

    void close() {
        if (stage != null) {
            stage.close();
        }
    }

    /** Full text, for tests and for a future "copy all" action. */
    String text() {
        return mirror.toString();
    }

    private void build(Window owner) {
        area = new TextArea(mirror.toString());
        area.setEditable(false);
        area.setWrapText(false);
        area.getStyleClass().add("log-area");

        BorderPane root = new BorderPane(area);
        root.getStyleClass().add("log-root");
        root.setPadding(new Insets(8));

        stage = new Stage();
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.setScene(new Scene(root, WIDTH, HEIGHT));
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);
        // Hiding rather than destroying: a new Stage would lose the title, the size
        // the user dragged to, and the position on screen.
        stage.setOnCloseRequest(event -> {
            event.consume();
            stage.hide();
        });
        retranslate();
    }

    private void scrollToEnd() {
        if (area == null) {
            return;
        }
        area.positionCaret(area.getLength());
        area.setScrollTop(Double.MAX_VALUE);
    }
}
