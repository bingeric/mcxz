package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppService;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.MinecraftVersion;
import io.github.mcxz.app.domain.VersionType;
import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.modpack.ModpackInstaller;
import io.github.mcxz.app.resource.PlatformId;
import io.github.mcxz.app.resource.ResourceInstaller;
import io.github.mcxz.app.resource.ResourcePlatform;
import io.github.mcxz.app.resource.ResourceProject;
import io.github.mcxz.app.resource.ResourceType;
import io.github.mcxz.app.resource.ResourceVersion;
import io.github.mcxz.app.resource.SortOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Community resource browser tab supporting Modrinth (Mods, Modpacks, Shaders,
 * Resource Packs) and the CurseForge unified-interface placeholder.
 */
final class ResourceBrowserPane {

    private static final int PAGE_SIZE = 20;
    private static final String ANY_MC = "";

    /** Wrapper for target destination ComboBox: {@code null} version means shared {@code .minecraft}. */
    private record TargetChoice(InstalledVersion version) {
        boolean isShared() {
            return version == null;
        }
    }

    private final MainHost host;
    private final VBox root = new VBox(10);
    private final AtomicLong searchGen = new AtomicLong();

    private final ToggleGroup platformGroup = new ToggleGroup();
    private final Map<PlatformId, ToggleButton> platformButtons = new EnumMap<>(PlatformId.class);
    private final ToggleGroup typeGroup = new ToggleGroup();
    private final Map<ResourceType, ToggleButton> typeButtons = new EnumMap<>(ResourceType.class);

    private final Label targetLabel = new Label();
    private final ComboBox<TargetChoice> targetBox = new ComboBox<>();
    private final FormattedCell<TargetChoice> targetButtonCell = new FormattedCell<>(this::formatTarget);

    private final TextField searchField = new TextField();
    private final ComboBox<String> mcVersionBox = new ComboBox<>();
    private final FormattedCell<String> mcVersionButtonCell = new FormattedCell<>(this::formatMcFilter);
    private final ComboBox<LoaderId> loaderBox = new ComboBox<>();
    private final FormattedCell<LoaderId> loaderButtonCell = new FormattedCell<>(this::formatLoaderFilter);
    private final ComboBox<SortOrder> sortBox = new ComboBox<>();
    private final FormattedCell<SortOrder> sortButtonCell = new FormattedCell<>(SortOrder::displayName);
    private final Button searchButton = new Button();

    private final VBox resultsPane = new VBox(8);
    private final ListView<ResourceProject> resultList = new ListView<>();
    private final Label emptyLabel = new Label();
    private final Button prevButton = new Button();
    private final Label pageLabel = new Label();
    private final Button nextButton = new Button();

    private final VBox placeholderPane = new VBox(10);
    private final Label placeholderTitle = new Label();
    private final Label placeholderBody = new Label();

    private PlatformId activePlatform = PlatformId.MODRINTH;
    private ResourceType activeType = ResourceType.MOD;
    private int currentOffset;
    private int totalHits;
    private boolean loadedOnce;
    private boolean updatingTargets;

    ResourceBrowserPane(MainHost host) {
        this.host = host;
        build();
        retranslate();
    }

    Parent root() {
        return root;
    }

    void onActivated() {
        refreshInstalledTargets();
        refreshMinecraftVersionChoices();
        if (!loadedOnce && activePlatform == PlatformId.MODRINTH) {
            loadedOnce = true;
            runSearch(0);
        }
    }

    void refreshInstalledTargets() {
        TargetChoice prev = targetBox.getValue();
        String prevId = prev == null || prev.isShared() ? null : prev.version().id();

        List<TargetChoice> choices = new ArrayList<>();
        for (InstalledVersion iv : host.installedVersions()) {
            choices.add(new TargetChoice(iv));
        }
        choices.add(new TargetChoice(null));

        updatingTargets = true;
        try {
            targetBox.setItems(FXCollections.observableArrayList(choices));
            TargetChoice toSelect = choices.get(0);
            if (prevId != null) {
                for (TargetChoice c : choices) {
                    if (!c.isShared() && prevId.equals(c.version().id())) {
                        toSelect = c;
                        break;
                    }
                }
            }
            targetBox.getSelectionModel().select(toSelect);
            targetButtonCell.refresh();
        } finally {
            updatingTargets = false;
        }
    }

    void refreshMinecraftVersionChoices() {
        String prev = mcVersionBox.getValue();
        List<String> versions = new ArrayList<>();
        versions.add(ANY_MC);
        for (MinecraftVersion mv : host.minecraftVersions()) {
            if (mv.type() == VersionType.RELEASE) {
                versions.add(mv.id());
            }
        }
        mcVersionBox.setItems(FXCollections.observableArrayList(versions));
        if (prev != null && versions.contains(prev)) {
            mcVersionBox.getSelectionModel().select(prev);
        } else {
            mcVersionBox.getSelectionModel().select(ANY_MC);
        }
        mcVersionButtonCell.refresh();
    }

    void setBusy(boolean busy) {
        for (ToggleButton b : platformButtons.values()) {
            b.setDisable(busy);
        }
        for (ToggleButton b : typeButtons.values()) {
            b.setDisable(busy);
        }
        targetBox.setDisable(busy || activeType == ResourceType.MODPACK);
        searchField.setDisable(busy);
        mcVersionBox.setDisable(busy);
        loaderBox.setDisable(busy || !activeType.usesLoaderFilter());
        sortBox.setDisable(busy);
        searchButton.setDisable(busy);
        resultList.setDisable(busy);
        updatePager();
    }

    private void build() {
        root.setMinWidth(0);
        root.setMinHeight(0);

        VBox filterCard = buildFilterCard();

        emptyLabel.getStyleClass().add("muted");
        emptyLabel.setWrapText(true);
        resultList.getStyleClass().add("version-list");
        resultList.setPlaceholder(emptyLabel);
        resultList.setMinHeight(140);
        resultList.setCellFactory(list -> new ResourceProjectCell(host.iconCache(), this::onProjectInstall));
        VBox.setVgrow(resultList, Priority.ALWAYS);

        prevButton.getStyleClass().addAll("button-secondary", "button-small");
        prevButton.setOnAction(e -> runSearch(Math.max(0, currentOffset - PAGE_SIZE)));
        nextButton.getStyleClass().addAll("button-secondary", "button-small");
        nextButton.setOnAction(e -> runSearch(currentOffset + PAGE_SIZE));
        pageLabel.getStyleClass().add("muted");

        Region sp1 = new Region();
        Region sp2 = new Region();
        HBox.setHgrow(sp1, Priority.ALWAYS);
        HBox.setHgrow(sp2, Priority.ALWAYS);
        HBox pager = new HBox(8, prevButton, sp1, pageLabel, sp2, nextButton);
        pager.setAlignment(Pos.CENTER);

        resultsPane.getChildren().addAll(resultList, pager);
        resultsPane.getStyleClass().add("card");
        resultsPane.setMinHeight(0);
        VBox.setVgrow(resultsPane, Priority.ALWAYS);

        placeholderTitle.getStyleClass().add("section-title");
        placeholderBody.getStyleClass().add("muted");
        placeholderBody.setWrapText(true);
        placeholderBody.setMaxWidth(520);
        placeholderPane.getStyleClass().add("placeholder-card");
        placeholderPane.setAlignment(Pos.CENTER);
        placeholderPane.getChildren().addAll(placeholderTitle, placeholderBody);
        placeholderPane.setVisible(false);
        placeholderPane.setManaged(false);

        StackPane bodyStack = new StackPane(resultsPane, placeholderPane);
        bodyStack.setMinHeight(0);
        VBox.setVgrow(bodyStack, Priority.ALWAYS);

        root.getChildren().addAll(filterCard, bodyStack);
    }

    private VBox buildFilterCard() {
        FlowPane topPills = new FlowPane(8, 6);
        topPills.setAlignment(Pos.CENTER_LEFT);
        topPills.setMinWidth(0);

        for (PlatformId pid : PlatformId.values()) {
            ToggleButton tb = new ToggleButton();
            tb.getStyleClass().add("pill-tab");
            tb.setToggleGroup(platformGroup);
            tb.setUserData(pid);
            if (pid == activePlatform) {
                tb.setSelected(true);
            }
            platformButtons.put(pid, tb);
            topPills.getChildren().add(tb);
        }
        platformGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (newT == null) {
                if (oldT != null) {
                    oldT.setSelected(true);
                }
                return;
            }
            activePlatform = (PlatformId) newT.getUserData();
            updatePlatformView();
        });

        Region sep = new Region();
        sep.setMinWidth(12);
        topPills.getChildren().add(sep);

        for (ResourceType rt : ResourceType.values()) {
            ToggleButton tb = new ToggleButton();
            tb.getStyleClass().add("pill-tab");
            tb.setToggleGroup(typeGroup);
            tb.setUserData(rt);
            if (rt == activeType) {
                tb.setSelected(true);
            }
            typeButtons.put(rt, tb);
            topPills.getChildren().add(tb);
        }
        typeGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (newT == null) {
                if (oldT != null) {
                    oldT.setSelected(true);
                }
                return;
            }
            activeType = (ResourceType) newT.getUserData();
            loaderBox.setDisable(host.isBusy() || !activeType.usesLoaderFilter());
            targetBox.setDisable(host.isBusy() || activeType == ResourceType.MODPACK);
            if (activePlatform == PlatformId.MODRINTH) {
                runSearch(0);
            }
        });

        targetLabel.getStyleClass().add("header-control-label");
        targetLabel.setMinWidth(Region.USE_PREF_SIZE);
        targetBox.setPrefWidth(220);
        targetBox.setMinWidth(140);
        targetBox.setButtonCell(targetButtonCell);
        targetBox.setCellFactory(list -> new FormattedCell<>(this::formatTarget));
        targetBox.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            if (!updatingTargets && newV != null && !newV.isShared()) {
                applyTargetDefaults(newV.version());
            }
        });

        HBox.setHgrow(searchField, Priority.ALWAYS);
        searchField.setMinWidth(120);
        searchField.setOnAction(e -> runSearch(0));

        mcVersionBox.setPrefWidth(126);
        mcVersionBox.setMinWidth(100);
        mcVersionBox.setItems(FXCollections.observableArrayList(ANY_MC));
        mcVersionBox.getSelectionModel().selectFirst();
        mcVersionBox.setButtonCell(mcVersionButtonCell);
        mcVersionBox.setCellFactory(list -> new FormattedCell<>(this::formatMcFilter));

        loaderBox.setPrefWidth(120);
        loaderBox.setMinWidth(96);
        loaderBox.setItems(FXCollections.observableArrayList(LoaderId.values()));
        loaderBox.getSelectionModel().select(LoaderId.VANILLA);
        loaderBox.setButtonCell(loaderButtonCell);
        loaderBox.setCellFactory(list -> new FormattedCell<>(this::formatLoaderFilter));

        sortBox.setPrefWidth(132);
        sortBox.setMinWidth(104);
        sortBox.setItems(FXCollections.observableArrayList(SortOrder.values()));
        sortBox.getSelectionModel().select(SortOrder.DOWNLOADS);
        sortBox.setButtonCell(sortButtonCell);
        sortBox.setCellFactory(list -> new FormattedCell<>(SortOrder::displayName));

        searchButton.getStyleClass().add("button-primary");
        searchButton.setMinWidth(Region.USE_PREF_SIZE);
        searchButton.setOnAction(e -> runSearch(0));

        FlowPane filterRow = new FlowPane(
                8, 6,
                targetLabel, targetBox,
                mcVersionBox, loaderBox, sortBox);
        filterRow.setAlignment(Pos.CENTER_LEFT);
        filterRow.setMinWidth(0);

        HBox searchRow = new HBox(8, searchField, searchButton);
        searchRow.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(8, topPills, searchRow, filterRow);
        card.getStyleClass().add("card");
        card.setMinWidth(0);
        card.setMaxWidth(Double.MAX_VALUE);
        topPills.prefWrapLengthProperty().bind(Bindings.max(240.0, card.widthProperty().subtract(32)));
        filterRow.prefWrapLengthProperty().bind(Bindings.max(240.0, card.widthProperty().subtract(32)));
        return card;
    }

    private void applyTargetDefaults(InstalledVersion iv) {
        if (iv == null) {
            return;
        }
        String mc = iv.minecraftVersion();
        if (mc != null && !mc.isBlank()) {
            if (!mcVersionBox.getItems().contains(mc)) {
                List<String> updated = new ArrayList<>(mcVersionBox.getItems());
                updated.add(1, mc);
                mcVersionBox.setItems(FXCollections.observableArrayList(updated));
            }
            mcVersionBox.getSelectionModel().select(mc);
        }
        LoaderId matched = switch (iv.loaderSummary().toLowerCase(java.util.Locale.ROOT)) {
            case "fabric" -> LoaderId.FABRIC;
            case "quilt" -> LoaderId.QUILT;
            case "neoforge" -> LoaderId.NEOFORGE;
            case "forge" -> LoaderId.FORGE;
            default -> LoaderId.VANILLA;
        };
        loaderBox.getSelectionModel().select(matched);
    }

    private void updatePlatformView() {
        boolean available = host.service().isResourcePlatformAvailable(activePlatform);
        resultsPane.setVisible(available);
        resultsPane.setManaged(available);
        placeholderPane.setVisible(!available);
        placeholderPane.setManaged(!available);
        if (available) {
            runSearch(0);
        }
    }

    private void runSearch(int offset) {
        if (!host.service().isResourcePlatformAvailable(activePlatform)) {
            return;
        }
        long gen = searchGen.incrementAndGet();
        String q = searchField.getText() == null ? "" : searchField.getText().trim();
        String mc = mcVersionBox.getValue() == null ? ANY_MC : mcVersionBox.getValue();
        LoaderId loader = activeType.usesLoaderFilter() && loaderBox.getValue() != null
                && loaderBox.getValue().isModLoader()
                ? loaderBox.getValue()
                : null;
        SortOrder sort = sortBox.getValue() == null ? SortOrder.DOWNLOADS : sortBox.getValue();

        ResourcePlatform.SearchQuery query = new ResourcePlatform.SearchQuery(
                q, activeType, mc, loader, sort, offset, PAGE_SIZE);
        host.setStatusKey("resource.status.searching", activePlatform.displayName());
        searchButton.setDisable(true);

        host.worker().submit(() -> {
            try {
                ResourcePlatform.SearchResult result = host.service().searchResources(activePlatform, query);
                Platform.runLater(() -> {
                    if (gen != searchGen.get()) {
                        return;
                    }
                    currentOffset = result.offset();
                    totalHits = result.totalHits();
                    resultList.setItems(FXCollections.observableArrayList(result.hits()));
                    updatePager();
                    searchButton.setDisable(host.isBusy());
                    host.setStatusKey("resource.status.found", result.totalHits());
                });
            } catch (AppService.AppServiceException e) {
                Platform.runLater(() -> {
                    if (gen != searchGen.get()) {
                        return;
                    }
                    searchButton.setDisable(host.isBusy());
                    UiDialogs.showAppError(
                            host.ownerWindow(),
                            Messages.get("dialog.error.title"),
                            activePlatform.displayName(),
                            e.error());
                });
            }
        });
    }

    private void onProjectInstall(ResourceProject project) {
        if (host.isBusy()) {
            return;
        }
        Path resolvedDir = host.resolvedGameDirectory();
        if (resolvedDir == null) {
            UiDialogs.showDirectoryUnavailable(host.ownerWindow());
            return;
        }
        String mcFilter = mcVersionBox.getValue() == null ? "" : mcVersionBox.getValue();
        LoaderId loaderFilter = project.type().usesLoaderFilter() && loaderBox.getValue() != null
                && loaderBox.getValue().isModLoader()
                ? loaderBox.getValue()
                : null;
        TargetChoice targetChoice = targetBox.getValue();
        InstalledVersion targetVersion = targetChoice == null ? null : targetChoice.version();
        Path destPreview = project.type() == ResourceType.MODPACK
                ? null
                : ResourceInstaller.resolveDestinationDirectory(resolvedDir, targetVersion, project.type());

        host.setStatusKey("status.planning");
        host.worker().submit(() -> {
            try {
                List<ResourceVersion> versions = host.service().listResourceVersions(
                        project.platform(), project.id(), mcFilter, loaderFilter);
                Platform.runLater(() -> {
                    Optional<UiDialogs.ResourceInstallChoice> chosen = UiDialogs.chooseResourceVersion(
                            host.ownerWindow(), host.service(), host.worker(),
                            project, versions, mcFilter, loaderFilter, destPreview);
                    chosen.ifPresent(choice -> executeInstall(resolvedDir, targetVersion, project, choice));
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

    private void executeInstall(
            Path gameDir,
            InstalledVersion targetVersion,
            ResourceProject project,
            UiDialogs.ResourceInstallChoice choice) {
        if (project.type() == ResourceType.MODPACK) {
            boolean mirror = host.preferMirror();
            if (!host.beginLongTask("modpack.status.installing", project.title())) {
                return;
            }
            host.worker().submit(() -> {
                ModpackInstaller.Outcome outcome = host.service().installOnlineModpack(
                        gameDir, choice.primaryVersion(), choice.customVersionName(),
                        mirror, host::postProgress, host.cancelFlag());
                Platform.runLater(() -> {
                    if (outcome.ok()) {
                        host.endLongTask(true, "modpack.status.done");
                        host.refreshInstalledVersions();
                        UiDialogs.showModpackComplete(host.ownerWindow(), outcome);
                    } else {
                        AppError err = outcome.error();
                        host.endLongTask(false, err != null && err.type() == ErrorType.CANCELLED
                                ? "status.cancelled" : "status.failed");
                        if (err != null && err.type() != ErrorType.CANCELLED) {
                            UiDialogs.showAppError(host.ownerWindow(),
                                    Messages.get("dialog.error.title"), project.title(), err);
                        }
                        if (!outcome.manualDownloads().isEmpty()) {
                            UiDialogs.showManualDownloads(host.ownerWindow(), outcome.manualDownloads());
                        }
                    }
                });
            });
            return;
        }

        if (!host.beginLongTask("resource.status.downloading", project.title())) {
            return;
        }
        host.worker().submit(() -> {
            ResourceInstaller.Outcome outcome = host.service().installResources(
                    gameDir, targetVersion, project.type(), choice.filesToDownload(),
                    host::postProgress, host.cancelFlag());
            Platform.runLater(() -> {
                if (outcome.ok()) {
                    host.endLongTask(true, "resource.status.done");
                    host.refreshInstalledVersions();
                    UiDialogs.showResourceInstallComplete(
                            host.ownerWindow(),
                            outcome.targetDirectory(),
                            outcome.downloadedCount(),
                            outcome.skippedCount(),
                            outcome.manualDownloads());
                } else {
                    AppError err = outcome.error();
                    host.endLongTask(false, err != null && err.type() == ErrorType.CANCELLED
                            ? "status.cancelled" : "status.failed");
                    if (err != null && err.type() != ErrorType.CANCELLED) {
                        UiDialogs.showAppError(host.ownerWindow(),
                                Messages.get("dialog.error.title"), project.title(), err);
                    }
                    if (!outcome.manualDownloads().isEmpty()) {
                        UiDialogs.showManualDownloads(host.ownerWindow(), outcome.manualDownloads());
                    }
                }
            });
        });
    }

    private void updatePager() {
        int page = (currentOffset / PAGE_SIZE) + 1;
        int totalPages = Math.max(1, (totalHits + PAGE_SIZE - 1) / PAGE_SIZE);
        pageLabel.setText(Messages.get("resource.page.info", page, totalPages, totalHits));
        prevButton.setDisable(host.isBusy() || currentOffset <= 0);
        nextButton.setDisable(host.isBusy() || currentOffset + PAGE_SIZE >= totalHits);
    }

    void retranslate() {
        for (var entry : platformButtons.entrySet()) {
            entry.getValue().setText(entry.getKey().displayName());
        }
        for (var entry : typeButtons.entrySet()) {
            entry.getValue().setText(entry.getKey().displayName());
        }
        targetLabel.setText(Messages.get("resource.label.targetVersion"));
        searchField.setPromptText(Messages.get("resource.search.prompt"));
        searchButton.setText(Messages.get("resource.button.search"));
        emptyLabel.setText(Messages.get("resource.empty"));
        prevButton.setText(Messages.get("resource.button.prevPage"));
        nextButton.setText(Messages.get("resource.button.nextPage"));
        placeholderTitle.setText(Messages.get("resource.curseforge.placeholderTitle"));
        placeholderBody.setText(Messages.get("resource.curseforge.placeholderBody"));

        targetButtonCell.refresh();
        mcVersionButtonCell.refresh();
        loaderButtonCell.refresh();
        sortButtonCell.refresh();
        targetBox.setCellFactory(list -> new FormattedCell<>(this::formatTarget));
        mcVersionBox.setCellFactory(list -> new FormattedCell<>(this::formatMcFilter));
        loaderBox.setCellFactory(list -> new FormattedCell<>(this::formatLoaderFilter));
        sortBox.setCellFactory(list -> new FormattedCell<>(SortOrder::displayName));
        updatePager();
        resultList.refresh();
    }

    private String formatTarget(TargetChoice choice) {
        if (choice.isShared()) {
            return Messages.get("resource.target.shared");
        }
        InstalledVersion iv = choice.version();
        return iv.loaderSummary().isEmpty()
                ? iv.id()
                : iv.id() + " (" + iv.loaderSummary() + ")";
    }

    private String formatMcFilter(String v) {
        return v == null || v.isEmpty() ? Messages.get("resource.filter.anyVersion") : v;
    }

    private String formatLoaderFilter(LoaderId loader) {
        return loader == null || !loader.isModLoader()
                ? Messages.get("resource.filter.anyLoader")
                : loader.displayName();
    }

    private static final class FormattedCell<T> extends ListCell<T> {
        private final java.util.function.Function<T, String> formatter;

        FormattedCell(java.util.function.Function<T, String> formatter) {
            this.formatter = formatter;
        }

        @Override
        protected void updateItem(T item, boolean empty) {
            super.updateItem(item, empty);
            setText(empty || item == null ? null : formatter.apply(item));
        }

        void refresh() {
            T current = getItem();
            setText(current == null || isEmpty() ? null : formatter.apply(current));
        }
    }
}
