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

import io.github.mcxz.app.application.AppContext;
import io.github.mcxz.app.application.AppService;
import io.github.mcxz.app.application.InstallPlanner;
import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.application.Installer;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.MinecraftVersion;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.domain.SourceMode;
import io.github.mcxz.app.domain.VersionCategory;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.filesystem.MinecraftLayout;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.loader.LoaderOptions;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.runtime.UserConfig;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.RowConstraints;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import javafx.util.StringConverter;

/**
 * Coordinates the JavaFX installer window with {@link AppService}.
 *
 * <p>All network and file-system work runs on {@link #worker}; the FX
 * application thread only updates controls and reads user selections.
 */
public final class MainController implements MainHost {

    private enum AppMode {
        GAME,
        MODPACK,
        RESOURCES
    }

    private static final String AUTO_LANGUAGE_TAG = "auto";
    private static final String INSTALLED_TAB_TAG = "INSTALLED";
    private static final String THEME_DARK = "dark";
    private static final String THEME_LIGHT = "light";

    private final AppContext context;
    private final AppService service;
    private final UserConfig config;
    private final ExecutorService worker;

    private final AtomicBoolean activeRun = new AtomicBoolean(false);
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);
    private final AtomicLong versionLoadGen = new AtomicLong();
    private final AtomicLong loaderLoadGen = new AtomicLong();
    private final AtomicLong companionGen = new AtomicLong();
    private final AtomicLong installedScanGen = new AtomicLong();
    private final AtomicLong planGen = new AtomicLong();
    private final AtomicReference<InstallProgress> pendingProgress = new AtomicReference<>();
    private final AtomicBoolean progressScheduled = new AtomicBoolean(false);
    private final PauseTransition directoryDebounce = new PauseTransition(Duration.millis(250));

    private final List<MinecraftVersion> allVersions = new ArrayList<>();
    private final Map<VersionCategory, ToggleButton> categoryTabs =
            new EnumMap<>(VersionCategory.class);
    private final Map<LoaderId, RadioButton> loaderRadios = new EnumMap<>(LoaderId.class);
    private final int[] categoryCounts = new int[VersionCategory.values().length];

    private final BorderPane root = new BorderPane();
    private final LogWindow logWindow = new LogWindow();
    private final IconCache iconCache = new IconCache();

    // Top mode navigation
    private final ToggleGroup modeGroup = new ToggleGroup();
    private final ToggleButton gameModeTab = new ToggleButton();
    private final ToggleButton modpackModeTab = new ToggleButton();
    private final ToggleButton resourcesModeTab = new ToggleButton();
    private AppMode activeMode = AppMode.GAME;
    private javafx.scene.Node gameModeContent;
    private ModpackPane modpackPane;
    private ResourceBrowserPane resourceBrowserPane;

    // Header & menus
    private final Menu viewMenu = new Menu();
    private final MenuItem logMenuItem = new MenuItem();
    private final Label titleLabel = new Label();
    private final Label subtitleLabel = new Label();
    private final Label languageCaption = new Label();
    private final ComboBox<String> languageBox = new ComboBox<>();
    private final FormattedCell<String> languageButtonCell = new FormattedCell<>(this::languageLabel);
    private final Label sourceModeLabel = new Label();
    private final ComboBox<SourceMode> sourceModeBox = new ComboBox<>();
    private final FormattedCell<SourceMode> sourceModeButtonCell =
            new FormattedCell<>(SourceMode::displayName);
    private final Label concurrencyLabel = new Label();
    private final ComboBox<Integer> concurrencyBox = new ComboBox<>();
    private final FormattedCell<Integer> concurrencyButtonCell =
            new FormattedCell<>(this::formatConcurrency);
    private final Button themeButton = new Button();
    private final Button logButton = new Button();

    // Directory & isolation card
    private final Label directorySectionLabel = new Label();
    private final TextField directoryField = new TextField();
    private final Tooltip directoryTooltip = new Tooltip();
    private final Button browseButton = new Button();
    private final Button openDirButton = new Button();
    private final CheckBox autoDotMinecraftBox = new CheckBox();
    private final CheckBox versionIsolationBox = new CheckBox();
    private final Label resolvedRootLabel = new Label();
    private final Tooltip resolvedRootTooltip = new Tooltip();
    private final Label installedCountLabel = new Label();

    // Version card
    private final Label versionHeading = new Label();
    private final Label versionCountLabel = new Label();
    private final Button refreshButton = new Button();
    private final TextField filterField = new TextField();
    private final Button clearSearchButton = new Button();
    private final ToggleGroup categoryGroup = new ToggleGroup();
    private final ToggleButton installedTab = new ToggleButton();
    private final ListView<MinecraftVersion> versionList = new ListView<>();
    private final ListView<InstalledVersion> installedList = new ListView<>();
    private final Label installedEmptyLabel = new Label();

    // Loader & summary cards
    private final Label loaderHeading = new Label();
    private final ToggleGroup loaderGroup = new ToggleGroup();
    private final Label loaderVersionLabel = new Label();
    private final ComboBox<LoaderVersion> loaderVersionBox = new ComboBox<>();
    private final FormattedCell<LoaderVersion> loaderVersionButtonCell =
            new FormattedCell<>(this::formatLoaderVersion);
    private final Label customVersionLabel = new Label();
    private final TextField customVersionField = new TextField();
    private final Label customVersionHintLabel = new Label();
    private final CheckBox companionApiBox = new CheckBox();
    private final Label companionApiHintLabel = new Label();

    private final Label summaryHeading = new Label();
    private final Label summaryVersionKeyLabel = new Label();
    private final Label summaryVersionValLabel = new Label();
    private final Label summaryDirKeyLabel = new Label();
    private final Label summaryDirValLabel = new Label();
    private final Label summaryIsoKeyLabel = new Label();
    private final Label summaryIsoValLabel = new Label();
    private final Label summarySourceKeyLabel = new Label();
    private final Label summarySourceValLabel = new Label();

    // Footer
    private final Label statusLabel = new Label();
    private final Label stepLabel = new Label();
    private final ProgressBar progressBar = new ProgressBar(0);
    private final Button installButton = new Button();

    private VersionCategory activeCategory = VersionCategory.RELEASE;
    private boolean showingInstalledTab;
    private boolean darkTheme;
    private volatile List<InstalledVersion> allInstalledVersions = List.of();
    private volatile Set<String> installedVersions = Set.of();
    private volatile Map<String, Integer> installedCountsByMc = Map.of();
    private String statusTextKey = "status.ready";
    private Object[] statusTextArgs = new Object[0];
    private boolean userTriggeredLanguageChange;
    private boolean userTriggeredSourceChange;
    private boolean userTriggeredConcurrencyChange;
    private boolean suppressDirectoryPersist;
    private boolean restoringSelection;
    private String lastSelectedVersionId;

    public MainController(AppContext context) {
        this(context, UserConfig.open());
    }

    public MainController(AppContext context, UserConfig config) {
        this.context = context;
        this.service = context.service();
        this.config = config;
        this.worker = Executors.newFixedThreadPool(3, runnable -> {
            Thread thread = new Thread(runnable, "mcxz-worker");
            thread.setDaemon(true);
            return thread;
        });

        logWindow.setOnVisibilityChanged(this::refreshLogMenuItem);
        directoryDebounce.setOnFinished(event -> {
            persistDirectoryIfValid();
            refreshInstalledVersions();
        });
        build();
        restoreSettings();
        Messages.addListener(() -> Platform.runLater(this::retranslate));
        retranslate();
    }

    public Parent root() {
        return root;
    }

    public void start() {
        loadVersions();
        refreshInstalledVersions();
    }

    public void shutdown() {
        cancelRequested.set(true);
        flushDirectoryChange();
        if (config != null) {
            config.save();
        }
        worker.shutdownNow();
        iconCache.shutdown();
        logWindow.close();
    }

    public void appendLogLine(String line) {
        logWindow.append(line);
    }

    private void build() {
        root.getStyleClass().add("app-root");

        MenuBar menuBar = buildMenuBar();
        VBox header = buildHeader();
        HBox modeBar = buildModeBar();
        root.setTop(new VBox(menuBar, header, modeBar));

        VBox directoryCard = buildDirectoryCard();
        VBox versionCard = buildVersionCard();
        VBox rightColumn = new VBox(12, buildLoaderCard(), buildSummaryCard());
        rightColumn.setMinWidth(0);
        rightColumn.setMaxWidth(Double.MAX_VALUE);

        ScrollPane rightScroll = new ScrollPane(rightColumn);
        rightScroll.setFitToWidth(true);
        rightScroll.setFitToHeight(false);
        rightScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        rightScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        rightScroll.getStyleClass().add("card-scroll");
        rightScroll.setMinWidth(0);
        rightScroll.setMinHeight(0);

        GridPane columns = new GridPane();
        columns.setHgap(12);
        columns.setMinWidth(0);
        columns.setMinHeight(0);
        ColumnConstraints leftCol = new ColumnConstraints();
        leftCol.setPercentWidth(50);
        leftCol.setHgrow(Priority.ALWAYS);
        leftCol.setFillWidth(true);
        ColumnConstraints rightCol = new ColumnConstraints();
        rightCol.setPercentWidth(50);
        rightCol.setHgrow(Priority.ALWAYS);
        rightCol.setFillWidth(true);
        RowConstraints mainRow = new RowConstraints();
        mainRow.setVgrow(Priority.ALWAYS);
        mainRow.setFillHeight(true);
        columns.getColumnConstraints().addAll(leftCol, rightCol);
        columns.getRowConstraints().add(mainRow);
        columns.add(versionCard, 0, 0);
        columns.add(rightScroll, 1, 0);

        this.gameModeContent = columns;
        this.modpackPane = new ModpackPane(this);
        this.resourceBrowserPane = new ResourceBrowserPane(this);
        modpackPane.root().setVisible(false);
        modpackPane.root().setManaged(false);
        resourceBrowserPane.root().setVisible(false);
        resourceBrowserPane.root().setManaged(false);

        StackPane modeStack = new StackPane(gameModeContent, modpackPane.root(), resourceBrowserPane.root());
        modeStack.setMinWidth(0);
        modeStack.setMinHeight(0);
        VBox.setVgrow(modeStack, Priority.ALWAYS);

        VBox body = new VBox(12, directoryCard, modeStack);
        body.setPadding(new Insets(12, 16, 12, 16));
        body.setMinWidth(0);
        body.setMinHeight(0);
        VBox.setVgrow(body, Priority.ALWAYS);
        root.setCenter(body);

        root.setBottom(buildFooter());
    }

    private HBox buildModeBar() {
        configureModeTab(gameModeTab, AppMode.GAME);
        configureModeTab(modpackModeTab, AppMode.MODPACK);
        configureModeTab(resourcesModeTab, AppMode.RESOURCES);
        gameModeTab.setSelected(true);

        modeGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (newT == null) {
                if (oldT != null) {
                    oldT.setSelected(true);
                }
                return;
            }
            switchMode((AppMode) newT.getUserData());
        });

        HBox bar = new HBox(6, gameModeTab, modpackModeTab, resourcesModeTab);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("mode-bar");
        return bar;
    }

    private void configureModeTab(ToggleButton tab, AppMode mode) {
        tab.getStyleClass().add("mode-tab");
        tab.setMinWidth(Region.USE_PREF_SIZE);
        tab.setToggleGroup(modeGroup);
        tab.setUserData(mode);
    }

    private void switchMode(AppMode mode) {
        activeMode = mode;
        boolean isGame = mode == AppMode.GAME;
        boolean isModpack = mode == AppMode.MODPACK;
        boolean isResources = mode == AppMode.RESOURCES;

        gameModeContent.setVisible(isGame);
        gameModeContent.setManaged(isGame);
        modpackPane.root().setVisible(isModpack);
        modpackPane.root().setManaged(isModpack);
        resourceBrowserPane.root().setVisible(isResources);
        resourceBrowserPane.root().setManaged(isResources);

        updateInstallButtonVisibility();
        if (isModpack) {
            modpackPane.onActivated();
        } else if (isResources) {
            resourceBrowserPane.onActivated();
        }
    }

    private void updateInstallButtonVisibility() {
        boolean show = activeMode == AppMode.GAME || activeRun.get();
        installButton.setVisible(show);
        installButton.setManaged(show);
    }

    private MenuBar buildMenuBar() {
        logMenuItem.setOnAction(event -> toggleLogWindow());
        viewMenu.getItems().add(logMenuItem);
        return new MenuBar(viewMenu);
    }

    private VBox buildHeader() {
        titleLabel.getStyleClass().add("app-title");
        titleLabel.setMinWidth(0);
        titleLabel.setMinHeight(Region.USE_PREF_SIZE);
        subtitleLabel.getStyleClass().add("app-subtitle");
        subtitleLabel.setMinWidth(0);
        subtitleLabel.setMinHeight(Region.USE_PREF_SIZE);
        VBox titles = new VBox(2, titleLabel, subtitleLabel);
        titles.setMinWidth(0);
        HBox.setHgrow(titles, Priority.ALWAYS);

        languageCaption.getStyleClass().add("header-control-label");
        languageCaption.setMinWidth(Region.USE_PREF_SIZE);
        languageBox.setPrefWidth(116);
        languageBox.setMinWidth(96);
        languageBox.setItems(FXCollections.observableArrayList(
                AUTO_LANGUAGE_TAG, Messages.tag(Messages.CHINESE), Messages.tag(Messages.ENGLISH)));
        languageBox.setButtonCell(languageButtonCell);
        languageBox.setCellFactory(list -> new FormattedCell<>(this::languageLabel));
        languageBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(String tag) {
                return tag == null ? "" : languageLabel(tag);
            }

            @Override
            public String fromString(String string) {
                return AUTO_LANGUAGE_TAG;
            }
        });
        languageBox.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            if (newV != null && userTriggeredLanguageChange) {
                onLanguageChosen(newV);
            }
        });

        sourceModeLabel.getStyleClass().add("header-control-label");
        sourceModeLabel.setMinWidth(Region.USE_PREF_SIZE);
        sourceModeBox.setPrefWidth(148);
        sourceModeBox.setMinWidth(112);
        sourceModeBox.setItems(FXCollections.observableArrayList(SourceMode.values()));
        sourceModeBox.setButtonCell(sourceModeButtonCell);
        sourceModeBox.setCellFactory(list -> new FormattedCell<>(SourceMode::displayName));
        sourceModeBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(SourceMode mode) {
                return mode == null ? "" : mode.displayName();
            }

            @Override
            public SourceMode fromString(String string) {
                return SourceMode.AUTO;
            }
        });
        sourceModeBox.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            if (newV != null && userTriggeredSourceChange) {
                onSourceModeChosen(newV);
            }
            updatePlanSummary();
        });

        concurrencyLabel.getStyleClass().add("header-control-label");
        concurrencyLabel.setMinWidth(Region.USE_PREF_SIZE);
        concurrencyBox.setPrefWidth(98);
        concurrencyBox.setMinWidth(84);
        concurrencyBox.setItems(FXCollections.observableArrayList(AppContext.supportedConcurrencies()));
        concurrencyBox.setButtonCell(concurrencyButtonCell);
        concurrencyBox.setCellFactory(list -> new FormattedCell<>(this::formatConcurrency));
        concurrencyBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer threads) {
                return threads == null ? "" : formatConcurrency(threads);
            }

            @Override
            public Integer fromString(String string) {
                return AppContext.defaultConcurrency();
            }
        });
        concurrencyBox.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            if (newV != null && userTriggeredConcurrencyChange) {
                onConcurrencyChosen(newV);
            }
            updatePlanSummary();
        });

        themeButton.getStyleClass().addAll("button-secondary", "button-small");
        themeButton.setMinWidth(Region.USE_PREF_SIZE);
        themeButton.setOnAction(event -> toggleTheme());

        logButton.getStyleClass().addAll("button-secondary", "button-small");
        logButton.setMinWidth(Region.USE_PREF_SIZE);
        logButton.setOnAction(event -> toggleLogWindow());

        FlowPane controls = new FlowPane(
                8, 6,
                sourceModeLabel,
                sourceModeBox,
                concurrencyLabel,
                concurrencyBox,
                languageCaption,
                languageBox,
                themeButton,
                logButton);
        controls.setAlignment(Pos.CENTER_RIGHT);
        controls.setMinWidth(0);

        HBox row = new HBox(12, titles, controls);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("header-bar");
        controls.prefWrapLengthProperty().bind(
                Bindings.max(320.0, row.widthProperty().multiply(0.68)));
        return new VBox(row);
    }

    private VBox buildDirectoryCard() {
        directorySectionLabel.getStyleClass().add("section-title");

        directoryField.setTooltip(directoryTooltip);
        directoryField.setMinWidth(0);
        HBox.setHgrow(directoryField, Priority.ALWAYS);
        directoryField.textProperty().addListener((obs, oldV, newV) -> onDirectoryChanged());
        directoryField.setOnAction(event -> flushDirectoryChange());
        directoryField.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
            if (wasFocused && !isFocused) {
                flushDirectoryChange();
            }
        });

        browseButton.getStyleClass().add("button-secondary");
        browseButton.setMinWidth(Region.USE_PREF_SIZE);
        browseButton.setOnAction(event -> chooseDirectory());

        openDirButton.getStyleClass().add("button-secondary");
        openDirButton.setMinWidth(Region.USE_PREF_SIZE);
        openDirButton.setOnAction(event -> {
            Path target = resolvedGameDirectory();
            if (target != null) {
                UiDialogs.openDirectory(ownerWindow(), target);
            } else {
                UiDialogs.showDirectoryUnavailable(ownerWindow());
            }
        });

        HBox pathRow = new HBox(8, directoryField, browseButton, openDirButton);
        pathRow.setAlignment(Pos.CENTER_LEFT);

        autoDotMinecraftBox.selectedProperty().addListener((obs, oldV, newV) -> {
            saveBooleanConfig(UserConfig.KEY_AUTO_DOT_MINECRAFT, newV);
            updateDirectoryPreview();
            refreshInstalledVersions();
            updatePlanSummary();
        });

        versionIsolationBox.selectedProperty().addListener((obs, oldV, newV) -> {
            saveBooleanConfig(UserConfig.KEY_VERSION_ISOLATION, newV);
            updateCompanionApiHint();
            updatePlanSummary();
        });

        FlowPane toggles = new FlowPane(16, 4, autoDotMinecraftBox, versionIsolationBox);
        toggles.setAlignment(Pos.CENTER_LEFT);
        toggles.setMinWidth(0);
        toggles.setMinHeight(Region.USE_PREF_SIZE);

        resolvedRootLabel.getStyleClass().add("hint-path");
        resolvedRootLabel.setMinWidth(0);
        resolvedRootLabel.setMinHeight(Region.USE_PREF_SIZE);
        resolvedRootLabel.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        resolvedRootLabel.setTooltip(resolvedRootTooltip);
        HBox.setHgrow(resolvedRootLabel, Priority.ALWAYS);

        installedCountLabel.getStyleClass().add("muted");
        installedCountLabel.setMinWidth(Region.USE_PREF_SIZE);
        HBox previewRow = new HBox(10, resolvedRootLabel, installedCountLabel);
        previewRow.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(6, directorySectionLabel, pathRow, toggles, previewRow);
        card.getStyleClass().add("card");
        card.setMinWidth(0);
        card.setMaxWidth(Double.MAX_VALUE);
        toggles.prefWrapLengthProperty().bind(
                Bindings.max(220.0, card.widthProperty().subtract(36)));
        return card;
    }

    private VBox buildVersionCard() {
        versionHeading.getStyleClass().add("section-title");
        versionCountLabel.getStyleClass().add("muted");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        refreshButton.getStyleClass().addAll("button-secondary", "button-small");
        refreshButton.setOnAction(event -> {
            service.resetMetadataCache();
            loadVersions();
            refreshInstalledVersions();
        });

        HBox titleRow = new HBox(8, versionHeading, spacer, versionCountLabel, refreshButton);
        titleRow.setAlignment(Pos.CENTER_LEFT);

        HBox.setHgrow(filterField, Priority.ALWAYS);
        filterField.textProperty().addListener((obs, oldV, newV) -> {
            updateClearSearchVisibility();
            if (showingInstalledTab) {
                applyInstalledFilter();
            } else {
                applyFilter();
            }
        });

        clearSearchButton.getStyleClass().add("button-icon");
        clearSearchButton.setOnAction(event -> filterField.clear());
        clearSearchButton.setManaged(false);
        clearSearchButton.setVisible(false);

        HBox searchRow = new HBox(6, filterField, clearSearchButton);
        searchRow.setAlignment(Pos.CENTER_LEFT);

        FlowPane tabBar = new FlowPane(6, 6);
        tabBar.setAlignment(Pos.CENTER_LEFT);
        tabBar.setMinWidth(0);
        tabBar.setMinHeight(Region.USE_PREF_SIZE);
        for (VersionCategory category : VersionCategory.values()) {
            ToggleButton tab = new ToggleButton();
            tab.getStyleClass().add("pill-tab");
            tab.setMinWidth(Region.USE_PREF_SIZE);
            tab.setToggleGroup(categoryGroup);
            tab.setUserData(category);
            if (category == activeCategory) {
                tab.setSelected(true);
            }
            categoryTabs.put(category, tab);
            tabBar.getChildren().add(tab);
        }
        installedTab.getStyleClass().add("pill-tab");
        installedTab.setMinWidth(Region.USE_PREF_SIZE);
        installedTab.setToggleGroup(categoryGroup);
        installedTab.setUserData(INSTALLED_TAB_TAG);
        tabBar.getChildren().add(installedTab);

        categoryGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (newT == null) {
                if (oldT != null) {
                    oldT.setSelected(true);
                }
                return;
            }
            Object data = newT.getUserData();
            if (INSTALLED_TAB_TAG.equals(data)) {
                showInstalledView(true);
            } else if (data instanceof VersionCategory cat) {
                showInstalledView(false);
                selectCategory(cat);
            }
        });

        versionList.getStyleClass().add("version-list");
        versionList.setMinHeight(120);
        versionList.setPrefHeight(260);
        versionList.setCellFactory(list -> new VersionListCell(() -> installedCountsByMc));
        versionList.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            if (!restoringSelection) {
                onVersionSelected(newV);
            }
        });

        installedEmptyLabel.getStyleClass().add("muted");
        installedEmptyLabel.setWrapText(true);
        installedList.getStyleClass().add("version-list");
        installedList.setMinHeight(120);
        installedList.setPrefHeight(260);
        installedList.setPlaceholder(installedEmptyLabel);
        installedList.setCellFactory(list -> new InstalledVersionCell(
                item -> UiDialogs.openDirectory(ownerWindow(), item.versionDirectory()),
                item -> UiDialogs.openDirectory(ownerWindow(), item.modsDirectory()),
                this::onDeleteInstalledVersion));
        installedList.setVisible(false);
        installedList.setManaged(false);

        StackPane listStack = new StackPane(versionList, installedList);
        listStack.setMinHeight(120);
        VBox.setVgrow(listStack, Priority.ALWAYS);

        VBox card = new VBox(8, titleRow, searchRow, tabBar, listStack);
        card.getStyleClass().add("card");
        card.setMinWidth(0);
        card.setMinHeight(0);
        card.setMaxWidth(Double.MAX_VALUE);
        card.setMaxHeight(Double.MAX_VALUE);
        tabBar.prefWrapLengthProperty().bind(
                Bindings.max(200.0, card.widthProperty().subtract(36)));
        return card;
    }

    private VBox buildLoaderCard() {
        loaderHeading.getStyleClass().add("section-title");

        FlowPane loaderFlow = new FlowPane(8, 8);
        loaderFlow.setAlignment(Pos.CENTER_LEFT);
        loaderFlow.setMinWidth(0);
        loaderFlow.setMinHeight(Region.USE_PREF_SIZE);
        for (LoaderId id : LoaderId.values()) {
            RadioButton rb = new RadioButton();
            rb.getStyleClass().add("loader-choice");
            rb.setMinWidth(Region.USE_PREF_SIZE);
            rb.setToggleGroup(loaderGroup);
            rb.setUserData(id);
            if (id == LoaderId.VANILLA) {
                rb.setSelected(true);
            }
            loaderRadios.put(id, rb);
            loaderFlow.getChildren().add(rb);
        }
        loaderGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (newT != null) {
                onLoaderSelected((LoaderId) newT.getUserData());
            }
        });

        loaderVersionBox.setMaxWidth(Double.MAX_VALUE);
        loaderVersionBox.setDisable(true);
        loaderVersionBox.setButtonCell(loaderVersionButtonCell);
        loaderVersionBox.setCellFactory(list -> new FormattedCell<>(this::formatLoaderVersion));
        loaderVersionBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(LoaderVersion version) {
                if (version == null) {
                    return "";
                }
                return formatLoaderVersion(version);
            }

            @Override
            public LoaderVersion fromString(String string) {
                return null;
            }
        });
        loaderVersionBox.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            updateCompanionApiHint();
            updateCustomVersionFeedback();
            updatePlanSummary();
        });
        VBox loaderVersionRow = new VBox(5, loaderVersionLabel, loaderVersionBox);

        customVersionField.setMaxWidth(Double.MAX_VALUE);
        customVersionField.textProperty().addListener((obs, oldV, newV) -> {
            updateCustomVersionFeedback();
            updatePlanSummary();
        });
        customVersionHintLabel.getStyleClass().add("muted");
        customVersionHintLabel.setWrapText(true);
        customVersionHintLabel.setMinHeight(Region.USE_PREF_SIZE);
        VBox customVersionRow = new VBox(5, customVersionLabel, customVersionField, customVersionHintLabel);

        companionApiBox.setVisible(false);
        companionApiBox.setManaged(false);
        companionApiBox.selectedProperty().addListener((obs, oldV, newV) -> {
            updateCompanionApiHint();
            updatePlanSummary();
        });
        companionApiHintLabel.getStyleClass().add("muted");
        companionApiHintLabel.setWrapText(true);
        companionApiHintLabel.setMinHeight(Region.USE_PREF_SIZE);
        companionApiHintLabel.setVisible(false);
        companionApiHintLabel.setManaged(false);

        VBox card = new VBox(10, loaderHeading, loaderFlow, loaderVersionRow,
                customVersionRow, companionApiBox, companionApiHintLabel);
        card.getStyleClass().add("card");
        card.setMinWidth(0);
        card.setMinHeight(Region.USE_PREF_SIZE);
        card.setMaxWidth(Double.MAX_VALUE);
        loaderFlow.prefWrapLengthProperty().bind(
                Bindings.max(200.0, card.widthProperty().subtract(36)));
        return card;
    }

    private VBox buildSummaryCard() {
        summaryHeading.getStyleClass().add("section-title");

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(7);
        grid.setMinWidth(0);
        ColumnConstraints kCol = new ColumnConstraints();
        kCol.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints vCol = new ColumnConstraints();
        vCol.setHgrow(Priority.ALWAYS);
        vCol.setFillWidth(true);
        grid.getColumnConstraints().addAll(kCol, vCol);

        summaryVersionKeyLabel.getStyleClass().add("muted");
        summaryDirKeyLabel.getStyleClass().add("muted");
        summaryIsoKeyLabel.getStyleClass().add("muted");
        summarySourceKeyLabel.getStyleClass().add("muted");
        summaryVersionKeyLabel.setMinWidth(Region.USE_PREF_SIZE);
        summaryDirKeyLabel.setMinWidth(Region.USE_PREF_SIZE);
        summaryIsoKeyLabel.setMinWidth(Region.USE_PREF_SIZE);
        summarySourceKeyLabel.setMinWidth(Region.USE_PREF_SIZE);

        summaryDirValLabel.getStyleClass().add("hint-path");
        summaryVersionValLabel.setWrapText(true);
        summaryVersionValLabel.setMinWidth(0);
        summaryVersionValLabel.setMinHeight(Region.USE_PREF_SIZE);
        summaryDirValLabel.setWrapText(true);
        summaryDirValLabel.setMinWidth(0);
        summaryDirValLabel.setMinHeight(Region.USE_PREF_SIZE);
        summaryIsoValLabel.setWrapText(true);
        summaryIsoValLabel.setMinWidth(0);
        summaryIsoValLabel.setMinHeight(Region.USE_PREF_SIZE);
        summarySourceValLabel.setWrapText(true);
        summarySourceValLabel.setMinWidth(0);
        summarySourceValLabel.setMinHeight(Region.USE_PREF_SIZE);

        grid.add(summaryVersionKeyLabel, 0, 0);
        grid.add(summaryVersionValLabel, 1, 0);
        grid.add(summaryDirKeyLabel, 0, 1);
        grid.add(summaryDirValLabel, 1, 1);
        grid.add(summaryIsoKeyLabel, 0, 2);
        grid.add(summaryIsoValLabel, 1, 2);
        grid.add(summarySourceKeyLabel, 0, 3);
        grid.add(summarySourceValLabel, 1, 3);

        VBox card = new VBox(8, summaryHeading, grid);
        card.getStyleClass().addAll("card", "card-subtle");
        card.setMinWidth(0);
        card.setMinHeight(Region.USE_PREF_SIZE);
        card.setMaxWidth(Double.MAX_VALUE);
        return card;
    }

    private VBox buildFooter() {
        statusLabel.getStyleClass().add("status-label");
        statusLabel.setMinWidth(0);
        statusLabel.setMinHeight(Region.USE_PREF_SIZE);
        statusLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(statusLabel, Priority.ALWAYS);

        stepLabel.getStyleClass().add("step-label");
        stepLabel.setMinWidth(0);
        stepLabel.setMinHeight(Region.USE_PREF_SIZE);
        stepLabel.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        HBox topRow = new HBox(12, statusLabel, stepLabel);
        topRow.setAlignment(Pos.CENTER_LEFT);

        progressBar.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(progressBar, Priority.ALWAYS);

        installButton.getStyleClass().add("button-primary");
        installButton.setMinWidth(Region.USE_PREF_SIZE);
        installButton.setDisable(true);
        installButton.setOnAction(event -> onInstall());

        HBox bottomRow = new HBox(12, progressBar, installButton);
        bottomRow.setAlignment(Pos.CENTER_LEFT);

        VBox footer = new VBox(6, topRow, bottomRow);
        footer.getStyleClass().add("footer-bar");
        stepLabel.maxWidthProperty().bind(footer.widthProperty().multiply(0.45));
        return footer;
    }

    private void restoreSettings() {
        suppressDirectoryPersist = true;
        try {
            String storedDir = config == null ? "" : config.get(UserConfig.KEY_GAME_DIR, "");
            if (storedDir == null || storedDir.isBlank()) {
                directoryField.setText(McxzLauncher.defaultGameDirectory().toString());
            } else {
                directoryField.setText(storedDir);
            }
            boolean autoDot = config == null || config.getBoolean(UserConfig.KEY_AUTO_DOT_MINECRAFT, true);
            boolean isolated = config == null || config.getBoolean(UserConfig.KEY_VERSION_ISOLATION, true);
            autoDotMinecraftBox.setSelected(autoDot);
            versionIsolationBox.setSelected(isolated);
        } finally {
            suppressDirectoryPersist = false;
        }

        selectStoredSourceMode();
        selectStoredConcurrency();
        selectStoredLanguage();
        restoreStoredTheme();
        updateDirectoryPreview();
    }

    private void selectStoredSourceMode() {
        SourceMode stored = SourceMode.fromName(
                config == null ? null : config.get(UserConfig.KEY_SOURCE, "AUTO"));
        userTriggeredSourceChange = false;
        try {
            sourceModeBox.getSelectionModel().select(stored);
            context.setSourceMode(stored);
        } finally {
            userTriggeredSourceChange = true;
        }
    }

    private void onSourceModeChosen(SourceMode mode) {
        if (config != null) {
            config.setEnum(UserConfig.KEY_SOURCE, mode);
            config.save();
        }
        context.setSourceMode(mode);
        service.resetMetadataCache();
        logThroughLogger("status.sourceModeChanged", mode.name());
        updatePlanSummary();
        if (allVersions.isEmpty() && !activeRun.get()) {
            loadVersions();
        }
    }

    private void selectStoredConcurrency() {
        int fallback = AppContext.defaultConcurrency();
        int stored = config == null ? fallback : config.getInt(UserConfig.KEY_CONCURRENCY, fallback);
        List<Integer> presets = AppContext.supportedConcurrencies();
        int chosen = presets.contains(stored) ? stored : fallback;
        userTriggeredConcurrencyChange = false;
        try {
            concurrencyBox.getSelectionModel().select(Integer.valueOf(chosen));
            context.setConcurrency(chosen);
        } finally {
            userTriggeredConcurrencyChange = true;
        }
    }

    private void onConcurrencyChosen(int threads) {
        if (config != null) {
            config.set(UserConfig.KEY_CONCURRENCY, Integer.toString(threads));
            config.save();
        }
        context.setConcurrency(threads);
        logThroughLogger("status.concurrencyChanged", threads);
    }

    private void restoreStoredTheme() {
        String stored = config == null ? THEME_LIGHT : config.get(UserConfig.KEY_THEME, THEME_LIGHT);
        applyTheme(THEME_DARK.equalsIgnoreCase(stored), false);
    }

    private void toggleTheme() {
        applyTheme(!darkTheme, true);
    }

    private void applyTheme(boolean dark, boolean persist) {
        darkTheme = dark;
        UiDialogs.setDarkTheme(dark);
        UiDialogs.applyThemeClass(root, dark);
        logWindow.setDarkTheme(dark);
        updateThemeButtonText();
        if (persist && config != null) {
            config.set(UserConfig.KEY_THEME, dark ? THEME_DARK : THEME_LIGHT);
            config.save();
        }
    }

    private void updateThemeButtonText() {
        themeButton.setText(Messages.get(darkTheme ? "app.button.theme.light" : "app.button.theme.dark"));
    }

    private void selectStoredLanguage() {
        String tag = config == null
                ? AUTO_LANGUAGE_TAG
                : config.get(UserConfig.KEY_LANGUAGE, AUTO_LANGUAGE_TAG);
        userTriggeredLanguageChange = false;
        try {
            Messages.setLocale(Messages.fromTag(tag));
            languageBox.getSelectionModel().select(
                    languageBox.getItems().contains(tag) ? tag : AUTO_LANGUAGE_TAG);
        } finally {
            userTriggeredLanguageChange = true;
        }
    }

    private void onLanguageChosen(String tag) {
        if (config != null) {
            config.set(UserConfig.KEY_LANGUAGE, tag);
            config.save();
        }
        Messages.setLocale(Messages.fromTag(tag));
    }

    private void saveBooleanConfig(String key, boolean value) {
        if (config != null && !suppressDirectoryPersist) {
            config.set(key, Boolean.toString(value));
            config.save();
        }
    }

    private void onDirectoryChanged() {
        updateDirectoryPreview();
        updatePlanSummary();
        if (!suppressDirectoryPersist) {
            directoryDebounce.playFromStart();
        }
    }

    private void flushDirectoryChange() {
        directoryDebounce.stop();
        persistDirectoryIfValid();
        refreshInstalledVersions();
    }

    private void persistDirectoryIfValid() {
        if (config != null && !suppressDirectoryPersist) {
            String raw = directoryField.getText();
            if (raw != null && !raw.isBlank()) {
                config.set(UserConfig.KEY_GAME_DIR, raw.trim());
                config.save();
            }
        }
    }

    private void chooseDirectory() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(Messages.get("app.dialog.chooseDirectory"));
        Path current = pathOf(directoryField.getText());
        if (current != null && java.nio.file.Files.isDirectory(current)) {
            chooser.setInitialDirectory(current.toFile());
        }
        File chosen = chooser.showDialog(ownerWindow());
        if (chosen != null) {
            directoryField.setText(chosen.toPath().toAbsolutePath().normalize().toString());
            flushDirectoryChange();
        }
    }



    private void updateDirectoryPreview() {
        Path resolved = resolvedGameDirectory();
        if (resolved == null) {
            resolvedRootLabel.setText(Messages.get("app.label.resolvedRoot.empty"));
            resolvedRootTooltip.setText("");
        } else {
            String pathText = resolved.toString();
            resolvedRootLabel.setText(Messages.get("app.label.resolvedRoot", pathText));
            resolvedRootTooltip.setText(pathText);
        }
        openDirButton.setDisable(resolved == null);

        int count = installedVersions.size();
        installedCountLabel.setText(count == 0
                ? Messages.get("app.label.installedVersions.none")
                : Messages.get("app.label.installedVersions", count));
    }

    private void doRefreshInstalledVersions() {
        Path resolved = resolvedGameDirectory();
        long gen = installedScanGen.incrementAndGet();
        if (resolved == null) {
            allInstalledVersions = List.of();
            installedVersions = Set.of();
            installedCountsByMc = Map.of();
            updateDirectoryPreview();
            updateInstalledTabLabel();
            applyInstalledFilter();
            versionList.refresh();
            updateCustomVersionFeedback();
            return;
        }
        worker.submit(() -> {
            List<InstalledVersion> found = service.listInstalledVersions(resolved);
            Set<String> ids = found.stream()
                    .map(InstalledVersion::id)
                    .collect(Collectors.toUnmodifiableSet());
            Map<String, Integer> byMc = new HashMap<>();
            for (InstalledVersion iv : found) {
                byMc.merge(iv.minecraftVersion(), 1, Integer::sum);
                if (!iv.id().equals(iv.minecraftVersion())) {
                    byMc.merge(iv.id(), 1, Integer::sum);
                }
            }
            Map<String, Integer> counts = Map.copyOf(byMc);
            Platform.runLater(() -> {
                if (gen != installedScanGen.get()) {
                    return;
                }
                allInstalledVersions = found;
                installedVersions = ids;
                installedCountsByMc = counts;
                updateDirectoryPreview();
                updateInstalledTabLabel();
                applyInstalledFilter();
                versionList.refresh();
                updateCustomVersionFeedback();
                if (modpackPane != null) {
                    modpackPane.refreshInstalledHints();
                }
                if (resourceBrowserPane != null) {
                    resourceBrowserPane.refreshInstalledTargets();
                }
            });
        });
    }

    private void showInstalledView(boolean show) {
        showingInstalledTab = show;
        versionList.setVisible(!show);
        versionList.setManaged(!show);
        installedList.setVisible(show);
        installedList.setManaged(show);
        if (show) {
            applyInstalledFilter();
        } else {
            versionCountLabel.setText(Messages.get("app.label.versionCount", versionList.getItems().size()));
        }
    }

    private void applyInstalledFilter() {
        String query = filterField.getText() == null
                ? ""
                : filterField.getText().trim().toLowerCase(Locale.ROOT);
        List<InstalledVersion> filtered = new ArrayList<>();
        for (InstalledVersion iv : allInstalledVersions) {
            if (!query.isEmpty()
                    && !iv.id().toLowerCase(Locale.ROOT).contains(query)
                    && !iv.minecraftVersion().toLowerCase(Locale.ROOT).contains(query)
                    && !iv.loaderSummary().toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            filtered.add(iv);
        }
        installedList.setItems(FXCollections.observableArrayList(filtered));
        if (showingInstalledTab) {
            versionCountLabel.setText(Messages.get("app.label.versionCount", filtered.size()));
        }
    }

    private void updateInstalledTabLabel() {
        int count = allInstalledVersions.size();
        installedTab.setText(count > 0
                ? Messages.get("app.tab.installed") + " (" + count + ")"
                : Messages.get("app.tab.installed"));
    }

    private void onDeleteInstalledVersion(InstalledVersion item) {
        if (item == null || activeRun.get()) {
            return;
        }
        Path resolved = resolvedGameDirectory();
        if (resolved == null) {
            return;
        }
        if (!UiDialogs.confirmDeleteVersion(ownerWindow(), item)) {
            return;
        }
        background(() -> {
            service.deleteInstalledVersion(resolved, item.id());
            return item.id();
        }, deletedId -> {
            setStatusKey("status.versionDeleted", deletedId);
            refreshInstalledVersions();
        }, error -> UiDialogs.showAppError(
                ownerWindow(),
                Messages.get("dialog.error.title"),
                Messages.get("dialog.delete.title"),
                error));
    }

    private void loadVersions() {
        long gen = versionLoadGen.incrementAndGet();
        refreshButton.setDisable(true);
        setStatusKey("status.fetchingVersions");
        boolean mirror = sourceModeBox.getValue() == null
                || sourceModeBox.getValue().prefersMirrorMetadata();
        background(() -> service.listMinecraftVersions(true, mirror), versions -> {
            if (gen != versionLoadGen.get()) {
                return;
            }
            allVersions.clear();
            allVersions.addAll(versions);
            updateCategoryCounts();
            applyFilter();
            if (versionList.getSelectionModel().getSelectedItem() == null
                    && !versionList.getItems().isEmpty()) {
                versionList.getSelectionModel().selectFirst();
            }
            setStatusKey("status.fetchedVersions", versions.size());
            refreshButton.setDisable(activeRun.get());
            if (resourceBrowserPane != null) {
                resourceBrowserPane.refreshMinecraftVersionChoices();
            }
        }, error -> {
            if (gen != versionLoadGen.get()) {
                return;
            }
            refreshButton.setDisable(activeRun.get());
            setStatusKey("status.fetchVersionsFailed");
            logThroughLogger("status.manifestUnreadable", error.describe(Messages.ENGLISH));
            UiDialogs.showAppError(
                    ownerWindow(),
                    Messages.get("dialog.error.title"),
                    Messages.get("status.fetchVersionsFailed"),
                    error);
        });
    }

    private void selectCategory(VersionCategory category) {
        activeCategory = category;
        applyFilter();
    }

    private void applyFilter() {
        String query = filterField.getText() == null
                ? ""
                : filterField.getText().trim().toLowerCase(Locale.ROOT);
        MinecraftVersion previouslySelected = versionList.getSelectionModel().getSelectedItem();

        List<MinecraftVersion> filtered = new ArrayList<>();
        for (MinecraftVersion version : allVersions) {
            if (!activeCategory.accepts(version, isAprilFools(version))) {
                continue;
            }
            if (!query.isEmpty() && !version.id().toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            filtered.add(version);
        }
        restoringSelection = true;
        MinecraftVersion nextSelection = null;
        try {
            versionList.setItems(FXCollections.observableArrayList(filtered));
            if (!showingInstalledTab) {
                versionCountLabel.setText(Messages.get("app.label.versionCount", filtered.size()));
            }

            if (previouslySelected != null && filtered.contains(previouslySelected)) {
                versionList.getSelectionModel().select(previouslySelected);
                nextSelection = previouslySelected;
            } else if (!filtered.isEmpty()) {
                versionList.getSelectionModel().selectFirst();
                nextSelection = versionList.getSelectionModel().getSelectedItem();
            }
        } finally {
            restoringSelection = false;
        }

        String nextId = nextSelection == null ? null : nextSelection.id();
        if (!java.util.Objects.equals(nextId, lastSelectedVersionId)) {
            onVersionSelected(nextSelection);
        }
    }

    private void updateCategoryCounts() {
        java.util.Arrays.fill(categoryCounts, 0);
        for (MinecraftVersion version : allVersions) {
            categoryCounts[VersionCategory.classify(version, isAprilFools(version)).ordinal()]++;
            categoryCounts[VersionCategory.ALL.ordinal()]++;
        }
        for (var entry : categoryTabs.entrySet()) {
            VersionCategory cat = entry.getKey();
            int count = categoryCounts[cat.ordinal()];
            entry.getValue().setText(count > 0
                    ? cat.displayName() + " (" + count + ")"
                    : cat.displayName());
        }
    }

    private void updateClearSearchVisibility() {
        boolean hasText = filterField.getText() != null && !filterField.getText().isEmpty();
        clearSearchButton.setVisible(hasText);
        clearSearchButton.setManaged(hasText);
    }

    private void onVersionSelected(MinecraftVersion version) {
        lastSelectedVersionId = version == null ? null : version.id();
        if (version == null) {
            loaderLoadGen.incrementAndGet();
            companionGen.incrementAndGet();
            loaderVersionBox.setItems(FXCollections.observableArrayList());
            loaderVersionBox.setDisable(true);
            hideCompanionApi();
            updatePlanSummary();
            return;
        }
        onLoaderSelected(selectedLoader());
    }

    private void onLoaderSelected(LoaderId loader) {
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        if (mc == null || loader == null) {
            loaderVersionBox.setItems(FXCollections.observableArrayList());
            loaderVersionBox.setDisable(true);
            hideCompanionApi();
            updatePlanSummary();
            return;
        }
        if (!loader.isModLoader()) {
            loaderLoadGen.incrementAndGet();
            companionGen.incrementAndGet();
            loaderVersionBox.setItems(FXCollections.observableArrayList());
            loaderVersionBox.setDisable(true);
            hideCompanionApi();
            updatePlanSummary();
            return;
        }

        long gen = loaderLoadGen.incrementAndGet();
        loaderVersionBox.setDisable(true);
        loaderVersionBox.setItems(FXCollections.observableArrayList());
        hideCompanionApi();
        updatePlanSummary();
        setStatusKey("status.fetchingLoaderVersions", loader.displayName());

        String mcId = mc.id();
        background(() -> service.listLoaderVersions(loader, mcId), versions -> {
            if (gen != loaderLoadGen.get()) {
                return;
            }
            loaderVersionBox.setItems(FXCollections.observableArrayList(versions));
            loaderVersionBox.setDisable(activeRun.get() || versions.isEmpty());
            if (!versions.isEmpty()) {
                loaderVersionBox.getSelectionModel().selectFirst();
                refreshCompanionApi(loader, mcId);
                setStatusKey("status.fetchedLoaderVersions", versions.size(), loader.displayName());
            } else {
                setStatusKey("status.loaderUnsupported", loader.displayName(), mcId);
            }
            updatePlanSummary();
        }, error -> {
            if (gen != loaderLoadGen.get()) {
                return;
            }
            hideCompanionApi();
            setStatusKey("status.loaderFetchFailed", loader.displayName());
            logThroughLogger("status.loaderMetadataUnavailable", error.describe(Messages.ENGLISH));
            updatePlanSummary();
        });
    }

    private void refreshCompanionApi(LoaderId loader, String minecraftVersion) {
        long gen = companionGen.incrementAndGet();
        background(() -> service.hasCompanionApi(loader, minecraftVersion), available -> {
            if (gen != companionGen.get()) {
                return;
            }
            companionApiBox.setText(Messages.get(companionApiLabelKey()));
            companionApiBox.setVisible(available);
            companionApiBox.setManaged(available);
            companionApiBox.setSelected(available);
            updateCompanionApiHint();
        }, error -> {
            if (gen == companionGen.get()) {
                hideCompanionApi();
            }
        });
    }

    private void hideCompanionApi() {
        companionApiBox.setVisible(false);
        companionApiBox.setManaged(false);
        companionApiBox.setSelected(false);
        companionApiHintLabel.setVisible(false);
        companionApiHintLabel.setManaged(false);
    }

    private void updateCompanionApiHint() {
        boolean show = companionApiBox.isVisible() && companionApiBox.isSelected();
        companionApiHintLabel.setVisible(show);
        companionApiHintLabel.setManaged(show);
        if (show) {
            String folder = versionIsolationBox.isSelected()
                    ? "versions/<id>/mods/"
                    : "mods/";
            companionApiHintLabel.setText(Messages.get("app.summary.companionApi.dir", folder));
        }
    }

    private String companionApiLabelKey() {
        return selectedLoader() == LoaderId.QUILT
                ? "app.label.companionApi.quilt"
                : "app.label.companionApi.fabric";
    }

    private LoaderId selectedLoader() {
        Toggle selected = loaderGroup.getSelectedToggle();
        return selected == null ? LoaderId.VANILLA : (LoaderId) selected.getUserData();
    }

    private String currentDefaultVersionId() {
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        if (mc == null) {
            return "";
        }
        LoaderId loader = selectedLoader();
        if (!loader.isModLoader()) {
            return service.defaultVersionId(mc.id(), loader, "");
        }
        LoaderVersion lv = loaderVersionBox.getSelectionModel().getSelectedItem();
        if (lv == null) {
            return "";
        }
        return service.defaultVersionId(mc.id(), loader, lv.version());
    }

    private String trimmedCustomVersionName() {
        String raw = customVersionField.getText();
        return raw == null ? "" : raw.trim();
    }

    private boolean isCustomVersionNameValid() {
        String custom = trimmedCustomVersionName();
        return custom.isEmpty() || GameDirectory.isValidVersionId(custom);
    }

    private void updateCustomVersionFeedback() {
        String defaultId = currentDefaultVersionId();
        customVersionField.setPromptText(defaultId);

        String custom = trimmedCustomVersionName();
        customVersionField.getStyleClass().remove("text-field-invalid");
        customVersionHintLabel.getStyleClass().removeAll("muted", "hint-error", "hint-warning");

        if (!custom.isEmpty() && !GameDirectory.isValidVersionId(custom)) {
            customVersionField.getStyleClass().add("text-field-invalid");
            customVersionHintLabel.getStyleClass().add("hint-error");
            customVersionHintLabel.setText(Messages.get("app.hint.customVersionName.invalid"));
            return;
        }

        String effectiveId = custom.isEmpty() ? defaultId : custom;
        if (!effectiveId.isEmpty() && installedVersions.contains(effectiveId)) {
            customVersionHintLabel.getStyleClass().add("hint-warning");
            customVersionHintLabel.setText(Messages.get("app.hint.customVersionName.exists", effectiveId));
            return;
        }

        customVersionHintLabel.getStyleClass().add("muted");
        if (!defaultId.isEmpty()) {
            customVersionHintLabel.setText(Messages.get("app.hint.customVersionName.default", defaultId));
        } else {
            customVersionHintLabel.setText("");
        }
    }

    private void updatePlanSummary() {
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        LoaderId loader = selectedLoader();
        Path resolved = resolvedGameDirectory();
        updateCustomVersionFeedback();

        summaryDirValLabel.setText(resolved == null ? "-" : resolved.toString());
        summaryIsoValLabel.setText(versionIsolationBox.isSelected()
                ? Messages.get("app.summary.isolation.on")
                : Messages.get("app.summary.isolation.off"));

        SourceMode mode = sourceModeBox.getValue() == null ? SourceMode.AUTO : sourceModeBox.getValue();
        String sourceHint = switch (mode) {
            case AUTO -> Messages.get("app.summary.sourceHint.auto");
            case OFFICIAL_FIRST -> Messages.get("app.summary.sourceHint.official");
            case MIRROR_FIRST -> Messages.get("app.summary.sourceHint.mirror");
        };
        summarySourceValLabel.setText(mode.displayName() + " \u2014 " + sourceHint);

        if (mc == null) {
            summaryVersionValLabel.setText(Messages.get("status.chooseVersion"));
            installButton.setDisable(true);
            return;
        }

        String customName = trimmedCustomVersionName();
        String detailText;
        if (loader.isModLoader()) {
            LoaderVersion lv = loaderVersionBox.getSelectionModel().getSelectedItem();
            if (lv == null) {
                summaryVersionValLabel.setText(
                        mc.id() + " (" + Messages.get("status.waitingForLoaderVersion", loader.displayName()) + ")");
                installButton.setDisable(true);
                return;
            }
            detailText = mc.id() + " + " + loader.displayName() + " " + lv.version();
        } else {
            detailText = mc.id() + " (" + loader.displayName() + ")";
        }

        summaryVersionValLabel.setText(customName.isEmpty()
                ? detailText
                : customName + " [" + detailText + "]");

        if (!activeRun.get()) {
            installButton.setDisable(!isCustomVersionNameValid());
        }
    }

    private void onInstall() {
        if (activeRun.get()) {
            cancelRunningWork();
            return;
        }
        flushDirectoryChange();
        Path resolvedDir = resolvedGameDirectory();
        if (resolvedDir == null) {
            UiDialogs.showDirectoryUnavailable(ownerWindow());
            return;
        }
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        if (mc == null) {
            return;
        }
        LoaderId loader = selectedLoader();
        String loaderVersion = null;
        if (loader.isModLoader()) {
            LoaderVersion chosen = loaderVersionBox.getSelectionModel().getSelectedItem();
            if (chosen == null) {
                return;
            }
            loaderVersion = chosen.version();
        }

        String customName = trimmedCustomVersionName();
        if (!customName.isEmpty() && !GameDirectory.isValidVersionId(customName)) {
            updateCustomVersionFeedback();
            return;
        }

        boolean mirror = sourceModeBox.getValue() == null
                || sourceModeBox.getValue().prefersMirrorMetadata();
        boolean includeApi = companionApiBox.isVisible() && companionApiBox.isSelected();
        LoaderOptions options = new LoaderOptions(
                includeApi, versionIsolationBox.isSelected(), customName);

        cancelRequested.set(false);
        pendingProgress.set(null);
        setBusy(true);
        configureInstallButtonAsCancel(true);
        progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        stepLabel.setText("");
        setStatusKey("status.planning");

        long gen = planGen.incrementAndGet();
        String mcId = mc.id();
        String finalLoaderVersion = loaderVersion;
        logThroughLogger("status.installStarting", mcId,
                loader.id() + (finalLoaderVersion == null ? "" : " " + finalLoaderVersion));

        background(
                () -> service.plan(resolvedDir, mcId, loader, finalLoaderVersion, mirror, options),
                planned -> {
                    if (gen != planGen.get() || cancelRequested.get()) {
                        finishCancelledState();
                        return;
                    }
                    confirmAndInstall(planned, includeApi);
                },
                error -> {
                    if (gen != planGen.get() || cancelRequested.get()) {
                        finishCancelledState();
                        return;
                    }
                    pendingProgress.set(null);
                    setBusy(false);
                    configureInstallButtonAsCancel(false);
                    progressBar.setProgress(0);
                    stepLabel.setText("");
                    setStatusKey("status.planFailed");
                    UiDialogs.showAppError(
                            ownerWindow(),
                            Messages.get("dialog.planFailed.title"),
                            Messages.get("dialog.planFailed.body"),
                            error);
                });
    }

    private void confirmAndInstall(InstallPlanner.Planned planned, boolean includeApi) {
        InstallPlan plan = planned.plan();
        boolean exists = MinecraftLayout.hasExistingVersion(plan.gameDirectory(), plan.versionId());
        String companionLabel = plan.files().stream()
                .filter(f -> f.relativePath().startsWith("mods/") || f.relativePath().contains("/mods/"))
                .map(ManagedFile::fileName)
                .findFirst()
                .orElse(null);

        if (!UiDialogs.confirmInstall(
                ownerWindow(),
                plan,
                planned.warnings(),
                exists,
                includeApi,
                companionLabel)) {
            pendingProgress.set(null);
            setBusy(false);
            configureInstallButtonAsCancel(false);
            progressBar.setProgress(0);
            stepLabel.setText("");
            setStatusKey("status.ready");
            return;
        }
        startInstall(plan, planned.warnings());
    }

    private void startInstall(InstallPlan plan, List<Note> warnings) {
        cancelRequested.set(false);
        configureInstallButtonAsCancel(true);
        setStatusKey("status.downloadStarting");
        progressBar.setProgress(0);
        stepLabel.setText("");

        worker.submit(() -> {
            Installer.Outcome outcome;
            try {
                outcome = service.install(plan, this::postProgress, cancelRequested);
            } catch (RuntimeException e) {
                AppError err = internalError(e);
                context.logger().error("[INTERNAL_ERROR] Unhandled failure during install", e);
                outcome = new Installer.Outcome(false, plan.gameDirectory(), warnings, err, 0);
            }
            Installer.Outcome finalOutcome = outcome;
            Platform.runLater(() -> onInstallFinished(plan, finalOutcome));
        });
    }

    private void cancelRunningWork() {
        cancelRequested.set(true);
        installButton.setDisable(true);
        installButton.setText(Messages.get("app.button.cancelling"));
        setStatusKey("status.cancelling");
        logThroughLogger("status.cancelRequested");
    }

    private void finishCancelledState() {
        pendingProgress.set(null);
        setBusy(false);
        configureInstallButtonAsCancel(false);
        progressBar.setProgress(0);
        stepLabel.setText("");
        setStatusKey("status.cancelled");
    }

    private void onInstallFinished(InstallPlan plan, Installer.Outcome outcome) {
        pendingProgress.set(null);
        setBusy(false);
        configureInstallButtonAsCancel(false);

        if (outcome.ok()) {
            progressBar.setProgress(1);
            stepLabel.setText("");
            setStatusKey("status.done");
            refreshInstalledVersions();
            UiDialogs.showInstallComplete(
                    ownerWindow(),
                    plan.versionId(),
                    outcome.gameDirectory(),
                    outcome.installedFiles(),
                    outcome.warnings());
            return;
        }

        progressBar.setProgress(0);
        stepLabel.setText("");
        AppError error = outcome.error();
        if (error != null && error.type() == ErrorType.CANCELLED) {
            setStatusKey("status.cancelled");
            return;
        }
        setStatusKey("status.failed");
        if (error != null) {
            logAppError(error);
            UiDialogs.showAppError(
                    ownerWindow(),
                    Messages.get("dialog.error.title"),
                    Messages.get("dialog.error.title"),
                    error);
        } else {
            UiDialogs.showError(
                    ownerWindow(),
                    Messages.get("dialog.error.title"),
                    null,
                    Messages.get("err.unknown"),
                    null);
        }
    }



    private void paintProgress(InstallProgress progress) {
        InstallProgress.Phase phase = progress.phase();
        if (phase == InstallProgress.Phase.PLANNING
                || phase == InstallProgress.Phase.POST_PROCESSING
                || phase == InstallProgress.Phase.VERIFYING) {
            progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
            statusLabel.setText(phase.label());
        } else {
            progressBar.setProgress(progress.fraction());
            statusLabel.setText(progress.summaryLine());
        }

        String step = progress.currentStep();
        if (step != null && !step.isBlank()) {
            stepLabel.setText(step);
            return;
        }
        if (phase == InstallProgress.Phase.DOWNLOADING && progress.filesTotal() > 0) {
            String countText = progress.filesDone() + "/" + progress.filesTotal();
            String file = progress.currentFile();
            stepLabel.setText(file == null || file.isBlank()
                    ? countText
                    : countText + " \u00b7 " + file);
            return;
        }
        stepLabel.setText(progress.currentFile() == null ? "" : progress.currentFile());
    }

    private void setBusy(boolean busy) {
        activeRun.set(busy);
        directoryField.setDisable(busy);
        browseButton.setDisable(busy);
        autoDotMinecraftBox.setDisable(busy);
        versionIsolationBox.setDisable(busy);
        versionList.setDisable(busy);
        for (RadioButton rb : loaderRadios.values()) {
            rb.setDisable(busy);
        }
        for (ToggleButton tab : categoryTabs.values()) {
            tab.setDisable(busy);
        }
        installedTab.setDisable(busy);
        installedList.setDisable(busy);
        loaderVersionBox.setDisable(busy || !selectedLoader().isModLoader() || loaderVersionBox.getItems().isEmpty());
        customVersionField.setDisable(busy);
        refreshButton.setDisable(busy);
        filterField.setDisable(busy);
        clearSearchButton.setDisable(busy);
        sourceModeBox.setDisable(busy);
        concurrencyBox.setDisable(busy);
        companionApiBox.setDisable(busy);
        languageBox.setDisable(busy);
        gameModeTab.setDisable(busy);
        modpackModeTab.setDisable(busy);
        resourcesModeTab.setDisable(busy);
        if (modpackPane != null) {
            modpackPane.setBusy(busy);
        }
        if (resourceBrowserPane != null) {
            resourceBrowserPane.setBusy(busy);
        }
        updateInstallButtonVisibility();
        if (!busy) {
            updatePlanSummary();
        }
    }

    private void configureInstallButtonAsCancel(boolean cancelMode) {
        installButton.getStyleClass().removeAll("button-primary", "button-cancel");
        if (cancelMode) {
            installButton.getStyleClass().add("button-cancel");
            installButton.setDisable(false);
            installButton.setText(Messages.get("app.button.cancel"));
        } else {
            installButton.getStyleClass().add("button-primary");
            installButton.setText(Messages.get("app.button.install"));
            updatePlanSummary();
        }
        updateInstallButtonVisibility();
    }

    private void retranslate() {
        titleLabel.setText(Messages.get("app.title"));
        subtitleLabel.setText(Messages.get("app.subtitle"));
        gameModeTab.setText(Messages.get("app.mode.game"));
        modpackModeTab.setText(Messages.get("app.mode.modpack"));
        resourcesModeTab.setText(Messages.get("app.mode.resources"));
        languageCaption.setText(Messages.get("app.label.language"));
        sourceModeLabel.setText(Messages.get("app.label.source"));
        concurrencyLabel.setText(Messages.get("app.label.concurrency"));
        updateThemeButtonText();
        logButton.setText(Messages.get("app.button.logs"));
        viewMenu.setText(Messages.get("menu.view"));
        refreshLogMenuItem();
        logWindow.retranslate();

        directorySectionLabel.setText(Messages.get("app.section.directory"));
        directoryTooltip.setText(Messages.get("app.prompt.gameDirectory"));
        directoryField.setPromptText(Messages.get("app.prompt.gameDirectory"));
        browseButton.setText(Messages.get("app.button.browse"));
        openDirButton.setText(Messages.get("app.button.openDirectory"));
        autoDotMinecraftBox.setText(Messages.get("app.toggle.autoDotMinecraft"));
        versionIsolationBox.setText(Messages.get("app.toggle.versionIsolation"));

        versionHeading.setText(Messages.get("app.section.version"));
        refreshButton.setText(Messages.get("app.button.refresh"));
        filterField.setPromptText(Messages.get("app.label.search"));
        clearSearchButton.setText(Messages.get("app.button.clearSearch"));
        versionCountLabel.setText(Messages.get("app.label.versionCount",
                showingInstalledTab ? installedList.getItems().size() : versionList.getItems().size()));
        installedEmptyLabel.setText(Messages.get("app.installed.empty"));
        updateCategoryCounts();
        updateInstalledTabLabel();
        versionList.refresh();
        installedList.refresh();

        loaderHeading.setText(Messages.get("app.section.loader"));
        for (var entry : loaderRadios.entrySet()) {
            entry.getValue().setText(entry.getKey().displayName());
        }
        loaderVersionLabel.setText(Messages.get("app.label.loaderVersion"));
        customVersionLabel.setText(Messages.get("app.label.customVersionName"));
        companionApiBox.setText(Messages.get(companionApiLabelKey()));
        updateCompanionApiHint();

        summaryHeading.setText(Messages.get("app.section.summary"));
        summaryVersionKeyLabel.setText(Messages.get("app.summary.targetVersion"));
        summaryDirKeyLabel.setText(Messages.get("app.summary.targetDir"));
        summaryIsoKeyLabel.setText(Messages.get("dialog.confirm.isolation").replace(":", "").replace("：", ""));
        summarySourceKeyLabel.setText(Messages.get("app.label.source"));

        if (!activeRun.get()) {
            installButton.setText(Messages.get("app.button.install"));
            if (statusTextKey != null) {
                statusLabel.setText(Messages.get(statusTextKey, statusTextArgs));
            }
        } else {
            installButton.setText(cancelRequested.get()
                    ? Messages.get("app.button.cancelling")
                    : Messages.get("app.button.cancel"));
        }

        // Refresh ComboBox button text in place without replacing the cell instance
        // (replacing setButtonCell on an already-selected ComboBox clears its label).
        languageButtonCell.refresh();
        sourceModeButtonCell.refresh();
        concurrencyButtonCell.refresh();
        loaderVersionButtonCell.refresh();
        languageBox.setCellFactory(list -> new FormattedCell<>(this::languageLabel));
        sourceModeBox.setCellFactory(list -> new FormattedCell<>(SourceMode::displayName));
        concurrencyBox.setCellFactory(list -> new FormattedCell<>(this::formatConcurrency));
        loaderVersionBox.setCellFactory(list -> new FormattedCell<>(this::formatLoaderVersion));

        updateDirectoryPreview();
        updatePlanSummary();
        updateStageTitle();
        if (modpackPane != null) {
            modpackPane.retranslate();
        }
        if (resourceBrowserPane != null) {
            resourceBrowserPane.retranslate();
        }
    }

    private String formatConcurrency(Integer threads) {
        return Messages.get("app.concurrency.option", threads);
    }

    private String formatLoaderVersion(LoaderVersion item) {
        return item.stable()
                ? item.version()
                : item.version() + " " + Messages.get("app.label.testBuild");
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

    private void toggleLogWindow() {
        if (logWindow.isShowing()) {
            logWindow.hide();
        } else {
            logWindow.show(ownerWindow());
        }
        refreshLogMenuItem();
    }

    private void refreshLogMenuItem() {
        logMenuItem.setText(Messages.get(
                logWindow.isShowing() ? "menu.view.log.hide" : "menu.view.log.show"));
    }

    private void updateStageTitle() {
        Window owner = ownerWindow();
        if (owner instanceof Stage stage) {
            stage.setTitle(Messages.get("app.title"));
        }
    }



    private String languageLabel(String tag) {
        if (AUTO_LANGUAGE_TAG.equals(tag)) {
            return Messages.get("language.auto");
        }
        return Messages.displayName(Messages.fromTag(tag));
    }



    private void logThroughLogger(String messageKey, Object... args) {
        context.logger().info(Messages.english(messageKey, args));
    }

    private void logAppError(AppError error) {
        String detail = (error.detail() == null || error.detail().isEmpty())
                ? ""
                : " \u2014 " + error.detail();
        context.logger().error("[" + error.type() + "] " + error.describe(Messages.ENGLISH) + detail);
    }

    @FunctionalInterface
    private interface ThrowingWork<T> {
        T get() throws AppService.AppServiceException,
                io.github.mcxz.app.metadata.MetadataService.MetadataFetchException;
    }

    private <T> void background(
            ThrowingWork<T> work,
            Consumer<T> onSuccess,
            Consumer<AppError> onFailure) {
        worker.submit(() -> {
            try {
                T value = work.get();
                Platform.runLater(() -> onSuccess.accept(value));
            } catch (AppService.AppServiceException e) {
                Platform.runLater(() -> onFailure.accept(e.error()));
            } catch (io.github.mcxz.app.metadata.MetadataService.MetadataFetchException e) {
                Platform.runLater(() -> onFailure.accept(e.error()));
            } catch (RuntimeException e) {
                context.logger().error("[INTERNAL_ERROR] Background task failed", e);
                Platform.runLater(() -> onFailure.accept(internalError(e)));
            }
        });
    }

    private static AppError internalError(Exception e) {
        String detail = e.getMessage() == null
                ? e.getClass().getSimpleName()
                : e.getClass().getSimpleName() + ": " + e.getMessage();
        return new AppError(ErrorType.INTERNAL_ERROR, "err.internal", detail, e);
    }

    private static boolean isAprilFools(MinecraftVersion version) {
        return io.github.mcxz.app.metadata.AprilFools.isAprilFools(version.id());
    }

    private static Path pathOf(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Path.of(text.trim());
        } catch (java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    static String describeVersion(MinecraftVersion version) {
        return version.id() + " (" + VersionListCell.typeLabel(version.type()) + ")";
    }

    static ScrollPane scroll(Parent content) {
        ScrollPane pane = new ScrollPane(content);
        pane.setFitToWidth(true);
        return pane;
    }

    // ------------------------------------------------------------------
    // MainHost implementation shared with ModpackPane & ResourceBrowserPane
    // ------------------------------------------------------------------

    @Override
    public AppService service() {
        return service;
    }

    @Override
    public ExecutorService worker() {
        return worker;
    }

    @Override
    public IconCache iconCache() {
        return iconCache;
    }

    @Override
    public Window ownerWindow() {
        return root.getScene() == null ? null : root.getScene().getWindow();
    }

    @Override
    public Path resolvedGameDirectory() {
        Path raw = pathOf(directoryField.getText());
        return GameDirectory.resolveTargetRoot(raw, autoDotMinecraftBox.isSelected());
    }

    @Override
    public boolean preferMirror() {
        return sourceModeBox.getValue() == null || sourceModeBox.getValue().prefersMirrorMetadata();
    }

    @Override
    public List<InstalledVersion> installedVersions() {
        return allInstalledVersions;
    }

    @Override
    public Set<String> installedVersionIds() {
        return installedVersions;
    }

    @Override
    public List<MinecraftVersion> minecraftVersions() {
        return List.copyOf(allVersions);
    }

    @Override
    public boolean isBusy() {
        return activeRun.get();
    }

    @Override
    public AtomicBoolean cancelFlag() {
        return cancelRequested;
    }

    @Override
    public boolean beginLongTask(String initialStatusKey, Object... args) {
        if (activeRun.get()) {
            return false;
        }
        flushDirectoryChange();
        cancelRequested.set(false);
        pendingProgress.set(null);
        setBusy(true);
        configureInstallButtonAsCancel(true);
        progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        stepLabel.setText("");
        setStatusKey(initialStatusKey, args);
        return true;
    }

    @Override
    public void endLongTask(boolean succeeded, String statusKey, Object... args) {
        pendingProgress.set(null);
        setBusy(false);
        configureInstallButtonAsCancel(false);
        progressBar.setProgress(succeeded ? 1.0 : 0.0);
        stepLabel.setText("");
        setStatusKey(statusKey, args);
    }

    @Override
    public void postProgress(InstallProgress progress) {
        pendingProgress.set(progress);
        if (progressScheduled.compareAndSet(false, true)) {
            Platform.runLater(() -> {
                progressScheduled.set(false);
                InstallProgress latest = pendingProgress.getAndSet(null);
                if (latest != null && activeRun.get()) {
                    paintProgress(latest);
                }
            });
        }
    }

    @Override
    public void setStatusKey(String key, Object... args) {
        statusTextKey = key;
        statusTextArgs = args;
        statusLabel.setText(Messages.get(key, args));
    }

    @Override
    public void refreshInstalledVersions() {
        doRefreshInstalledVersions();
    }
}
