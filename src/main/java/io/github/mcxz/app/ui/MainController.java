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
import io.github.mcxz.app.domain.VersionType;
import io.github.mcxz.app.loader.LoaderVersion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.value.ObservableValue;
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
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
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
 */
public final class MainController {

    private final AppContext context;
    private final AppService service;
    private final ExecutorService worker;

    private final BorderPane root = new BorderPane();

    private final TextField directoryField = new TextField();
    private final CheckBox mirrorBox = new CheckBox("使用镜像加速（推荐）");
    private final CheckBox snapshotBox = new CheckBox("显示快照与旧版本");
    private final TextField filterField = new TextField();
    private final javafx.scene.control.ListView<MinecraftVersion> versionList =
            new javafx.scene.control.ListView<>();
    private final ComboBox<LoaderId> loaderBox = new ComboBox<>();
    private final ComboBox<LoaderVersion> loaderVersionBox = new ComboBox<>();
    private final Label planLabel = new Label("请选择版本");
    private final Label statusLabel = new Label("就绪");
    private final ProgressBar progressBar = new ProgressBar(0);
    private final Button installButton = new Button("开始安装");
    private final Button refreshButton = new Button("刷新版本列表");
    private final TextArea logArea = new TextArea();

    /** Set while an install is running; guards every control that could race it. */
    private final AtomicBoolean installing = new AtomicBoolean(false);
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    private List<MinecraftVersion> allVersions = List.of();
    private InstallPlan currentPlan;
    private long lastProgressPaint;

    public MainController(AppContext context) {
        this.context = context;
        this.service = context.service();
        this.worker = Executors.newFixedThreadPool(3, runnable -> {
            Thread thread = new Thread(runnable, "mcxz-worker");
            thread.setDaemon(true);
            return thread;
        });
        build();
    }

    public Parent root() {
        return root;
    }

    /** Called after the stage is shown, so the first refresh has a visible window. */
    public void start() {
        directoryField.setText(McxzLauncher.defaultGameDirectory().toString());
        mirrorBox.setSelected(true);
        loadVersions();
    }

    public void shutdown() {
        cancelRequested.set(true);
        worker.shutdownNow();
    }

    // ---------------------------------------------------------------- layout

    private void build() {
        root.setTop(buildHeader());
        root.setCenter(buildBody());
        root.setBottom(buildFooter());
        root.setPadding(new Insets(12));
        root.setPrefWidth(960);
    }

    private Parent buildHeader() {
        Label title = new Label("MCXZ");
        title.getStyleClass().add("app-title");

        Label subtitle = new Label("Minecraft Java 版安装器 · 安装完成后可用 HMCL / PCL 启动");
        subtitle.getStyleClass().add("app-subtitle");

        VBox titles = new VBox(2, title, subtitle);

        directoryField.setPrefColumnCount(28);
        directoryField.setTooltip(new Tooltip("游戏目录，安装产物会写到这里"));
        Button browse = new Button("浏览…");
        browse.setOnAction(event -> chooseDirectory());

        Label dirLabel = new Label("游戏目录：");
        HBox directoryRow = new HBox(6, dirLabel, directoryField, browse);
        directoryRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(directoryField, Priority.ALWAYS);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        VBox header = new VBox(10, titles, directoryRow);
        header.setPadding(new Insets(0, 0, 12, 0));
        return header;
    }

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
        Label heading = new Label("1. 选择 Minecraft 版本");
        heading.getStyleClass().add("section-title");

        filterField.setPromptText("搜索版本号，例如 1.21");
        filterField.textProperty().addListener((obs, old, value) -> applyFilter());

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

        // Releases only by default. Snapshots outnumber releases roughly three to
        // one, so starting with them visible buries every stable version under a
        // wall of 26.4-snapshot-N entries and makes the obvious first pick wrong.
        snapshotBox.setSelected(false);
        snapshotBox.selectedProperty().addListener((obs, old, value) -> applyFilter());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox controls = new HBox(8, filterField, snapshotBox, refreshButton);
        controls.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(filterField, Priority.ALWAYS);

        return new VBox(8, heading, controls, versionList);
    }

    private VBox buildLoaderPanel() {
        Label heading = new Label("2. 选择加载器");
        heading.getStyleClass().add("section-title");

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
                        : version.version() + "（测试版）";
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

        Label loaderLabel = new Label("加载器");
        Label versionLabel = new Label("加载器版本");

        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(8);
        form.add(loaderLabel, 0, 0);
        form.add(loaderBox, 1, 0);
        form.add(versionLabel, 0, 1);
        form.add(loaderVersionBox, 1, 1);
        ColumnConstraints labelColumn = new ColumnConstraints();
        labelColumn.setMinWidth(78);
        ColumnConstraints fieldColumn = new ColumnConstraints();
        fieldColumn.setHgrow(Priority.ALWAYS);
        form.getColumnConstraints().addAll(labelColumn, fieldColumn);
        loaderBox.setMaxWidth(Double.MAX_VALUE);

        planLabel.setWrapText(true);
        planLabel.getStyleClass().add("plan-summary");

        VBox box = new VBox(10, heading, form, mirrorBox, planLabel);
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
        progressRow.setPadding(new Insets(12, 0, 8, 0));
        statusLabel.setMinWidth(Region.USE_PREF_SIZE);

        logArea.setEditable(false);
        logArea.setPrefRowCount(6);
        logArea.setWrapText(false);
        logArea.setStyle("-fx-font-family: 'Consolas', monospace; -fx-font-size: 11px;");
        Label logHeading = new Label("日志");
        logHeading.getStyleClass().add("section-title");
        VBox logBox = new VBox(4, logHeading, logArea);
        VBox.setVgrow(logArea, Priority.ALWAYS);

        VBox footer = new VBox(progressRow, logBox);
        return footer;
    }

    // ------------------------------------------------------------- behaviour

    private void chooseDirectory() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("选择游戏目录");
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
        setStatus("正在获取版本列表…");
        boolean includeSnapshots = snapshotBox.isSelected();
        boolean mirror = mirrorBox.isSelected();
        background(() -> service.listMinecraftVersions(includeSnapshots, mirror), versions -> {
            allVersions = versions;
            applyFilter();
            refreshButton.setDisable(false);
            setStatus("已获取 " + versions.size() + " 个版本");
            if (!versions.isEmpty() && versionList.getSelectionModel().isEmpty()) {
                // Preselect the newest release shown, not simply the first row: with
                // snapshots filtered out the first row already is the newest release,
                // but a user who typed a filter has narrowed the list deliberately, so
                // selecting row one keeps their intent.
                versionList.getSelectionModel().selectFirst();
            }
        }, error -> {
            refreshButton.setDisable(false);
            setStatus("获取版本列表失败");
            showError("获取版本列表失败", error);
            // A dead manifest must not leave an empty list that looks like "no
            // versions exist"; say so in the log.
            appendLog("无法读取版本清单：" + error.message());
        });
    }

    private void applyFilter() {
        String needle = filterField.getText() == null
                ? "" : filterField.getText().trim().toLowerCase(java.util.Locale.ROOT);
        boolean includeOld = snapshotBox.isSelected();
        List<MinecraftVersion> filtered = new ArrayList<>();
        for (MinecraftVersion version : allVersions) {
            if (!includeOld && version.type() != VersionType.RELEASE) {
                continue;
            }
            if (!needle.isEmpty()
                    && !version.id().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                continue;
            }
            filtered.add(version);
        }
        MinecraftVersion selected = versionList.getSelectionModel().getSelectedItem();
        versionList.setItems(FXCollections.observableArrayList(filtered));
        if (selected != null && filtered.contains(selected)) {
            versionList.getSelectionModel().select(selected);
        }
    }

    private void onVersionSelected(MinecraftVersion version) {
        currentPlan = null;
        updatePlanSummary();
        if (version == null) {
            loaderVersionBox.setItems(FXCollections.observableArrayList());
            loaderVersionBox.setDisable(true);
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
            return;
        }
        loaderVersionBox.setDisable(true);
        loaderVersionBox.setItems(FXCollections.observableArrayList());
        setStatus("正在获取 " + loader.displayName() + " 版本列表…");
        String versionId = mc.id();
        background(() -> service.listLoaderVersions(loader, versionId), versions -> {
            loaderVersionBox.setItems(FXCollections.observableArrayList(versions));
            loaderVersionBox.setDisable(versions.isEmpty());
            if (!versions.isEmpty()) {
                loaderVersionBox.getSelectionModel().selectFirst();
            }
            setStatus(versions.isEmpty()
                    ? loader.displayName() + " 不支持 Minecraft " + versionId
                    : "已获取 " + versions.size() + " 个 " + loader.displayName() + " 版本");
        }, error -> {
            setStatus("获取 " + loader.displayName() + " 版本失败");
            appendLog("加载器元数据不可用：" + error.message());
        });
    }

    private void updatePlanSummary() {
        MinecraftVersion mc = versionList.getSelectionModel().getSelectedItem();
        LoaderId loader = loaderBox.getSelectionModel().getSelectedItem();
        // The button is the cancel button while an install runs; its state is
        // owned by the install flow, not by the form.
        boolean lockButton = !installing.get();
        if (mc == null) {
            planLabel.setText("请选择版本");
            if (lockButton) {
                installButton.setDisable(true);
            }
            return;
        }
        if (loader != null && loader.isModLoader()) {
            LoaderVersion lv = loaderVersionBox.getSelectionModel().getSelectedItem();
            if (lv == null) {
                planLabel.setText("等待选择 " + loader.displayName() + " 版本");
                if (lockButton) {
                    installButton.setDisable(true);
                }
                return;
            }
            planLabel.setText("将安装 " + mc.id() + " + " + loader.displayName()
                    + " " + lv.version());
        } else {
            planLabel.setText("将安装原版 " + mc.id());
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
            showMessage(Alert.AlertType.WARNING, "请先选择游戏目录",
                    "需要先指定一个安装目录，安装产物会写入该目录。");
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

        boolean mirror = mirrorBox.isSelected();
        String mcId = mc.id();
        String finalLoaderVersion = loaderVersion;
        setBusy(true);
        setStatus("正在解析版本信息…");
        progressBar.setProgress(0);
        appendLog("开始安装：" + mcId + " / " + loader.displayName()
                + (loaderVersion == null ? "" : " " + loaderVersion));

        background(() -> service.plan(directory, mcId, loader, finalLoaderVersion, mirror),
                planned -> confirmAndInstall(planned), error -> {
                    setBusy(false);
                    setStatus("解析失败");
                    showError("无法生成安装方案", error);
                });
    }

    private void confirmAndInstall(InstallPlanner.Planned planned) {
        InstallPlan plan = planned.plan();
        String size = InstallProgress.formatBytes(plan.totalDownloadBytes());
        StringBuilder message = new StringBuilder();
        message.append("版本标识：").append(plan.versionId()).append('\n')
                .append("游戏目录：").append(plan.gameDirectory()).append('\n')
                .append("需要下载：").append(size).append("，共 ")
                .append(plan.files().size()).append(" 个文件\n");
        if (plan.loader().isModLoader()) {
            message.append("加载器：").append(plan.loader().displayName())
                    .append(' ').append(plan.loaderVersion()).append('\n');
        }
        if (!planned.warnings().isEmpty()) {
            message.append('\n');
            for (String warning : planned.warnings()) {
                message.append("注意：").append(warning).append('\n');
            }
        }
        message.append("\n现在开始安装吗？");

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, message.toString(),
                ButtonType.OK, ButtonType.CANCEL);
        confirm.setTitle("确认安装");
        confirm.setHeaderText("即将安装 " + plan.versionId());
        confirm.initOwner(stageOf());
        var answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            setBusy(false);
            setStatus("已取消");
            return;
        }

        currentPlan = plan;
        cancelRequested.set(false);
        startInstall(plan);
    }

    private void startInstall(InstallPlan plan) {
        setStatus("开始下载…");
        progressBar.setProgress(0);
        Platform.runLater(() -> installButton.setText("取消"));
        installButton.setDisable(false);
        installButton.setOnAction(event -> {
            if (installing.get()) {
                cancelRequested.set(true);
                setStatus("正在取消…");
                appendLog("用户请求取消安装");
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
                                "安装过程出现内部错误", detail, e), 0);
            }
            Installer.Outcome finalOutcome = outcome;
            Platform.runLater(() -> onInstallFinished(finalOutcome));
        });
    }

    private void onInstallFinished(Installer.Outcome outcome) {
        installing.set(false);
        setBusy(false);
        installButton.setText("开始安装");
        installButton.setOnAction(event -> onInstall());
        updatePlanSummary();

        if (outcome.ok()) {
            progressBar.setProgress(1);
            setStatus("安装完成");
            StringBuilder message = new StringBuilder();
            message.append("已安装 ").append(currentPlan == null ? "" : currentPlan.versionId())
                    .append('\n')
                    .append("目录：").append(outcome.gameDirectory()).append('\n')
                    .append("文件：").append(outcome.installedFiles()).append(" 个\n\n")
                    .append("请用 HMCL 或 PCL 打开该目录，确认版本出现在版本列表中。");
            if (!outcome.warnings().isEmpty()) {
                message.append("\n\n提示：\n");
                for (String warning : outcome.warnings()) {
                    message.append("· ").append(warning).append('\n');
                }
            }
            appendLog("安装完成");
            showMessage(Alert.AlertType.INFORMATION, "安装完成", message.toString());
        } else {
            progressBar.setProgress(0);
            AppError error = outcome.error();
            if (error != null
                    && error.type() == io.github.mcxz.app.domain.ErrorType.CANCELLED) {
                setStatus("已取消");
                appendLog("安装已取消");
                return;
            }
            setStatus("安装失败");
            showError("安装失败", error);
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
        // While an install runs the button becomes "取消" and must stay enabled,
        // which is why it is not simply disabled with the rest.
        installButton.setDisable(busy
                ? false
                : versionList.getSelectionModel().getSelectedItem() == null);
        versionList.setDisable(busy);
        loaderBox.setDisable(busy);
        loaderVersionBox.setDisable(busy || !isModLoaderSelected());
        refreshButton.setDisable(busy);
        filterField.setDisable(busy);
        directoryField.setDisable(busy);
        mirrorBox.setDisable(busy);
        snapshotBox.setDisable(busy);
    }

    private boolean isModLoaderSelected() {
        LoaderId loader = loaderBox.getSelectionModel().getSelectedItem();
        return loader != null && loader.isModLoader();
    }

    private void setStatus(String text) {
        statusLabel.setText(text);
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
                Platform.runLater(() -> onFailure.accept(new AppError(
                        io.github.mcxz.app.domain.ErrorType.INTERNAL_ERROR,
                        "内部错误",
                        e.getClass().getSimpleName()
                                + (e.getMessage() == null ? "" : ": " + e.getMessage()),
                        e)));
            } catch (Exception e) {
                // Checked types other than the two above are unexpected, but a
                // worker thread must never die silently: the window would sit on
                // "loading" forever with no way back.
                Platform.runLater(() -> onFailure.accept(new AppError(
                        io.github.mcxz.app.domain.ErrorType.INTERNAL_ERROR,
                        "内部错误",
                        e.getClass().getSimpleName()
                                + (e.getMessage() == null ? "" : ": " + e.getMessage()),
                        e)));
            }
        });
    }

    @FunctionalInterface
    private interface ThrowableSupplier<T> {
        T get() throws Exception;
    }

    private void showError(String header, AppError error) {
        if (error == null) {
            showMessage(Alert.AlertType.ERROR, header, "未知错误");
            return;
        }
        StringBuilder detail = new StringBuilder(error.message());
        if (!error.detail().isEmpty()) {
            detail.append('\n').append(error.detail());
        }
        if (error.isUserActionable()) {
            detail.append("\n\n可以调整设置后重试。");
        } else if (error.isRetryable()) {
            detail.append("\n\n这是临时问题，稍后重试通常可以解决。");
        }
        appendLog("[" + error.type() + "] " + error.message());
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

    private void appendLog(String line) {
        logArea.appendText(line + System.lineSeparator());
        // Keep the buffer bounded; the file log keeps everything.
        String text = logArea.getText();
        if (text.length() > 40_000) {
            logArea.setText(text.substring(text.length() - 30_000));
        }
    }

    private Stage stageOf() {
        return (Stage) root.getScene().getWindow();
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
            case RELEASE -> "正式版";
            case SNAPSHOT -> "快照";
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
