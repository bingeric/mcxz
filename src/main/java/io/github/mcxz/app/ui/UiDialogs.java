package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.i18n.Messages;
import java.awt.Desktop;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Dialog and desktop-integration helpers for the JavaFX UI.
 */
final class UiDialogs {

    private static volatile boolean darkTheme;

    private UiDialogs() {
    }

    static void setDarkTheme(boolean dark) {
        darkTheme = dark;
    }

    static boolean isDarkTheme() {
        return darkTheme;
    }

    static void applyThemeClass(javafx.scene.Node node, boolean dark) {
        if (node == null) {
            return;
        }
        if (dark) {
            if (!node.getStyleClass().contains("dark")) {
                node.getStyleClass().add("dark");
            }
        } else {
            node.getStyleClass().remove("dark");
        }
    }

    static void showDirectoryUnavailable(Window owner) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        initAlert(alert, owner, Messages.get("dialog.noDirectory.title"), null);
        alert.setContentText(Messages.get("dialog.noDirectory.body"));
        alert.showAndWait();
    }

    static boolean confirmInstall(
            Window owner,
            InstallPlan plan,
            List<Note> warnings,
            boolean versionExists,
            boolean includeCompanionApi,
            String companionApiLabel) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        initAlert(
                alert,
                owner,
                Messages.get("dialog.confirm.title"),
                Messages.get("dialog.confirm.header", plan.versionId()));

        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(8);
        ColumnConstraints keyCol = new ColumnConstraints();
        keyCol.setMinWidth(110);
        ColumnConstraints valCol = new ColumnConstraints();
        valCol.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(keyCol, valCol);

        int row = 0;
        addSummaryRow(grid, row++, Messages.get("dialog.confirm.version"), plan.versionId());
        addSummaryRow(
                grid,
                row++,
                Messages.get("dialog.confirm.directory"),
                plan.gameDirectory().toAbsolutePath().normalize().toString());
        addSummaryRow(
                grid,
                row++,
                Messages.get("dialog.confirm.isolation"),
                plan.isolated()
                        ? Messages.get("dialog.confirm.isolationOn")
                        : Messages.get("dialog.confirm.isolationOff"));

        String loaderText = plan.loader().isModLoader()
                ? plan.loader().displayName() + " " + plan.loaderVersion()
                : plan.loader().displayName();
        addSummaryRow(grid, row++, Messages.get("dialog.confirm.loader"), loaderText);

        if (includeCompanionApi && companionApiLabel != null && !companionApiLabel.isBlank()) {
            addSummaryRow(grid, row++, Messages.get("dialog.confirm.companionApi"), companionApiLabel);
        }

        String fileCountText = Messages.get("dialog.confirm.files", plan.files().size());
        long bytes = plan.totalDownloadBytes();
        String downloadText = bytes > 0
                ? fileCountText + " (" + InstallProgress.formatBytes(bytes) + ")"
                : fileCountText;
        addSummaryRow(grid, row++, Messages.get("dialog.confirm.download"), downloadText);

        VBox content = new VBox(12, grid);
        content.setPadding(new Insets(4, 0, 4, 0));

        if (versionExists) {
            Label warn = new Label(Messages.get("dialog.confirm.overwriteWarning", plan.versionId()));
            warn.setWrapText(true);
            warn.getStyleClass().add("dialog-warning");
            content.getChildren().add(warn);
        }

        if (warnings != null && !warnings.isEmpty()) {
            StringBuilder notesText = new StringBuilder();
            notesText.append(Messages.get("dialog.confirm.warnings")).append('\n');
            for (Note note : warnings) {
                notesText.append("\u2022 ").append(note.describe()).append('\n');
            }
            Label notesLabel = new Label(notesText.toString().trim());
            notesLabel.setWrapText(true);
            notesLabel.getStyleClass().add("muted");
            content.getChildren().add(notesLabel);
        }

        Label question = new Label(Messages.get("dialog.confirm.question"));
        question.getStyleClass().add("summary-question");
        content.getChildren().add(question);

        alert.getDialogPane().setContent(content);
        alert.getDialogPane().setPrefWidth(540);
        Optional<ButtonType> result = alert.showAndWait();
        return result.isPresent() && result.get() == ButtonType.OK;
    }

    static void showInstallComplete(
            Window owner,
            String versionId,
            Path gameDirectory,
            int fileCount,
            List<Note> notes) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        initAlert(
                alert,
                owner,
                Messages.get("dialog.done.title"),
                Messages.get("dialog.done.body", versionId));

        VBox content = new VBox(8);
        content.setPadding(new Insets(4, 0, 4, 0));

        Label dirLabel = new Label(
                Messages.get("dialog.done.directory") + " " + gameDirectory.toAbsolutePath().normalize());
        dirLabel.setWrapText(true);
        Label filesLabel = new Label(Messages.get("dialog.done.files", fileCount));
        Label hintLabel = new Label(Messages.get("dialog.done.hint"));
        hintLabel.setWrapText(true);
        hintLabel.getStyleClass().add("muted");
        content.getChildren().addAll(dirLabel, filesLabel, hintLabel);

        if (notes != null && !notes.isEmpty()) {
            StringBuilder sb = new StringBuilder(Messages.get("dialog.done.warnings")).append('\n');
            for (Note note : notes) {
                sb.append("\u2022 ").append(note.describe()).append('\n');
            }
            Label notesLabel = new Label(sb.toString().trim());
            notesLabel.setWrapText(true);
            notesLabel.getStyleClass().add("muted");
            content.getChildren().add(notesLabel);
        }

        ButtonType openDirButton = new ButtonType(
                Messages.get("app.button.openDirectory.action"),
                ButtonBar.ButtonData.LEFT);
        alert.getButtonTypes().setAll(openDirButton, ButtonType.OK);
        alert.getDialogPane().setContent(content);
        alert.getDialogPane().setPrefWidth(520);

        Optional<ButtonType> chosen = alert.showAndWait();
        if (chosen.isPresent() && chosen.get() == openDirButton) {
            openDirectory(owner, gameDirectory);
        }
    }

    static void showAppError(Window owner, String title, String header, AppError error) {
        StringBuilder body = new StringBuilder(error.describe());
        if (error.type().isUserActionable()) {
            body.append("\n\n").append(Messages.get("hint.userActionable"));
        } else if (error.type().isRetryable()) {
            body.append("\n\n").append(Messages.get("hint.retryable"));
        }
        showError(owner, title, header, body.toString(), error.detail());
    }

    static void showError(Window owner, String title, String header, String body, String detail) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        initAlert(alert, owner, title, header);
        alert.setContentText(body);

        if (detail != null && !detail.isBlank()) {
            TextArea area = new TextArea(detail);
            area.setEditable(false);
            area.setWrapText(true);
            area.setPrefRowCount(6);
            area.getStyleClass().add("log-area");
            alert.getDialogPane().setExpandableContent(area);
        }
        alert.getDialogPane().setPrefWidth(520);
        alert.showAndWait();
    }

    static void openDirectory(Window owner, Path directory) {
        if (directory == null) {
            return;
        }
        Path target = directory.toAbsolutePath().normalize();
        Thread worker = new Thread(() -> {
            try {
                if (!Files.exists(target)) {
                    Files.createDirectories(target);
                }
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(target.toFile());
                    return;
                }
                String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
                ProcessBuilder pb = os.contains("win")
                        ? new ProcessBuilder("explorer.exe", target.toString())
                        : os.contains("mac")
                                ? new ProcessBuilder("open", target.toString())
                                : new ProcessBuilder("xdg-open", target.toString());
                pb.start();
            } catch (IOException | RuntimeException e) {
                Platform.runLater(() -> showError(
                        owner,
                        Messages.get("dialog.error.title"),
                        null,
                        Messages.get("dialog.openDirectory.failed", target.toString()),
                        e.getMessage()));
            }
        }, "mcxz-open-dir");
        worker.setDaemon(true);
        worker.start();
    }

    static boolean confirmDeleteVersion(Window owner, InstalledVersion version) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        initAlert(
                alert,
                owner,
                Messages.get("dialog.delete.title"),
                Messages.get("dialog.delete.header", version.id()));

        VBox content = new VBox(10);
        content.setPadding(new Insets(4, 0, 4, 0));

        Label body = new Label(Messages.get(
                "dialog.delete.body",
                version.versionDirectory().toAbsolutePath().normalize().toString()));
        body.setWrapText(true);
        content.getChildren().add(body);

        if (version.hasSaves()) {
            Label warn = new Label(Messages.get("dialog.delete.savesWarning"));
            warn.setWrapText(true);
            warn.getStyleClass().add("dialog-warning");
            content.getChildren().add(warn);
        }

        ButtonType deleteType = new ButtonType(
                Messages.get("dialog.delete.confirm"), ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(deleteType, ButtonType.CANCEL);
        alert.getDialogPane().setContent(content);
        alert.getDialogPane().setPrefWidth(520);

        javafx.scene.Node deleteNode = alert.getDialogPane().lookupButton(deleteType);
        if (deleteNode != null) {
            deleteNode.getStyleClass().add("button-cancel");
        }

        Optional<ButtonType> result = alert.showAndWait();
        return result.isPresent() && result.get() == deleteType;
    }

    static void applyStylesheet(DialogPane pane) {
        URL css = UiDialogs.class.getResource("/io/github/mcxz/app/ui/mcxz.css");
        if (css != null) {
            String url = css.toExternalForm();
            if (!pane.getStylesheets().contains(url)) {
                pane.getStylesheets().add(url);
            }
        }
        applyThemeClass(pane, darkTheme);
    }

    private static void initAlert(Alert alert, Window owner, String title, String header) {
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle(title);
        alert.setHeaderText(header);
        applyStylesheet(alert.getDialogPane());
    }

    private static void addSummaryRow(GridPane grid, int row, String label, String value) {
        Label k = new Label(label);
        k.getStyleClass().add("muted");
        Label v = new Label(value == null ? "" : value);
        v.setWrapText(true);
        grid.add(k, 0, row);
        grid.add(v, 1, row);
    }
}
