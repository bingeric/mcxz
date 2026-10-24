package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppContext;
import io.github.mcxz.app.application.AppService;
import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.application.InstallPlanner;
import io.github.mcxz.app.application.Installer;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.MinecraftVersion;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.domain.VersionCategory;
import io.github.mcxz.app.domain.VersionType;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.runtime.UserConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * The single window.
 *
 * <h2>Threading</h2>
 *
 * <p>Every network call and every file operation runs on a background executor;
 * the FX thread only ever mutates controls. Progress arrives from worker threads,
 * so {@link #postProgress} hops back to the FX thread before touching the UI, and
 * coalesces: a plan with thousands of files generates far more snapshots than the
 * screen can show, and repainting per snapshot would starve the event loop.
 *
 * <h2>What this class may not do</h2>
 *
 * <p>No HTTP, no JSON, no hashing, no path construction beyond handing a
 * {@link Path} to the service. Everything the window shows comes from
 * {@link AppService} or from the domain records it returns. That is what keeps the
 * mirror rules and loader quirks out of the GUI.
 *
 * <h2>Translations</h2>
 *
 * <p>No user-visible string is written inline: every label, status and dialog text
 * comes from {@link Messages}. Because of that, switching the language while the
 * window is open is just a matter of re-running {@link #retranslate()}, which walks
 * the controls that hold text and resets them. The tree is never rebuilt, so the
 * version list's selection, the scroll position and a running install all survive
 * the switch.
 */
public final class MainController {

    /** Language menu entry that follows the operating system instead of a fixed tag. */
    private static final String AUTO_LANGUAGE_TAG = "auto";

    private final AppContext context;
    private final AppService service;
    private final UserConfig config;
    private final ExecutorService worker;

    private final BorderPane root = new BorderPane();

    private final TextField directoryField = new TextField();
    private final ComboBox<io.github.mcxz.app.domain.SourceMode> sourceModeBox = new ComboBox<>();
    private final Label sourceModeLabel = new Label();
    private final TextField filterField = new TextField();
    private final ToggleGroup categoryGroup = new ToggleGroup();
    /**
     * Holds the version-group tabs.
     *
     * <p>A {@link javafx.scene.layout.FlowPane} rather than an {@code HBox}:
     * five tabs with counts ("April Fools (9)") need roughly 460px, and the
     * column is only 386px wide, so an {@code HBox} would silently clip the last
     * labels to "愚人节版 (..." and "全部 (9..." — unreadable and, worse, the
     * number a user wants (how many versions are in the group) would be missing.
     */
    private final javafx.scene.layout.FlowPane categoryBar = new javafx.scene.layout.FlowPane(6, 4);
    /** The tab buttons in {@link VersionCategory} order, filled by the panel builder. */
    private java.util.List<ToggleButton> categoryTabs = java.util.List.of();
    private final javafx.scene.control.ListView<MinecraftVersion> versionList =
            new javafx.scene.control.ListView<>();
    private final ComboBox<LoaderId> loaderBox = new ComboBox<>();
    private final ComboBox<LoaderVersion> loaderVersionBox = new ComboBox<>();
    /**
     * Offers the loader's companion API mod (Fabric API / Quilted Fabric API).
     *
     * <p>Hidden by default and only shown once the chosen loader and game version are
     * known to publish one: a checkbox that stays visible but does nothing would be a
     * promise the installer cannot keep.
     */
    private final CheckBox companionApiBox = new CheckBox();
    private final ComboBox<String> languageBox = new ComboBox<>();
    private final Label planLabel = new Label();
    private final Label statusLabel = new Label();
    private final ProgressBar progressBar = new ProgressBar(0);
    private final Button installButton = new Button();
    private final Button refreshButton = new Button();
    /**
     * The log lives in its own window, opened from the menu bar.
     *
     * <p>See {@link LogWindow} for why: a live log in the form's footer permanently
     * reserved six rows whether or not anything was being logged.
     */
    private final LogWindow logWindow = new LogWindow();

    private final Menu viewMenu = new Menu();
    private final MenuItem logMenuItem = new MenuItem();

    private final Label titleLabel = new Label();
    private final Label subtitleLabel = new Label();
    private final Label directoryLabel = new Label();
    private final Button browseButton = new Button();
    private final Label versionHeading = new Label();
    private final Label loaderHeading = new Label();
    private final Label loaderLabel = new Label();
    private final Label loaderVersionLabel = new Label();
    private final Tooltip directoryTooltip = new Tooltip();

    /** Set while an install is running; guards every control that could race it. */
    private final AtomicBoolean installing = new AtomicBoolean(false);
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    /**
     * Set while the source-mode selector is being restored from the settings.
     *
     * <p>Selecting the saved value fires the change listener, which would persist
     * the setting again and announce a change the user did not make.
     */
    private boolean restoringSourceMode;

    private List<MinecraftVersion> allVersions = List.of();
    private InstallPlan currentPlan;
    private long lastProgressPaint;
    /** Key and arguments of the current status line, or null for free text. */
    private String statusTextKey;
    private Object[] statusTextArgs;

    public MainController(AppContext context) {
        this(context, null);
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
        build();
        Messages.addListener(() -> Platform.runLater(this::retranslate));
        retranslate();
    }

    public Parent root() {
        return root;
    }

    /** Called after the stage is shown, so the first refresh has a visible window. */
    public void start() {
        directoryField.setText(McxzLauncher.defaultGameDirectory().toString());
        selectStoredSourceMode();
        selectStoredLanguage();
        loadVersions();
    }

    public void shutdown() {
        cancelRequested.set(true);
        worker.shutdownNow();
        logWindow.close();
    }

    // ---------------------------------------------------------------- layout

    private void build() {
        root.setTop(buildMenuBar());
        // Header and body share the centre: the menu bar owns the top edge now, and
        // the header has to stay directly above the form rather than above the menu.
        VBox content = new VBox(buildHeader(), buildBody());
        VBox.setVgrow(content.getChildren().get(1), Priority.ALWAYS);
        root.setCenter(content);
        root.setBottom(buildFooter());
        root.setPadding(new Insets(12));
        root.setPrefWidth(960);
    }

    /**
     * The menu bar.
     *
     * <p>Only a "View" menu so far, holding the log window. A menu bar rather than a
     * button because this is the first of what will be several window-level commands
     * (log, settings, about), and a row of stray buttons above the form would compete
     * with the form itself.
     */
    private Parent buildMenuBar() {
        logMenuItem.setOnAction(event -> toggleLogWindow());
        viewMenu.getItems().setAll(logMenuItem);
        MenuBar menuBar = new MenuBar(viewMenu);
        menuBar.getStyleClass().add("app-menu");
        return menuBar;
    }

    /** Opens the log window, or closes it if it is already open. */
    private void toggleLogWindow() {
        if (logWindow.isShowing()) {
            logWindow.hide();
        } else {
            logWindow.show(stageOf());
        }
        refreshLogMenuItem();
    }

    /** Keeps the menu item's text in step with whether the window is open. */
    private void refreshLogMenuItem() {
        logMenuItem.setText(Messages.get(
                logWindow.isShowing() ? "menu.view.log.hide" : "menu.view.log.show"));
    }

    private Parent buildHeader() {
        titleLabel.getStyleClass().add("app-title");
        subtitleLabel.getStyleClass().add("app-subtitle");
        VBox titles = new VBox(2, titleLabel, subtitleLabel);

        directoryField.setPrefColumnCount(28);
        browseButton.setOnAction(event -> chooseDirectory());
        directoryField.setTooltip(directoryTooltip);

        HBox directoryRow = new HBox(6, directoryLabel, directoryField, browseButton);
        directoryRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(directoryField, Priority.ALWAYS);

        languageBox.setItems(FXCollections.observableArrayList(
                AUTO_LANGUAGE_TAG, Messages.tag(Messages.CHINESE), Messages.tag(Messages.ENGLISH)));
        languageBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(String tag) {
                return tag == null ? "" : languageLabel(tag);
            }

            @Override
            public String fromString(String text) {
                return null;
            }
        });
        languageBox.getSelectionModel().selectedItemProperty()
                .addListener((obs, old, tag) -> onLanguageChosen(tag));

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox topRow = new HBox(10, titles, spacer, languageLabelNode(), languageBox);
        topRow.setAlignment(Pos.CENTER_LEFT);

        VBox header = new VBox(10, topRow, directoryRow);
        header.setPadding(new Insets(0, 0, 12, 0));
        return header;
    }

    /** The "Language:" caption, kept in a field-free holder so it retranslates too. */
    private javafx.scene.Node languageLabelNode() {
        languageCaption.getStyleClass().add("section-hint");
        return languageCaption;
    }

    private final Label languageCaption = new Label();

    private Parent buildBody() {
        GridPane grid = new GridPane();
        grid.setHgap(16);
        grid.setVgap(10);

        ColumnConstraints left = new ColumnConstraints();
        left.setPercentWidth(42);
        ColumnConstraints right = new ColumnConstraints();
        right.setPercentWidth(58);
        grid.getColumnConstraints().addAll(left, right);

        grid.add(buildVersionPanel(), 0, 0);
        grid.add(buildLoaderPanel(), 1, 0);

        return grid;
    }

    private VBox buildVersionPanel() {
        versionHeading.getStyleClass().add("section-title");

        filterField.textProperty().addListener((obs, old, value) -> applyFilter());
        filterField.setPrefWidth(150);

        versionList.setPrefHeight(320);
        versionList.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(MinecraftVersion item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                Label id = new Label(item.id());
                Label type = new Label(labelOf(item.type()));
                type.getStyleClass().add("version-type");
                HBox row = new HBox(8, id, type);
                row.setAlignment(Pos.CENTER_LEFT);
                setGraphic(row);
                setText(null);
            }
        });
        versionList.getSelectionModel().selectedItemProperty()
                .addListener((obs, old, value) -> onVersionSelected(value));

        refreshButton.setOnAction(event -> loadVersions());

        // One tab per group. Releases stay first and selected by default:
        // snapshots outnumber releases roughly seven to one, so a list that
        // starts unfiltered buries every stable version under a wall of
        // 26.4-snapshot-N entries and makes the obvious first pick wrong.
        categoryBar.setAlignment(Pos.CENTER_LEFT);
        categoryBar.getStyleClass().add("category-bar");
        for (VersionCategory category : VersionCategory.values()) {
            ToggleButton tab = new ToggleButton();
            tab.setUserData(category);
            tab.getStyleClass().add("category-tab");
            tab.setToggleGroup(categoryGroup);
            tab.selectedProperty().addListener((obs, wasSelected, isSelected) -> {
                if (isSelected) {
                    applyFilter();
                }
            });
            categoryBar.getChildren().add(tab);
        }
        categoryTabs = new java.util.ArrayList<>(categoryBar.getChildren().stream()
                .map(node -> (ToggleButton) node)
                .toList());
        selectCategory(VersionCategory.RELEASE);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox controls = new HBox(8, filterField, spacer, refreshButton);
        controls.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(filterField, Priority.ALWAYS);

        return new VBox(8, versionHeading, categoryBar, controls, versionList);
    }

    /**
     * Selects a version group without double-filtering.
     *
     * <p>Setting {@code setSelected} fires the tab's listener, which calls
     * {@link #applyFilter()}; restoring the saved group at startup must not
     * announce a user change, so the restore path guards it.
     *
     * @param category the group to show
     */
    private void selectCategory(VersionCategory category) {
        for (ToggleButton tab : categoryTabs) {
            tab.setSelected(tab.getUserData() == category);
        }
    }

    /**
     * Returns the currently selected version group.
     *
     * @return the selected group, or {@link VersionCategory#ALL} if the toggle
     *     group somehow has no selection
     */
    private VersionCategory selectedCategory() {
        Toggle toggle = categoryGroup.getSelectedToggle();
        if (toggle == null || !(toggle.getUserData() instanceof VersionCategory category)) {
            return VersionCategory.ALL;
        }
        return category;
    }

    private VBox buildLoaderPanel() {
        loaderHeading.getStyleClass().add("section-title");

        loaderBox.getItems().setAll(LoaderId.values());
        // Start on Vanilla rather than on an empty dropdown: an unselected combo
        // reads as "no loader is available", which is the opposite of the truth,
        // and it leaves the install button permanently disabled until the user
        // guesses that a choice is required.
        loaderBox.getSelectionModel().selectFirst();
        loaderBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(LoaderId id) {
                return id == null ? "" : id.displayName();
            }

            @Override
            public LoaderId fromString(String text) {
                return null;
            }
        });
        loaderBox.getSelectionModel().selectedItemProperty()
                .addListener((obs, old, value) -> onLoaderSelected(value));

        loaderVersionBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(LoaderVersion version) {
                if (version == null) {
                    return "";
                }
                return version.stable()
                        ? version.version()
                        : version.version() + " " + Messages.get("app.label.testBuild");
            }

            @Override
            public LoaderVersion fromString(String text) {
                return null;
            }
        });
        loaderVersionBox.setMaxWidth(Double.MAX_VALUE);
        loaderVersionBox.setDisable(true);
        loaderVersionBox.getSelectionModel().selectedItemProperty()
                .addListener((obs, old, value) -> updatePlanSummary());

        sourceModeBox.setItems(FXCollections.observableArrayList(
                io.github.mcxz.app.domain.SourceMode.values()));
        sourceModeBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(io.github.mcxz.app.domain.SourceMode mode) {
                return mode == null ? "" : mode.displayName();
            }

            @Override
            public io.github.mcxz.app.domain.SourceMode fromString(String text) {
                return null;
            }
        });
        sourceModeBox.setMaxWidth(Double.MAX_VALUE);
        sourceModeBox.getSelectionModel().selectedItemProperty()
                .addListener((obs, old, mode) -> onSourceModeChosen(mode));

        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(8);
        form.add(loaderLabel, 0, 0);
        form.add(loaderBox, 1, 0);
        form.add(loaderVersionLabel, 0, 1);
        form.add(loaderVersionBox, 1, 1);
        form.add(sourceModeLabel, 0, 2);
        form.add(sourceModeBox, 1, 2);
        ColumnConstraints labelColumn = new ColumnConstraints();
        // Sized for the widest caption, not for the Chinese one: "Download source"
        // is roughly twice the width of the other labels, and a fixed 78px column
        // clipped it to "Download so..." in English while looking fine in Chinese.
        labelColumn.setMinWidth(118);
        ColumnConstraints fieldColumn = new ColumnConstraints();
        fieldColumn.setHgrow(Priority.ALWAYS);
        form.getColumnConstraints().addAll(labelColumn, fieldColumn);
        loaderBox.setMaxWidth(Double.MAX_VALUE);

        planLabel.setWrapText(true);
        planLabel.getStyleClass().add("plan-summary");

        VBox box = new VBox(10, loaderHeading, form, companionApiBox, planLabel);
        VBox.setVgrow(planLabel, Priority.ALWAYS);
        return box;
    }

    private Parent buildFooter() {
        progressBar.setMaxWidth(Double.MAX_VALUE);
        progressBar.setPrefHeight(18);
        HBox.setHgrow(progressBar, Priority.ALWAYS);

        installButton.setDefaultButton(true);
        installButton.setDisable(true);
        installButton.setOnAction(event -> onInstall());

        HBox progressRow = new HBox(10, statusLabel, progressBar, installButton);
        progressRow.setAlignment(Pos.CENTER_LEFT);
        progressRow.setPadding(new Insets(12, 0, 0, 0));
        statusLabel.setMinWidth(Region.USE_PREF_SIZE);
        return progressRow;
    }

    // ------------------------------------------------------------- language

    /**
     * The download-source mode currently selected.
     *
     * <p>This decides two things at once: which hosts metadata is fetched from
     * first, and how the download engine orders mirrors against the vendor URL.
     * Both layers take the same enum, so the UI never has to translate one
     * preference into two different rules.
     */
    private io.github.mcxz.app.domain.SourceMode selectedSourceMode() {
        io.github.mcxz.app.domain.SourceMode mode =
                sourceModeBox.getSelectionModel().getSelectedItem();
        return mode == null ? io.github.mcxz.app.domain.SourceMode.AUTO : mode;
    }

    private boolean prefersMirrorMetadata() {
        return selectedSourceMode().prefersMirrorMetadata();
    }

    /**
     * Applies the stored source mode, then shows it in the menu.
     *
     * <p>Defaults to {@code AUTO} when no setting exists, which is the only mode
     * that lets the source layer apply its measured per-route preference.
     */
    private void selectStoredSourceMode() {
        io.github.mcxz.app.domain.SourceMode stored =
                io.github.mcxz.app.domain.SourceMode.fromName(
                        config == null ? null : config.get(UserConfig.KEY_SOURCE, "AUTO"));
        // Restoring the saved choice is not a user action: the context was built
        // with this very mode, so announcing it would log the start-up banner twice
        // and write the setting back to disk on every launch.
        restoringSourceMode = true;
        try {
            sourceModeBox.getSelectionModel().select(stored);
        } finally {
            restoringSourceMode = false;
        }
    }

    private void onSourceModeChosen(io.github.mcxz.app.domain.SourceMode mode) {
        if (mode == null || restoringSourceMode) {
            return;
        }
        if (config != null) {
            config.setEnum(UserConfig.KEY_SOURCE, mode);
            config.save();
        }
        context.setSourceMode(mode);
        // The version list and every plan afterwards use the new ordering, so the
        // cached metadata is still valid but the summary may now name a different
        // source. Refresh it so the panel does not describe the previous choice.
        updatePlanSummary();
        logThroughLogger("status.sourceModeChanged", mode.displayName());
    }

    private ListCell<io.github.mcxz.app.domain.SourceMode> sourceModeCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(io.github.mcxz.app.domain.SourceMode item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.displayName());
            }
        };
    }

    /**
     * Applies the stored language choice, then shows it in the menu.
     *
     * <p>{@code auto} means "follow the system locale", so it is deliberately not
     * stored as a resolved {@code en}/{@code zh}: a user who moves to a Chinese
     * machine later should get Chinese without touching the setting again.
     */
    private void selectStoredLanguage() {
        String tag = config == null
                ? AUTO_LANGUAGE_TAG
                : config.get(UserConfig.KEY_LANGUAGE, AUTO_LANGUAGE_TAG);
        if (!AUTO_LANGUAGE_TAG.equals(tag)) {
            Messages.setLocale(Messages.fromTag(tag));
        }
        languageBox.getSelectionModel().select(
                languageBox.getItems().contains(tag) ? tag : AUTO_LANGUAGE_TAG);
    }

    private void onLanguageChosen(String tag) {
        if (tag == null) {
            return;
        }
        Messages.setLocale(Messages.fromTag(tag));
        if (config != null) {
            config.set(UserConfig.KEY_LANGUAGE, tag);
            config.save();
        }
        // The listener registered in the constructor refreshes the texts; the
        // stage title lives outside this class, so it is updated through the scene.
        updateStageTitle();
    }

    private void updateStageTitle() {
        Stage stage = stageOf();
        if (stage != null) {
            stage.setTitle(Messages.get("app.title"));
        }
    }

    private String languageLabel(String tag) {
        if (AUTO_LANGUAGE_TAG.equals(tag)) {
            return Messages.get("language.auto");
        }
        return Messages.displayName(Messages.fromTag(tag));
    }

    /** Resets every text this window owns to the current locale. */
    private void retranslate() {
        titleLabel.setText(Messages.get("app.title"));
        subtitleLabel.setText(Messages.get("app.subtitle"));
        directoryLabel.setText(Messages.get("app.label.gameDirectory"));
        directoryTooltip.setText(Messages.get("app.prompt.gameDirectory"));
        browseButton.setText(Messages.get("app.button.browse"));
        versionHeading.setText(Messages.get("app.section.version"));
        loaderHeading.setText(Messages.get("app.section.loader"));
        filterField.setPromptText(Messages.get("app.label.search"));
        updateCategoryCounts();
        refreshButton.setText(Messages.get("app.button.refresh"));
        loaderLabel.setText(Messages.get("app.label.loader"));
        loaderVersionLabel.setText(Messages.get("app.label.loaderVersion"));
        sourceModeLabel.setText(Messages.get("app.label.source"));
        sourceModeBox.setButtonCell(sourceModeCell());
        companionApiBox.setText(Messages.get(companionApiLabelKey()));
        viewMenu.setText(Messages.get("menu.view"));
        refreshLogMenuItem();
        logWindow.retranslate();
        languageCaption.setText(Messages.get("app.label.language"));
        if (!installing.get()) {
            installButton.setText(Messages.get("app.button.install"));
        }
        // The combo boxes cache their rendered strings, so they must be told the
        // converter produced different text.
        loaderBox.setButtonCell(loaderCell());
        loaderVersionBox.setButtonCell(versionCell());
        languageBox.setButtonCell(languageCell());
        // The version rows build their own labels inside a cell factory, so their
        // type badges keep the language they were created in. refresh() re-runs
        // updateItem on the visible cells without rebuilding the list model, which
        // keeps the selection and the scroll position intact.
        versionList.refresh();
        refreshStaticText();
    }

    /** Re-renders text that depends on the current selection rather than a key. */
    private void refreshStaticText() {
        updatePlanSummary();
        if (statusTextKey == null) {
            statusLabel.setText(Messages.get("status.ready"));
        } else {
            // Re-render the last status in the new language. Without this a window
            // that has already said something keeps the old locale in one corner,
            // which is the first thing a user notices when switching languages.
            statusLabel.setText(Messages.get(statusTextKey, statusTextArgs));
        }
    }

    private ListCell<LoaderId> loaderCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(LoaderId item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.displayName());
            }
        };
    }

    private ListCell<LoaderVersion> versionCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(LoaderVersion item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    return;
                }
                setText(item.stable()
                        ? item.version()
                        : item.version() + " " + Messages.get("app.label.testBuild"));
            }
        };
    }

    private ListCell<String> languageCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : languageLabel(item));
            }
        };
    }

    // ------------------------------------------------------------- behaviour

    private void chooseDirectory() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(Messages.get("app.dialog.chooseDirectory"));
        Path current = pathOf(directoryField.getText());
        if (current != null && Files.isDirectory(current)) {
            chooser.setInitialDirectory(current.toFile());
        }
        Stage stage = stageOf();
        var chosen = chooser.showDialog(stage);
        if (chosen != null) {
            directoryField.setText(chosen.getAbsolutePath());
        }
    }

    private void loadVersions() {
        if (installing.get()) {
            return;
        }
        refreshButton.setDisable(true);
        setStatusKey("status.fetchingVersions");
        // The tabs filter locally, so the manifest is always fetched in full.
        // Fetching only releases and then asking an in-memory list for snapshots
        // would show empty tabs that look like a data problem.
        boolean mirror = prefersMirrorMetadata();
        background(() -> service.listMinecraftVersions(true, mirror), versions -> {
            allVersions = versions;
            applyFilter();
            refreshButton.setDisable(false);
            setStatusKey("status.fetchedVersions", versions.size());
            if (!versions.isEmpty() && versionList.getSelectionModel().isEmpty()) {
                // Preselect the newest release shown, not simply the first row: with
                // snapshots filtered out the first row already is the newest release,
                // but a user who typed a filter has narrowed the list deliberately, so
                // selecting row one keeps their intent.
                versionList.getSelectionModel().selectFirst();
            }
        }, error -> {
            refreshButton.setDisable(false);
            setStatusKey("status.fetchVersionsFailed");
            showError(Messages.get("status.fetchVersionsFailed"), error);
            // A dead manifest must not leave an empty list that looks like "no
            // versions exist"; say so in the log.
            logThroughLogger("status.manifestUnreadable", error.describe());
        });
    }

    /**
     * Rebuilds the visible version list from the search box and the active tab.
     *
     * <p>The search box and the tab are ANDed: typing {@code 1.20} inside the
     * snapshot tab lists snapshots whose id contains that text. Doing the
     * opposite (search across every group, ignore the tab) would make the tab
     * look broken.
     */
    private void applyFilter() {
        String needle = filterField.getText() == null
                ? "" : filterField.getText().trim().toLowerCase(Locale.ROOT);
        VersionCategory category = selectedCategory();
        List<MinecraftVersion> filtered = new ArrayList<>();
        for (MinecraftVersion version : allVersions) {
            if (!category.accepts(version, isAprilFools(version))) {
                continue;
            }
            if (!needle.isEmpty()
                    && !version.id().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            filtered.add(version);
        }
        MinecraftVersion selected = versionList.getSelectionModel().getSelectedItem();
        versionList.setItems(FXCollections.observableArrayList(filtered));
        if (selected != null && filtered.contains(selected)) {
            versionList.getSelectionModel().select(selected);
        }
        updateCategoryCounts();
    }

    /**
     * Writes each tab's caption with the number of versions it would show.
     *
     * <p>The counts ignore the search box on purpose: a tab reading "Snapshots
     * (0)" because of a stray search term looks like the data disappeared.
     */
    private void updateCategoryCounts() {
        if (categoryTabs.isEmpty()) {
            return;
        }
        int[] counts = new int[VersionCategory.values().length];
        for (MinecraftVersion version : allVersions) {
            // classify() already puts April Fools' releases in their own group,
            // so the snapshots tab correctly excludes them.
            counts[VersionCategory.classify(version, isAprilFools(version)).ordinal()]++;
            counts[VersionCategory.ALL.ordinal()]++;
        }
        for (ToggleButton tab : categoryTabs) {
            VersionCategory category = (VersionCategory) tab.getUserData();
            String label = category.displayName();
            int count = Math.max(0, counts[category.ordinal()]);
            tab.setText(label + " (" + count + ")");
        }
    }

    private static boolean isAprilFools(MinecraftVersion version) {
        return io.github.mcxz.app.metadata.AprilFools.isAprilFools(version.id());
    }

    private void onVersionSelected(MinecraftVersion version) {
        currentPlan = null;
        updatePlanSummary();
        if (version == null) {
            loaderVersionBox.setItems(FXCollections.observableArrayList());
            loaderVersionBox.setDisable(true);
            hideCompanionApi();
            return;
        }
        onLoaderSelected(loaderBox.getSelectionModel().getSelectedItem());
    }

    private void onLoaderSelected(LoaderId loader) {
        currentPlan = null;
        updatePlanSummary();
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        if (loader == null || mc == null || !loader.isModLoader()) {
            loaderVersionBox.setItems(FXCollections.observableArrayList());
            loaderVersionBox.setDisable(true);
            hideCompanionApi();
            return;
        }
        loaderVersionBox.setDisable(true);
        loaderVersionBox.setItems(FXCollections.observableArrayList());
        hideCompanionApi();
        setStatusKey("status.fetchingLoaderVersions", loader.displayName());
        String versionId = mc.id();
        background(() -> service.listLoaderVersions(loader, versionId), versions -> {
            loaderVersionBox.setItems(FXCollections.observableArrayList(versions));
            loaderVersionBox.setDisable(versions.isEmpty());
            if (!versions.isEmpty()) {
                loaderVersionBox.getSelectionModel().selectFirst();
                refreshCompanionApi(loader, versionId);
            }
            if (versions.isEmpty()) {
                setStatusKey("status.loaderUnsupported", loader.displayName(), versionId);
            } else {
                setStatusKey("status.fetchedLoaderVersions",
                        versions.size(), loader.displayName());
            }
        }, error -> {
            setStatusKey("status.loaderFetchFailed", loader.displayName());
            logThroughLogger("status.loaderMetadataUnavailable", error.describe());
        });
    }

    /**
     * The checkbox caption names the artifact, so it differs per loader rather than
     * saying "install the API for the loader".
     */
    private String companionApiLabelKey() {
        LoaderId loader = loaderBox.getSelectionModel().getSelectedItem();
        return loader == LoaderId.QUILT
                ? "app.label.companionApi.quilt"
                : "app.label.companionApi.fabric";
    }

    /**
     * Hides the companion API checkbox and clears its state.
     *
     * <p>Hidden rather than disabled: a permanently greyed-out box invites the user to
     * wonder what would enable it, while the answer is "nothing on this combination".
     */
    private void hideCompanionApi() {
        companionApiBox.setVisible(false);
        companionApiBox.setManaged(false);
        companionApiBox.setSelected(false);
    }

    /**
     * Shows the companion API checkbox when the chosen loader publishes one for that
     * game version, and hides it otherwise.
     *
     * <p>The lookup goes to the network, so it runs off the FX thread like every other
     * metadata read; a failure just leaves the box hidden instead of surfacing an error,
     * because this is an optional extra rather than part of the install the user asked
     * for.
     */
    private void refreshCompanionApi(LoaderId loader, String minecraftVersion) {
        background(() -> service.hasCompanionApi(loader, minecraftVersion), available -> {
            companionApiBox.setText(Messages.get(companionApiLabelKey()));
            companionApiBox.setVisible(available);
            companionApiBox.setManaged(available);
            if (available) {
                companionApiBox.setSelected(true);
            } else {
                companionApiBox.setSelected(false);
            }
            updatePlanSummary();
        }, error -> hideCompanionApi());
    }

    private void updatePlanSummary() {
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        LoaderId loader = loaderBox.getSelectionModel().getSelectedItem();
        // The button is the cancel button while an install runs; its state is
        // owned by the install flow, not by the form.
        boolean lockButton = !installing.get();
        if (mc == null) {
            planLabel.setText(Messages.get("status.chooseVersion"));
            if (lockButton) {
                installButton.setDisable(true);
            }
            return;
        }
        if (loader != null && loader.isModLoader()) {
            LoaderVersion lv = loaderVersionBox.getSelectionModel().getSelectedItem();
            if (lv == null) {
                planLabel.setText(
                        Messages.get("status.waitingForLoaderVersion", loader.displayName()));
                if (lockButton) {
                    installButton.setDisable(true);
                }
                return;
            }
            planLabel.setText(Messages.get("status.plan.willInstall",
                    mc.id() + " + " + loader.displayName() + " " + lv.version()));
        } else {
            planLabel.setText(Messages.get("status.plan.willInstallVanilla", mc.id()));
        }
        if (lockButton) {
            installButton.setDisable(false);
        }
    }

    private void onInstall() {
        if (installing.get()) {
            return;
        }
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        LoaderId loader = loaderBox.getSelectionModel().getSelectedItem();
        if (mc == null || loader == null) {
            return;
        }
        Path directory = pathOf(directoryField.getText());
        if (directory == null) {
            showMessage(Alert.AlertType.WARNING,
                    Messages.get("dialog.noDirectory.title"),
                    Messages.get("dialog.noDirectory.body"));
            return;
        }
        String loaderVersion = null;
        if (loader.isModLoader()) {
            LoaderVersion chosen = loaderVersionBox.getSelectionModel().getSelectedItem();
            if (chosen == null) {
                return;
            }
            loaderVersion = chosen.version();
        }

        boolean mirror = prefersMirrorMetadata();
        String mcId = mc.id();
        String finalLoaderVersion = loaderVersion;
        // Only asked for when the box is actually on screen; a hidden box keeps its
        // remembered state, and honouring that would install a mod the user cannot see
        // in the summary.
        boolean includeApi = companionApiBox.isVisible() && companionApiBox.isSelected();
        var options = new io.github.mcxz.app.loader.LoaderOptions(includeApi);
        setBusy(true);
        setStatusKey("status.planning");
        progressBar.setProgress(0);
        logThroughLogger("status.installStarting", mcId, loader.displayName()
                + (loaderVersion == null ? "" : " " + loaderVersion));

        background(() -> service.plan(directory, mcId, loader, finalLoaderVersion, mirror, options),
                planned -> confirmAndInstall(planned), error -> {
                    setBusy(false);
                    setStatusKey("status.planFailed");
                    showError(Messages.get("dialog.planFailed.title"), error);
                });
    }

    private void confirmAndInstall(InstallPlanner.Planned planned) {
        InstallPlan plan = planned.plan();
        String size = InstallProgress.formatBytes(plan.totalDownloadBytes());
        StringBuilder message = new StringBuilder();
        message.append(Messages.get("dialog.confirm.version")).append(' ')
                .append(plan.versionId()).append('\n')
                .append(Messages.get("dialog.confirm.directory")).append(' ')
                .append(plan.gameDirectory()).append('\n')
                .append(Messages.get("dialog.confirm.download")).append(' ')
                .append(size).append(" \u00b7 ")
                .append(Messages.get("dialog.confirm.files", plan.files().size())).append('\n');
        if (plan.loader().isModLoader()) {
            message.append(Messages.get("dialog.confirm.loader")).append(' ')
                    .append(plan.loader().displayName())
                    .append(' ').append(plan.loaderVersion()).append('\n');
        }
        plan.files().stream()
                .filter(file -> file.relativePath().startsWith("mods/"))
                .findFirst()
                .ifPresent(file -> message.append(Messages.get("dialog.confirm.companionApi"))
                        .append(' ').append(file.fileName()).append('\n'));
        appendWarnings(message, planned.warnings());
        message.append('\n').append(Messages.get("dialog.confirm.question"));

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, message.toString(),
                ButtonType.OK, ButtonType.CANCEL);
        confirm.setTitle(Messages.get("dialog.confirm.title"));
        confirm.setHeaderText(Messages.get("dialog.confirm.header", plan.versionId()));
        confirm.initOwner(stageOf());
        var answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            setBusy(false);
            setStatusKey("status.cancelled");
            return;
        }

        currentPlan = plan;
        cancelRequested.set(false);
        startInstall(plan);
    }

    private void appendWarnings(StringBuilder message, List<Note> warnings) {
        if (warnings.isEmpty()) {
            return;
        }
        message.append('\n').append(Messages.get("dialog.confirm.warnings")).append('\n');
        for (Note warning : warnings) {
            message.append("  \u00b7 ").append(warning.describe()).append('\n');
        }
    }

    private void startInstall(InstallPlan plan) {
        setStatusKey("status.downloadStarting");
        progressBar.setProgress(0);
        Platform.runLater(() -> installButton.setText(Messages.get("app.button.cancel")));
        installButton.setDisable(false);
        installButton.setOnAction(event -> {
            if (installing.get()) {
                cancelRequested.set(true);
                setStatusKey("status.cancelling");
                logThroughLogger("status.cancelRequested");
            }
        });

        Consumer<InstallProgress> progress = this::postProgress;
        backgroundInstall(plan, progress);
    }

    private void backgroundInstall(InstallPlan plan, Consumer<InstallProgress> progress) {
        worker.submit(() -> {
            Installer.Outcome outcome;
            try {
                outcome = service.install(plan, progress, cancelRequested);
            } catch (RuntimeException e) {
                // A bug must not leave the window stuck in "installing" state.
                String detail = e.getClass().getSimpleName()
                        + (e.getMessage() == null ? "" : ": " + e.getMessage());
                outcome = new Installer.Outcome(false, plan.gameDirectory(), List.of(),
                        new AppError(io.github.mcxz.app.domain.ErrorType.INTERNAL_ERROR,
                                "err.internal", detail, e), 0);
            }
            Installer.Outcome finalOutcome = outcome;
            Platform.runLater(() -> onInstallFinished(finalOutcome));
        });
    }

    private void onInstallFinished(Installer.Outcome outcome) {
        installing.set(false);
        setBusy(false);
        installButton.setText(Messages.get("app.button.install"));
        installButton.setOnAction(event -> onInstall());
        updatePlanSummary();

        if (outcome.ok()) {
            progressBar.setProgress(1);
            setStatusKey("status.done");
            StringBuilder message = new StringBuilder();
            message.append(Messages.get("dialog.done.body",
                            currentPlan == null ? "" : currentPlan.versionId()))
                    .append('\n')
                    .append(Messages.get("dialog.done.directory")).append(' ')
                    .append(outcome.gameDirectory()).append('\n')
                    .append(Messages.get("dialog.done.files", outcome.installedFiles()))
                    .append("\n\n")
                    .append(Messages.get("dialog.done.hint"));
            if (!outcome.warnings().isEmpty()) {
                message.append("\n\n").append(Messages.get("dialog.done.warnings"));
                for (Note warning : outcome.warnings()) {
                    message.append("\n  \u00b7 ").append(warning.describe());
                }
            }
            logThroughLogger("status.done");
            showMessage(Alert.AlertType.INFORMATION,
                    Messages.get("dialog.done.title"), message.toString());
        } else {
            progressBar.setProgress(0);
            AppError error = outcome.error();
            if (error != null
                    && error.type() == io.github.mcxz.app.domain.ErrorType.CANCELLED) {
                setStatusKey("status.cancelled");
                logThroughLogger("status.cancelled");
                return;
            }
            setStatusKey("status.failed");
            showError(Messages.get("dialog.error.title"), error);
        }
    }

    /** Publishes a progress snapshot, coalescing repaints. */
    private void postProgress(InstallProgress progress) {
        // At most ~20 repaints per second: a byte counter fires far more often
        // than the eye can follow, and the FX thread has to stay responsive.
        long now = System.nanoTime();
        boolean important = progress.phase().isTerminal();
        if (!important && now - lastProgressPaint < 50_000_000L) {
            return;
        }
        lastProgressPaint = now;
        Platform.runLater(() -> paintProgress(progress));
    }

    private void paintProgress(InstallProgress progress) {
        progressBar.setProgress(progress.fraction());
        setStatus(progress.summaryLine());
        if (!progress.currentStep().isEmpty()) {
            planLabel.setText(progress.currentStep());
        }
    }

    // --------------------------------------------------------------- helpers

    private void setBusy(boolean busy) {
        installing.set(busy);
        // While an install runs the button becomes the cancel button and must stay
        // enabled, which is why it is not simply disabled with the rest.
        installButton.setDisable(busy
                ? false
                : versionList.getSelectionModel().getSelectedItem() == null);
        versionList.setDisable(busy);
        loaderBox.setDisable(busy);
        loaderVersionBox.setDisable(busy || !isModLoaderSelected());
        refreshButton.setDisable(busy);
        filterField.setDisable(busy);
        directoryField.setDisable(busy);
        sourceModeBox.setDisable(busy);
        companionApiBox.setDisable(busy);
        categoryGroup.getToggles().forEach(toggle -> {
            if (toggle instanceof ToggleButton tab) {
                tab.setDisable(busy);
            }
        });
        browseButton.setDisable(busy);
        languageBox.setDisable(busy);
    }

    private boolean isModLoaderSelected() {
        LoaderId loader = loaderBox.getSelectionModel().getSelectedItem();
        return loader != null && loader.isModLoader();
    }

    private void setStatus(String text) {
        statusTextKey = null;
        statusTextArgs = null;
        statusLabel.setText(text);
    }

    /**
     * Sets the status line from a message key so it can be re-rendered on a
     * language switch; {@link #setStatus} is for text that is already final.
     */
    private void setStatusKey(String key, Object... args) {
        statusTextKey = key;
        statusTextArgs = args;
        statusLabel.setText(Messages.get(key, args));
    }

    /** Runs {@code work} off the FX thread and hands the outcome back on it. */
    private <T> void background(
            ThrowableSupplier<T> work,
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
                Platform.runLater(() -> onFailure.accept(internalError(e)));
            } catch (Exception e) {
                // Checked types other than the two above are unexpected, but a
                // worker thread must never die silently: the window would sit on
                // "loading" forever with no way back.
                Platform.runLater(() -> onFailure.accept(internalError(e)));
            }
        });
    }

    private static AppError internalError(Exception e) {
        return new AppError(io.github.mcxz.app.domain.ErrorType.INTERNAL_ERROR,
                "err.internal",
                e.getClass().getSimpleName()
                        + (e.getMessage() == null ? "" : ": " + e.getMessage()),
                e);
    }

    @FunctionalInterface
    private interface ThrowableSupplier<T> {
        T get() throws Exception;
    }

    private void showError(String header, AppError error) {
        if (error == null) {
            showMessage(Alert.AlertType.ERROR, header, Messages.get("err.unknown"));
            return;
        }
        StringBuilder detail = new StringBuilder(error.describe());
        if (!error.detail().isEmpty()) {
            detail.append('\n').append(error.detail());
        }
        if (error.isUserActionable()) {
            detail.append("\n\n").append(Messages.get("hint.userActionable"));
        } else if (error.isRetryable()) {
            detail.append("\n\n").append(Messages.get("hint.retryable"));
        }
        // The dialog and the log must not both own a copy of this failure: the log
        // carries the English diagnostic line, the dialog carries the translated one.
        context.logger().error("[" + error.type() + "] " + error.describe(
                io.github.mcxz.app.i18n.Messages.ENGLISH)
                + (error.detail() == null || error.detail().isEmpty()
                        ? "" : " — " + error.detail()));
        showMessage(Alert.AlertType.ERROR, header, detail.toString());
    }

    private void showMessage(Alert.AlertType type, String header, String content) {
        Alert alert = new Alert(type, content, ButtonType.OK);
        alert.setTitle(header);
        alert.setHeaderText(header);
        alert.initOwner(stageOf());
        alert.getDialogPane().setPrefWidth(560);
        alert.showAndWait();
    }

    /**
     * Receives a line from the shared logger.
     *
     * <p>Public because the logger is built before this class exists and the
     * launcher hands it over afterwards. The line arrives already formatted and
     * redacted, so it is shown verbatim — that is what makes the log window and the
     * log file agree, which is the property the error-handling document promises.
     *
     * <p>Lines are buffered even while the window is closed, so opening it later
     * shows the whole run rather than the tail after the last open.
     */
    public void appendLogLine(String line) {
        logWindow.append(line);
    }

    /**
     * Emits a localised note through the shared logger instead of into the pane.
     *
     * <p>The pane is a view of the log, not a second log: the documented promise is
     * that it shows the same lines the file does, and a line written only to the pane
     * would exist in one place and not the other. So a UI event that deserves a log
     * entry is logged, the logger fans it out to the pane and the file together, and
     * the wording is looked up here — which keeps the entry readable while staying in
     * the log's own format.
     */
    private void logThroughLogger(String messageKey, Object... args) {
        context.logger().info(Messages.get(messageKey, args));
    }

    private Stage stageOf() {
        var scene = root.getScene();
        return scene == null ? null : (Stage) scene.getWindow();
    }

    private static Path pathOf(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Path.of(text.trim()).toAbsolutePath().normalize();
        } catch (java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    private static String labelOf(VersionType type) {
        return switch (type) {
            case RELEASE -> Messages.get("version.release");
            case SNAPSHOT -> Messages.get("version.snapshot");
            case OLD_BETA -> "Beta";
            case OLD_ALPHA -> "Alpha";
        };
    }

    /** Exposed for tests that want to assert the version list formatting. */
    static String describeVersion(MinecraftVersion version) {
        return version.id() + " (" + labelOf(version.type()) + ")";
    }

    /** Kept so future panels can bind a list view's height to the window. */
    static ScrollPane scroll(Parent content) {
        ScrollPane pane = new ScrollPane(content);
        pane.setFitToWidth(true);
        return pane;
    }
}
