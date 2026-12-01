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
import io.github.mcxz.app.runtime.UserConfig;
import java.net.URL;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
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

    private BorderPane rootPane;
    private TextArea area;
    private Stage stage;
    private Button copyButton;
    private Button openDirButton;
    private Button clearButton;
    private CheckBox autoScrollBox;
    private Label statusLabel;
    private boolean autoScroll = true;
    private boolean darkTheme;
    private Runnable onVisibilityChanged;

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
        if (autoScroll && stage != null && stage.isShowing() && area != null && !area.getText().isEmpty()) {
            scrollToEnd();
        }
        if (statusLabel != null && !statusLabel.getText().isEmpty()) {
            statusLabel.setText("");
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

    void setOnVisibilityChanged(Runnable listener) {
        this.onVisibilityChanged = listener;
    }

    void setDarkTheme(boolean dark) {
        this.darkTheme = dark;
        UiDialogs.applyThemeClass(rootPane, dark);
    }

    /** Clears the in-window buffer without touching the on-disk log file. */
    void clear() {
        mirror.setLength(0);
        if (area != null) {
            area.clear();
        }
        if (statusLabel != null) {
            statusLabel.setText("");
        }
    }

    /** Re-reads the title and toolbar labels. The body is log text, never translated. */
    void retranslate() {
        if (stage != null) {
            stage.setTitle(Messages.get("window.log.title"));
        }
        if (copyButton != null) {
            copyButton.setText(Messages.get("log.button.copy"));
        }
        if (openDirButton != null) {
            openDirButton.setText(Messages.get("log.button.openDir"));
        }
        if (clearButton != null) {
            clearButton.setText(Messages.get("log.button.clear"));
        }
        if (autoScrollBox != null) {
            autoScrollBox.setText(Messages.get("log.toggle.autoScroll"));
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

        copyButton = new Button();
        copyButton.getStyleClass().addAll("button-small", "button-secondary");
        copyButton.setOnAction(e -> copyAll());

        openDirButton = new Button();
        openDirButton.getStyleClass().addAll("button-small", "button-secondary");
        openDirButton.setOnAction(e -> openLogDirectory());

        clearButton = new Button();
        clearButton.getStyleClass().addAll("button-small", "button-secondary");
        clearButton.setOnAction(e -> clear());

        autoScrollBox = new CheckBox();
        autoScrollBox.setSelected(autoScroll);
        autoScrollBox.selectedProperty().addListener((obs, oldV, newV) -> {
            autoScroll = newV;
            if (newV && area != null) {
                area.positionCaret(area.getLength());
            }
        });

        statusLabel = new Label();
        statusLabel.getStyleClass().add("muted");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox toolbar = new HBox(8, copyButton, openDirButton, clearButton, spacer, statusLabel, autoScrollBox);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("log-toolbar");

        BorderPane root = new BorderPane(area);
        root.setTop(toolbar);
        root.getStyleClass().add("log-root");
        root.setPadding(new Insets(10));
        this.rootPane = root;
        UiDialogs.applyThemeClass(rootPane, darkTheme);

        stage = new Stage();
        if (owner != null) {
            stage.initOwner(owner);
        }
        Scene scene = new Scene(root, WIDTH, HEIGHT);
        URL css = LogWindow.class.getResource("/io/github/mcxz/app/ui/mcxz.css");
        if (css != null) {
            scene.getStylesheets().add(css.toExternalForm());
        }
        stage.setScene(scene);
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);
        // Hiding rather than destroying: a new Stage would lose the title, the size
        // the user dragged to, and the position on screen.
        stage.setOnCloseRequest(event -> {
            event.consume();
            stage.hide();
        });
        stage.showingProperty().addListener((obs, oldV, newV) -> {
            if (onVisibilityChanged != null) {
                onVisibilityChanged.run();
            }
        });
        retranslate();
    }

    private void copyAll() {
        ClipboardContent content = new ClipboardContent();
        content.putString(mirror.toString());
        Clipboard.getSystemClipboard().setContent(content);
        if (statusLabel != null) {
            statusLabel.setText(Messages.get("log.status.copied"));
        }
    }

    private void openLogDirectory() {
        UiDialogs.openDirectory(stage, UserConfig.defaultDirectory().resolve("logs"));
    }

    private void scrollToEnd() {
        if (area == null) {
            return;
        }
        area.positionCaret(area.getLength());
        area.setScrollTop(Double.MAX_VALUE);
    }
}
