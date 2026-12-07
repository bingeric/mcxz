package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppService;
import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.modpack.ModpackInstaller;
import io.github.mcxz.app.resource.DependencyResolver;
import io.github.mcxz.app.resource.ManualDownloadItem;
import io.github.mcxz.app.resource.PlatformId;
import io.github.mcxz.app.resource.ResourceProject;
import io.github.mcxz.app.resource.ResourceType;
import io.github.mcxz.app.resource.ResourceVersion;
import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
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

    /** Choice returned from {@link #chooseResourceVersion}. */
    record ResourceInstallChoice(
            ResourceVersion primaryVersion,
            List<ResourceVersion.FileEntry> filesToDownload,
            String customVersionName) {
    }

    /**
     * Prompts the user to pick a compatible release of {@code project}, resolves
     * required dependencies asynchronously with opt-out checkboxes, and returns
     * the confirmed selection.
     */
    static Optional<ResourceInstallChoice> chooseResourceVersion(
            Window owner,
            AppService service,
            ExecutorService worker,
            ResourceProject project,
            List<ResourceVersion> versions,
            String filterMcVersion,
            LoaderId filterLoader,
            Path destinationPreview) {

        if (versions == null || versions.isEmpty()) {
            Alert empty = new Alert(Alert.AlertType.INFORMATION);
            initAlert(empty, owner,
                    Messages.get("dialog.resourceVersion.title"),
                    Messages.get("dialog.resourceVersion.header", project.title(), project.type().displayName()));
            empty.setContentText(Messages.get("dialog.resourceVersion.noVersions"));
            empty.showAndWait();
            return Optional.empty();
        }

        Dialog<ResourceInstallChoice> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle(Messages.get("dialog.resourceVersion.title"));
        dialog.setHeaderText(Messages.get(
                "dialog.resourceVersion.header", project.title(), project.type().displayName()));
        applyStylesheet(dialog.getDialogPane());

        boolean isModpack = project.type() == ResourceType.MODPACK;
        ButtonType confirmType = new ButtonType(
                Messages.get(isModpack
                        ? "dialog.resourceVersion.installPackButton"
                        : "dialog.resourceVersion.downloadButton"),
                ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().setAll(confirmType, ButtonType.CANCEL);

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault());
        java.util.function.Function<ResourceVersion, String> versionFormatter = v -> {
            StringBuilder sb = new StringBuilder(v.name());
            if (!v.versionNumber().isEmpty() && !v.name().contains(v.versionNumber())) {
                sb.append(" [").append(v.versionNumber()).append(']');
            }
            if (!v.versionType().equalsIgnoreCase("release")) {
                sb.append(" (").append(v.versionType()).append(')');
            }
            if (v.datePublished() != null) {
                sb.append(" \u00b7 ").append(fmt.format(v.datePublished()));
            }
            v.primaryFile().ifPresent(f -> {
                if (f.integrity().hasSize()) {
                    sb.append(" \u00b7 ").append(InstallProgress.formatBytes(f.integrity().size()));
                }
            });
            return sb.toString();
        };

        ComboBox<ResourceVersion> versionBox = new ComboBox<>(FXCollections.observableArrayList(versions));
        versionBox.setMaxWidth(Double.MAX_VALUE);
        versionBox.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(ResourceVersion item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : versionFormatter.apply(item));
            }
        });
        versionBox.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(ResourceVersion item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : versionFormatter.apply(item));
            }
        });

        Label selectLabel = new Label(Messages.get("dialog.resourceVersion.selectPrompt"));
        VBox content = new VBox(10, selectLabel, versionBox);
        content.setPadding(new Insets(4, 0, 4, 0));

        TextField packNameField = new TextField();
        Label packNameHint = new Label();
        packNameHint.getStyleClass().add("hint-error");
        packNameHint.setVisible(false);
        packNameHint.setManaged(false);
        if (isModpack) {
            Label nameLabel = new Label(Messages.get("dialog.resourceVersion.versionNameLabel"));
            packNameField.setPromptText(project.title());
            content.getChildren().addAll(nameLabel, packNameField, packNameHint);
        } else if (destinationPreview != null) {
            Label destLabel = new Label(Messages.get(
                    "dialog.resourceVersion.targetDir",
                    destinationPreview.toAbsolutePath().normalize().toString()));
            destLabel.getStyleClass().add("hint-path");
            destLabel.setWrapText(true);
            content.getChildren().add(destLabel);
        }

        Label depHeader = new Label(Messages.get("dialog.resourceVersion.dependencies"));
        depHeader.getStyleClass().add("muted");
        VBox depBox = new VBox(6);
        Map<CheckBox, ResourceVersion.FileEntry> depChecks = new LinkedHashMap<>();
        AtomicLong depGen = new AtomicLong();

        if (!isModpack) {
            content.getChildren().addAll(depHeader, depBox);
        }

        if (!project.webUrl().isEmpty()) {
            Button webBtn = new Button(Messages.get("dialog.resourceVersion.openWeb"));
            webBtn.getStyleClass().addAll("button-secondary", "button-small");
            webBtn.setOnAction(e -> openUrl(owner, project.webUrl()));
            content.getChildren().add(webBtn);
        }

        javafx.scene.Node okButton = dialog.getDialogPane().lookupButton(confirmType);
        if (okButton != null) {
            okButton.getStyleClass().add("button-primary");
        }

        Runnable validatePackName = () -> {
            if (!isModpack || okButton == null) {
                return;
            }
            String text = packNameField.getText() == null ? "" : packNameField.getText().trim();
            boolean valid = text.isEmpty() || GameDirectory.isValidVersionId(text);
            okButton.setDisable(!valid);
            packNameHint.setVisible(!valid);
            packNameHint.setManaged(!valid);
            if (!valid) {
                packNameHint.setText(Messages.get("app.hint.customVersionName.invalid"));
            }
        };
        packNameField.textProperty().addListener((obs, oldV, newV) -> validatePackName.run());

        Runnable loadDepsForSelected = () -> {
            if (isModpack) {
                return;
            }
            ResourceVersion chosen = versionBox.getValue();
            depChecks.clear();
            depBox.getChildren().clear();
            if (chosen == null) {
                return;
            }
            boolean hasRequired = chosen.dependencies().stream()
                    .anyMatch(d -> d.kind() == ResourceVersion.DependencyKind.REQUIRED);
            if (!hasRequired) {
                Label none = new Label(Messages.get("dialog.resourceVersion.noDependencies"));
                none.getStyleClass().add("muted");
                depBox.getChildren().add(none);
                return;
            }
            Label loading = new Label(Messages.get("dialog.resourceVersion.loadingDeps"));
            loading.getStyleClass().add("muted");
            depBox.getChildren().add(loading);
            long gen = depGen.incrementAndGet();
            worker.submit(() -> {
                try {
                    DependencyResolver.ResolutionResult resolved = service.resolveResourceDependencies(
                            project.platform(), chosen, filterMcVersion, filterLoader);
                    Platform.runLater(() -> {
                        if (gen != depGen.get()) {
                            return;
                        }
                        depChecks.clear();
                        depBox.getChildren().clear();
                        if (resolved.requiredDependencies().isEmpty()) {
                            Label none = new Label(Messages.get("dialog.resourceVersion.noDependencies"));
                            none.getStyleClass().add("muted");
                            depBox.getChildren().add(none);
                            return;
                        }
                        for (DependencyResolver.ResolvedDependency dep : resolved.requiredDependencies()) {
                            Optional<ResourceVersion.FileEntry> depFile = dep.version().primaryFile();
                            if (depFile.isEmpty()) {
                                continue;
                            }
                            String label = dep.projectTitle() + " (" + dep.version().versionNumber() + ")";
                            CheckBox cb = new CheckBox(label);
                            cb.setSelected(true);
                            depChecks.put(cb, depFile.get());
                            depBox.getChildren().add(cb);
                        }
                    });
                } catch (AppService.AppServiceException | RuntimeException e) {
                    Platform.runLater(() -> {
                        if (gen == depGen.get()) {
                            depBox.getChildren().clear();
                            Label none = new Label(Messages.get("dialog.resourceVersion.noDependencies"));
                            none.getStyleClass().add("muted");
                            depBox.getChildren().add(none);
                        }
                    });
                }
            });
        };

        versionBox.getSelectionModel().selectedItemProperty().addListener((obs, o, n) -> loadDepsForSelected.run());
        versionBox.getSelectionModel().selectFirst();
        loadDepsForSelected.run();

        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(560);
        dialog.setResultConverter(btn -> {
            if (btn != confirmType) {
                return null;
            }
            ResourceVersion chosen = versionBox.getValue();
            if (chosen == null) {
                return null;
            }
            List<ResourceVersion.FileEntry> files = new ArrayList<>();
            chosen.primaryFile().ifPresent(files::add);
            for (Map.Entry<CheckBox, ResourceVersion.FileEntry> entry : depChecks.entrySet()) {
                if (entry.getKey().isSelected()) {
                    files.add(entry.getValue());
                }
            }
            String customName = isModpack && packNameField.getText() != null
                    ? packNameField.getText().trim()
                    : "";
            return new ResourceInstallChoice(chosen, files, customName);
        });
        return dialog.showAndWait();
    }

    static void showResourceInstallComplete(
            Window owner,
            Path destinationDir,
            int downloaded,
            int skipped,
            List<ManualDownloadItem> manualDownloads) {
        if (manualDownloads != null && !manualDownloads.isEmpty()) {
            showManualDownloads(owner, manualDownloads);
            if (downloaded == 0 && skipped == 0) {
                return;
            }
        }
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        initAlert(alert, owner,
                Messages.get("dialog.resourceDone.title"),
                Messages.get("dialog.resourceDone.body", destinationDir.toAbsolutePath().normalize().toString()));
        alert.setContentText(Messages.get("dialog.resourceDone.summary", downloaded, skipped));
        ButtonType openBtn = new ButtonType(
                Messages.get("app.button.openDirectory.action"), ButtonBar.ButtonData.LEFT);
        alert.getButtonTypes().setAll(openBtn, ButtonType.OK);
        Optional<ButtonType> chosen = alert.showAndWait();
        if (chosen.isPresent() && chosen.get() == openBtn) {
            openDirectory(owner, destinationDir);
        }
    }

    static void showModpackComplete(Window owner, ModpackInstaller.Outcome outcome) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        initAlert(alert, owner,
                Messages.get("modpack.done.title"),
                Messages.get("modpack.done.body", outcome.versionId()));

        VBox content = new VBox(8);
        content.setPadding(new Insets(4, 0, 4, 0));
        Label dirLabel = new Label(Messages.get("dialog.done.directory") + " "
                + outcome.versionDirectory().toAbsolutePath().normalize());
        dirLabel.setWrapText(true);
        Label detail = new Label(Messages.get("modpack.done.detail",
                outcome.downloadedFiles(), outcome.skippedFiles(), outcome.extractedOverrides()));
        detail.setWrapText(true);
        Label hint = new Label(Messages.get("dialog.done.hint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("muted");
        content.getChildren().addAll(dirLabel, detail, hint);

        ButtonType openBtn = new ButtonType(
                Messages.get("app.button.openDirectory.action"), ButtonBar.ButtonData.LEFT);
        alert.getButtonTypes().setAll(openBtn, ButtonType.OK);
        alert.getDialogPane().setContent(content);
        alert.getDialogPane().setPrefWidth(540);
        Optional<ButtonType> chosen = alert.showAndWait();
        if (chosen.isPresent() && chosen.get() == openBtn) {
            openDirectory(owner, outcome.versionDirectory());
        }
        if (!outcome.manualDownloads().isEmpty()) {
            showManualDownloads(owner, outcome.manualDownloads());
        }
    }

    static void showManualDownloads(Window owner, List<ManualDownloadItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        Alert alert = new Alert(Alert.AlertType.WARNING);
        initAlert(alert, owner,
                Messages.get("dialog.manualDownload.title"),
                Messages.get("dialog.manualDownload.header", items.size()));

        Label intro = new Label(Messages.get("dialog.manualDownload.body"));
        intro.setWrapText(true);

        Path primaryTarget = items.get(0).targetDirectory();
        Label targetLabel = new Label(primaryTarget.toAbsolutePath().normalize().toString());
        targetLabel.getStyleClass().add("hint-path");
        targetLabel.setWrapText(true);

        VBox listBox = new VBox(6);
        listBox.setPadding(new Insets(6));
        for (ManualDownloadItem item : items) {
            Label name = new Label(item.displayName());
            name.setMinWidth(0);
            HBox.setHgrow(name, Priority.ALWAYS);
            Button open = new Button(Messages.get("dialog.manualDownload.openPage"));
            open.getStyleClass().addAll("button-secondary", "button-small");
            open.setMinWidth(Region.USE_PREF_SIZE);
            open.setDisable(item.webUrl().isBlank());
            open.setOnAction(e -> openUrl(owner, item.webUrl()));
            HBox row = new HBox(8, name, open);
            row.setAlignment(Pos.CENTER_LEFT);
            listBox.getChildren().add(row);
        }

        ScrollPane scroll = new ScrollPane(listBox);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(Math.min(260, Math.max(80, items.size() * 34)));
        scroll.getStyleClass().add("card-scroll");

        VBox content = new VBox(8, intro, targetLabel, scroll);
        content.setPadding(new Insets(4, 0, 4, 0));

        ButtonType openFolderBtn = new ButtonType(
                Messages.get("dialog.manualDownload.openFolder"), ButtonBar.ButtonData.LEFT);
        alert.getButtonTypes().setAll(openFolderBtn, ButtonType.OK);
        alert.getDialogPane().setContent(content);
        alert.getDialogPane().setPrefWidth(580);
        Optional<ButtonType> chosen = alert.showAndWait();
        if (chosen.isPresent() && chosen.get() == openFolderBtn) {
            openDirectory(owner, primaryTarget);
        }
    }

    static void openUrl(Window owner, String url) {
        if (url == null || url.isBlank()) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return;
            }
        } catch (IllegalArgumentException e) {
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(uri);
                    return;
                }
                String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
                ProcessBuilder pb = os.contains("win")
                        ? new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", uri.toString())
                        : os.contains("mac")
                                ? new ProcessBuilder("open", uri.toString())
                                : new ProcessBuilder("xdg-open", uri.toString());
                pb.start();
            } catch (IOException | RuntimeException ignored) {
                // Best-effort browser open; URL is visible in UI if desktop integration is unavailable.
            }
        }, "mcxz-open-url");
        worker.setDaemon(true);
        worker.start();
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
