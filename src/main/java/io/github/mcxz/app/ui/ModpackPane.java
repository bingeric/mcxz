package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppService;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.modpack.ModpackFormat;
import io.github.mcxz.app.modpack.ModpackInstaller;
import io.github.mcxz.app.modpack.ModpackManifest;
import io.github.mcxz.app.resource.PlatformId;
import io.github.mcxz.app.resource.ResourceProject;
import io.github.mcxz.app.resource.ResourcePlatform;
import io.github.mcxz.app.resource.ResourceType;
import io.github.mcxz.app.resource.ResourceVersion;
import io.github.mcxz.app.resource.SortOrder;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.RowConstraints;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * Modpack installation tab: local {@code .mrpack} / CurseForge {@code .zip}
 * drag-and-drop import on the left, Modrinth online modpack search on the right.
 */
final class ModpackPane {

    private static final int PAGE_SIZE = 15;

    private final MainHost host;
    private final GridPane root = new GridPane();
    private final AtomicLong searchGen = new AtomicLong();

    // Left: local import
    private final Label localHeading = new Label();
    private final VBox dropZone = new VBox(8);
    private final Label dropHintLabel = new Label();
    private final Button chooseFileButton = new Button();
    private final Label chosenFileLabel = new Label();
    private final VBox manifestCard = new VBox(8);
    private final Label nameKeyLabel = new Label();
    private final Label nameValLabel = new Label();
    private final Label formatKeyLabel = new Label();
    private final Label formatValLabel = new Label();
    private final Label mcKeyLabel = new Label();
    private final Label mcValLabel = new Label();
    private final Label loaderKeyLabel = new Label();
    private final Label loaderValLabel = new Label();
    private final Label filesKeyLabel = new Label();
    private final Label filesValLabel = new Label();
    private final Label overridesKeyLabel = new Label();
    private final Label overridesValLabel = new Label();
    private final Label curseForgeNoticeLabel = new Label();
    private final Label versionNameLabel = new Label();
    private final TextField versionNameField = new TextField();
    private final Label versionNameHintLabel = new Label();
    private final Button installLocalButton = new Button();

    // Right: online Modrinth modpacks
    private final Label onlineHeading = new Label();
    private final TextField onlineSearchField = new TextField();
    private final Button onlineSearchButton = new Button();
    private final ListView<ResourceProject> onlineList = new ListView<>();
    private final Label onlineEmptyLabel = new Label();
    private final Button prevPageButton = new Button();
    private final Label pageInfoLabel = new Label();
    private final Button nextPageButton = new Button();

    private Path selectedArchive;
    private ModpackManifest selectedManifest;
    private int currentOffset;
    private int totalHits;
    private boolean onlineLoadedOnce;

    ModpackPane(MainHost host) {
        this.host = host;
        build();
        retranslate();
    }

    Parent root() {
        return root;
    }

    void onActivated() {
        updateLocalVersionNameFeedback();
        if (!onlineLoadedOnce) {
            onlineLoadedOnce = true;
            searchOnlineModpacks(0);
        }
    }

    void setBusy(boolean busy) {
        chooseFileButton.setDisable(busy);
        versionNameField.setDisable(busy);
        installLocalButton.setDisable(busy || !canInstallLocal());
        onlineSearchField.setDisable(busy);
        onlineSearchButton.setDisable(busy);
        onlineList.setDisable(busy);
        prevPageButton.setDisable(busy || currentOffset <= 0);
        nextPageButton.setDisable(busy || currentOffset + PAGE_SIZE >= totalHits);
    }

    void refreshInstalledHints() {
        updateLocalVersionNameFeedback();
    }

    private void build() {
        root.setHgap(12);
        root.setMinWidth(0);
        root.setMinHeight(0);
        ColumnConstraints leftCol = new ColumnConstraints();
        leftCol.setPercentWidth(46);
        leftCol.setHgrow(Priority.ALWAYS);
        leftCol.setFillWidth(true);
        ColumnConstraints rightCol = new ColumnConstraints();
        rightCol.setPercentWidth(54);
        rightCol.setHgrow(Priority.ALWAYS);
        rightCol.setFillWidth(true);
        RowConstraints row = new RowConstraints();
        row.setVgrow(Priority.ALWAYS);
        row.setFillHeight(true);
        root.getColumnConstraints().addAll(leftCol, rightCol);
        root.getRowConstraints().add(row);

        ScrollPane leftScroll = new ScrollPane(buildLocalCard());
        leftScroll.setFitToWidth(true);
        leftScroll.setFitToHeight(false);
        leftScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        leftScroll.getStyleClass().add("card-scroll");
        leftScroll.setMinWidth(0);
        leftScroll.setMinHeight(0);

        root.add(leftScroll, 0, 0);
        root.add(buildOnlineCard(), 1, 0);
    }

    private VBox buildLocalCard() {
        localHeading.getStyleClass().add("section-title");

        dropHintLabel.getStyleClass().add("muted");
        dropHintLabel.setWrapText(true);
        chooseFileButton.getStyleClass().add("button-secondary");
        chooseFileButton.setOnAction(e -> chooseLocalArchive());
        chosenFileLabel.getStyleClass().add("hint-path");
        chosenFileLabel.setWrapText(true);
        chosenFileLabel.setVisible(false);
        chosenFileLabel.setManaged(false);

        dropZone.getStyleClass().add("drop-zone");
        dropZone.setAlignment(Pos.CENTER);
        dropZone.getChildren().addAll(dropHintLabel, chooseFileButton, chosenFileLabel);
        dropZone.setOnDragOver(event -> {
            Dragboard db = event.getDragboard();
            if (!host.isBusy() && db.hasFiles() && isSupportedModpackFile(db.getFiles().get(0))) {
                event.acceptTransferModes(TransferMode.COPY);
                if (!dropZone.getStyleClass().contains("drop-zone-active")) {
                    dropZone.getStyleClass().add("drop-zone-active");
                }
            }
            event.consume();
        });
        dropZone.setOnDragExited(event -> dropZone.getStyleClass().remove("drop-zone-active"));
        dropZone.setOnDragDropped(event -> {
            dropZone.getStyleClass().remove("drop-zone-active");
            Dragboard db = event.getDragboard();
            boolean accepted = false;
            if (!host.isBusy() && db.hasFiles()) {
                File file = db.getFiles().get(0);
                if (isSupportedModpackFile(file)) {
                    inspectArchive(file.toPath());
                    accepted = true;
                }
            }
            event.setDropCompleted(accepted);
            event.consume();
        });

        GridPane infoGrid = new GridPane();
        infoGrid.setHgap(10);
        infoGrid.setVgap(6);
        ColumnConstraints kCol = new ColumnConstraints();
        kCol.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints vCol = new ColumnConstraints();
        vCol.setHgrow(Priority.ALWAYS);
        vCol.setFillWidth(true);
        infoGrid.getColumnConstraints().addAll(kCol, vCol);

        for (Label k : List.of(nameKeyLabel, formatKeyLabel, mcKeyLabel, loaderKeyLabel,
                filesKeyLabel, overridesKeyLabel)) {
            k.getStyleClass().add("muted");
            k.setMinWidth(Region.USE_PREF_SIZE);
        }
        for (Label v : List.of(nameValLabel, formatValLabel, mcValLabel, loaderValLabel,
                filesValLabel, overridesValLabel)) {
            v.setWrapText(true);
            v.setMinWidth(0);
            v.setMinHeight(Region.USE_PREF_SIZE);
        }

        infoGrid.add(nameKeyLabel, 0, 0);
        infoGrid.add(nameValLabel, 1, 0);
        infoGrid.add(formatKeyLabel, 0, 1);
        infoGrid.add(formatValLabel, 1, 1);
        infoGrid.add(mcKeyLabel, 0, 2);
        infoGrid.add(mcValLabel, 1, 2);
        infoGrid.add(loaderKeyLabel, 0, 3);
        infoGrid.add(loaderValLabel, 1, 3);
        infoGrid.add(filesKeyLabel, 0, 4);
        infoGrid.add(filesValLabel, 1, 4);
        infoGrid.add(overridesKeyLabel, 0, 5);
        infoGrid.add(overridesValLabel, 1, 5);

        curseForgeNoticeLabel.getStyleClass().add("dialog-warning");
        curseForgeNoticeLabel.setWrapText(true);
        curseForgeNoticeLabel.setMinHeight(Region.USE_PREF_SIZE);
        curseForgeNoticeLabel.setVisible(false);
        curseForgeNoticeLabel.setManaged(false);

        versionNameField.setMaxWidth(Double.MAX_VALUE);
        versionNameField.textProperty().addListener((obs, o, n) -> updateLocalVersionNameFeedback());
        versionNameHintLabel.getStyleClass().add("muted");
        versionNameHintLabel.setWrapText(true);
        versionNameHintLabel.setMinHeight(Region.USE_PREF_SIZE);

        installLocalButton.getStyleClass().add("button-primary");
        installLocalButton.setMaxWidth(Double.MAX_VALUE);
        installLocalButton.setDisable(true);
        installLocalButton.setOnAction(e -> startLocalInstall());

        manifestCard.getStyleClass().add("card-subtle");
        manifestCard.getChildren().addAll(
                infoGrid,
                curseForgeNoticeLabel,
                versionNameLabel,
                versionNameField,
                versionNameHintLabel,
                installLocalButton);
        manifestCard.setVisible(false);
        manifestCard.setManaged(false);

        VBox card = new VBox(10, localHeading, dropZone, manifestCard);
        card.getStyleClass().add("card");
        card.setMinWidth(0);
        card.setMaxWidth(Double.MAX_VALUE);
        return card;
    }

    private VBox buildOnlineCard() {
        onlineHeading.getStyleClass().add("section-title");

        HBox.setHgrow(onlineSearchField, Priority.ALWAYS);
        onlineSearchField.setOnAction(e -> searchOnlineModpacks(0));

        onlineSearchButton.getStyleClass().add("button-secondary");
        onlineSearchButton.setMinWidth(Region.USE_PREF_SIZE);
        onlineSearchButton.setOnAction(e -> searchOnlineModpacks(0));

        HBox searchRow = new HBox(8, onlineSearchField, onlineSearchButton);
        searchRow.setAlignment(Pos.CENTER_LEFT);

        onlineEmptyLabel.getStyleClass().add("muted");
        onlineEmptyLabel.setWrapText(true);
        onlineList.getStyleClass().add("version-list");
        onlineList.setPlaceholder(onlineEmptyLabel);
        onlineList.setMinHeight(140);
        onlineList.setCellFactory(list -> new ResourceProjectCell(host.iconCache(), this::onOnlineModpackSelected));
        VBox.setVgrow(onlineList, Priority.ALWAYS);

        prevPageButton.getStyleClass().addAll("button-secondary", "button-small");
        prevPageButton.setDisable(true);
        prevPageButton.setOnAction(e -> searchOnlineModpacks(Math.max(0, currentOffset - PAGE_SIZE)));

        nextPageButton.getStyleClass().addAll("button-secondary", "button-small");
        nextPageButton.setDisable(true);
        nextPageButton.setOnAction(e -> searchOnlineModpacks(currentOffset + PAGE_SIZE));

        pageInfoLabel.getStyleClass().add("muted");
        Region sp1 = new Region();
        Region sp2 = new Region();
        HBox.setHgrow(sp1, Priority.ALWAYS);
        HBox.setHgrow(sp2, Priority.ALWAYS);
        HBox pager = new HBox(8, prevPageButton, sp1, pageInfoLabel, sp2, nextPageButton);
        pager.setAlignment(Pos.CENTER);

        VBox card = new VBox(8, onlineHeading, searchRow, onlineList, pager);
        card.getStyleClass().add("card");
        card.setMinWidth(0);
        card.setMinHeight(0);
        card.setMaxWidth(Double.MAX_VALUE);
        card.setMaxHeight(Double.MAX_VALUE);
        return card;
    }

    private void chooseLocalArchive() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(Messages.get("modpack.dialog.chooseFile"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                "Modpacks (*.mrpack, *.zip)", "*.mrpack", "*.zip"));
        File chosen = chooser.showOpenDialog(host.ownerWindow());
        if (chosen != null) {
            inspectArchive(chosen.toPath());
        }
    }

    private void inspectArchive(Path archive) {
        selectedArchive = archive;
        chosenFileLabel.setText(archive.getFileName().toString());
        chosenFileLabel.setVisible(true);
        chosenFileLabel.setManaged(true);

        host.worker().submit(() -> {
            try {
                ModpackManifest manifest = host.service().inspectModpack(archive);
                Platform.runLater(() -> showParsedManifest(manifest));
            } catch (AppService.AppServiceException e) {
                Platform.runLater(() -> {
                    selectedManifest = null;
                    manifestCard.setVisible(false);
                    manifestCard.setManaged(false);
                    UiDialogs.showAppError(
                            host.ownerWindow(),
                            Messages.get("dialog.error.title"),
                            Messages.get("modpack.section.local"),
                            e.error());
                });
            }
        });
    }

    private void showParsedManifest(ModpackManifest manifest) {
        selectedManifest = manifest;
        nameValLabel.setText(manifest.name().isEmpty()
                ? selectedArchive.getFileName().toString()
                : (manifest.packVersion().isEmpty()
                        ? manifest.name()
                        : manifest.name() + " (" + manifest.packVersion() + ")"));
        formatValLabel.setText(manifest.format().displayName());
        mcValLabel.setText(manifest.minecraftVersion());
        loaderValLabel.setText(manifest.loader().isModLoader()
                ? manifest.loader().displayName() + " " + manifest.loaderVersion()
                : manifest.loader().displayName());

        if (manifest.format() == ModpackFormat.CURSEFORGE_ZIP && !manifest.manualFiles().isEmpty()) {
            filesValLabel.setText(Messages.get("modpack.files.manualCount", manifest.manualFiles().size()));
            curseForgeNoticeLabel.setVisible(true);
            curseForgeNoticeLabel.setManaged(true);
        } else {
            filesValLabel.setText(Messages.get("modpack.files.count", manifest.files().size()));
            curseForgeNoticeLabel.setVisible(false);
            curseForgeNoticeLabel.setManaged(false);
        }
        overridesValLabel.setText(Messages.get("modpack.overrides.count", manifest.overrideFileCount()));

        versionNameField.setText(manifest.suggestedVersionId());
        manifestCard.setVisible(true);
        manifestCard.setManaged(true);
        updateLocalVersionNameFeedback();
    }

    private boolean canInstallLocal() {
        if (selectedArchive == null || selectedManifest == null) {
            return false;
        }
        String name = versionNameField.getText() == null ? "" : versionNameField.getText().trim();
        return !name.isEmpty() && GameDirectory.isValidVersionId(name);
    }

    private void updateLocalVersionNameFeedback() {
        versionNameField.getStyleClass().remove("text-field-invalid");
        versionNameHintLabel.getStyleClass().removeAll("muted", "hint-error", "hint-warning");
        if (selectedManifest == null) {
            installLocalButton.setDisable(true);
            return;
        }
        String name = versionNameField.getText() == null ? "" : versionNameField.getText().trim();
        if (name.isEmpty() || !GameDirectory.isValidVersionId(name)) {
            versionNameField.getStyleClass().add("text-field-invalid");
            versionNameHintLabel.getStyleClass().add("hint-error");
            versionNameHintLabel.setText(Messages.get("app.hint.customVersionName.invalid"));
            installLocalButton.setDisable(true);
            return;
        }
        if (host.installedVersionIds().contains(name)) {
            versionNameHintLabel.getStyleClass().add("hint-warning");
            versionNameHintLabel.setText(Messages.get("app.hint.customVersionName.exists", name));
        } else {
            versionNameHintLabel.getStyleClass().add("muted");
            versionNameHintLabel.setText(Messages.get("app.hint.customVersionName.default",
                    selectedManifest.suggestedVersionId()));
        }
        installLocalButton.setDisable(host.isBusy());
    }

    private void startLocalInstall() {
        Path resolved = host.resolvedGameDirectory();
        if (resolved == null) {
            UiDialogs.showDirectoryUnavailable(host.ownerWindow());
            return;
        }
        if (!canInstallLocal()) {
            return;
        }
        String targetName = versionNameField.getText().trim();
        Path archive = selectedArchive;
        boolean mirror = host.preferMirror();
        if (!host.beginLongTask("modpack.status.installing", targetName)) {
            return;
        }

        host.worker().submit(() -> {
            ModpackInstaller.Outcome outcome = host.service().installLocalModpack(
                    resolved, archive, targetName, mirror, host::postProgress, host.cancelFlag());
            Platform.runLater(() -> finishModpackInstall(outcome));
        });
    }

    private void searchOnlineModpacks(int offset) {
        long gen = searchGen.incrementAndGet();
        String queryText = onlineSearchField.getText() == null ? "" : onlineSearchField.getText().trim();
        ResourcePlatform.SearchQuery query = new ResourcePlatform.SearchQuery(
                queryText, ResourceType.MODPACK, "", null, SortOrder.DOWNLOADS, offset, PAGE_SIZE);
        host.setStatusKey("resource.status.searching", PlatformId.MODRINTH.displayName());
        onlineSearchButton.setDisable(true);

        host.worker().submit(() -> {
            try {
                ResourcePlatform.SearchResult result =
                        host.service().searchResources(PlatformId.MODRINTH, query);
                Platform.runLater(() -> {
                    if (gen != searchGen.get()) {
                        return;
                    }
                    currentOffset = result.offset();
                    totalHits = result.totalHits();
                    onlineList.setItems(FXCollections.observableArrayList(result.hits()));
                    updatePager();
                    onlineSearchButton.setDisable(host.isBusy());
                    host.setStatusKey("resource.status.found", result.totalHits());
                });
            } catch (AppService.AppServiceException e) {
                Platform.runLater(() -> {
                    if (gen != searchGen.get()) {
                        return;
                    }
                    onlineSearchButton.setDisable(host.isBusy());
                    UiDialogs.showAppError(
                            host.ownerWindow(),
                            Messages.get("dialog.error.title"),
                            PlatformId.MODRINTH.displayName(),
                            e.error());
                });
            }
        });
    }

    private void onOnlineModpackSelected(ResourceProject project) {
        if (host.isBusy()) {
            return;
        }
        Path resolved = host.resolvedGameDirectory();
        if (resolved == null) {
            UiDialogs.showDirectoryUnavailable(host.ownerWindow());
            return;
        }
        host.setStatusKey("status.planning");
        host.worker().submit(() -> {
            try {
                List<ResourceVersion> versions = host.service().listResourceVersions(
                        project.platform(), project.id(), "", null);
                Platform.runLater(() -> {
                    Optional<UiDialogs.ResourceInstallChoice> chosen = UiDialogs.chooseResourceVersion(
                            host.ownerWindow(), host.service(), host.worker(),
                            project, versions, "", LoaderId.VANILLA, null);
                    chosen.ifPresent(choice -> startOnlineModpackInstall(
                            resolved, project, choice.primaryVersion(), choice.customVersionName()));
                });
            } catch (AppService.AppServiceException e) {
                Platform.runLater(() -> UiDialogs.showAppError(
                        host.ownerWindow(),
                        Messages.get("dialog.error.title"),
                        project.title(),
                        e.error()));
            }
        });
    }

    private void startOnlineModpackInstall(
            Path gameDir, ResourceProject project, ResourceVersion version, String customName) {
        boolean mirror = host.preferMirror();
        if (!host.beginLongTask("modpack.status.installing", project.title())) {
            return;
        }
        host.worker().submit(() -> {
            ModpackInstaller.Outcome outcome = host.service().installOnlineModpack(
                    gameDir, version, customName, mirror, host::postProgress, host.cancelFlag());
            Platform.runLater(() -> finishModpackInstall(outcome));
        });
    }

    private void finishModpackInstall(ModpackInstaller.Outcome outcome) {
        if (outcome.ok()) {
            host.endLongTask(true, "modpack.status.done");
            host.refreshInstalledVersions();
            UiDialogs.showModpackComplete(host.ownerWindow(), outcome);
            return;
        }
        AppError error = outcome.error();
        if (error != null && error.type() == ErrorType.CANCELLED) {
            host.endLongTask(false, "status.cancelled");
            return;
        }
        host.endLongTask(false, "status.failed");
        if (error != null) {
            UiDialogs.showAppError(
                    host.ownerWindow(),
                    Messages.get("dialog.error.title"),
                    Messages.get("dialog.error.title"),
                    error);
        }
        if (!outcome.manualDownloads().isEmpty()) {
            UiDialogs.showManualDownloads(host.ownerWindow(), outcome.manualDownloads());
        }
    }

    private void updatePager() {
        int page = (currentOffset / PAGE_SIZE) + 1;
        int totalPages = Math.max(1, (totalHits + PAGE_SIZE - 1) / PAGE_SIZE);
        pageInfoLabel.setText(Messages.get("resource.page.info", page, totalPages, totalHits));
        prevPageButton.setDisable(host.isBusy() || currentOffset <= 0);
        nextPageButton.setDisable(host.isBusy() || currentOffset + PAGE_SIZE >= totalHits);
    }

    void retranslate() {
        localHeading.setText(Messages.get("modpack.section.local"));
        dropHintLabel.setText(Messages.get("modpack.drop.hint"));
        chooseFileButton.setText(Messages.get("modpack.button.chooseFile"));
        nameKeyLabel.setText(Messages.get("modpack.label.name"));
        formatKeyLabel.setText(Messages.get("modpack.label.format"));
        mcKeyLabel.setText(Messages.get("modpack.label.minecraft"));
        loaderKeyLabel.setText(Messages.get("modpack.label.loader"));
        filesKeyLabel.setText(Messages.get("modpack.label.files"));
        overridesKeyLabel.setText(Messages.get("modpack.label.overrides"));
        curseForgeNoticeLabel.setText(Messages.get("modpack.curseforge.notice"));
        versionNameLabel.setText(Messages.get("modpack.label.versionName"));
        installLocalButton.setText(Messages.get("modpack.button.install"));

        onlineHeading.setText(Messages.get("modpack.section.online"));
        onlineSearchField.setPromptText(Messages.get("modpack.online.searchPrompt"));
        onlineSearchButton.setText(Messages.get("resource.button.search"));
        onlineEmptyLabel.setText(Messages.get("resource.empty"));
        prevPageButton.setText(Messages.get("resource.button.prevPage"));
        nextPageButton.setText(Messages.get("resource.button.nextPage"));
        if (selectedManifest != null) {
            showParsedManifest(selectedManifest);
        }
        updatePager();
        onlineList.refresh();
    }

    private static boolean isSupportedModpackFile(File file) {
        if (file == null || !file.isFile()) {
            return false;
        }
        String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".mrpack") || lower.endsWith(".zip");
    }
}
