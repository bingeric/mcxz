package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppContext;
import io.github.mcxz.app.domain.SourceMode;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.logging.LogFiles;
import io.github.mcxz.app.runtime.UserConfig;
import java.util.function.Consumer;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.stage.Screen;
import javafx.stage.Stage;

/**
 * The JavaFX {@link Application} implementation.
 *
 * <p>Kept separate from {@link McxzLauncher} so the launcher stays completely
 * free of {@code javafx.*} imports and can bootstrap platform-specific JavaFX
 * libraries from a universal cross-platform JAR before this class is ever loaded.
 */
public final class McxzApplication extends Application {

    private static final int WINDOW_WIDTH = 1040;
    private static final int WINDOW_HEIGHT = 720;
    private static final int MIN_WIDTH = 760;
    private static final int MIN_HEIGHT = 520;
    /** Never open taller or wider than this fraction of the usable screen. */
    private static final double SCREEN_FILL = 0.92;

    /** Entry point invoked reflectively by {@link McxzLauncher}. */
    public static void launchApp(String[] args) {
        Application.launch(McxzApplication.class, args);
    }

    @Override
    public void start(Stage stage) {
        UserConfig config = UserConfig.open();
        Messages.setLocale(Messages.fromTag(config.get(UserConfig.KEY_LANGUAGE, "auto")));

        LogStream uiLog = new LogStream();
        Consumer<String> fileLog = LogFiles.sink(UserConfig.defaultDirectory().resolve("logs"));

        AppContext context = AppContext.create(sourceMode(config), uiLog, fileLog);
        MainController controller = new MainController(context, config);
        uiLog.attach(controller::appendLogLine);

        Scene scene = new Scene(controller.root(), WINDOW_WIDTH, WINDOW_HEIGHT);
        loadStylesheet(scene);

        stage.setTitle(Messages.get("app.title"));
        stage.setScene(scene);
        fitToScreen(stage);
        loadIcon(stage);
        stage.setOnCloseRequest(event -> controller.shutdown());
        stage.show();

        controller.start();
    }

    private static SourceMode sourceMode(UserConfig config) {
        return SourceMode.fromName(config.get(UserConfig.KEY_SOURCE, "AUTO"));
    }

    private void fitToScreen(Stage stage) {
        Screen screen = primaryScreen();
        if (screen == null) {
            stage.setMinWidth(MIN_WIDTH);
            stage.setMinHeight(MIN_HEIGHT);
            return;
        }
        var bounds = screen.getVisualBounds();
        double usableWidth = bounds.getWidth();
        double usableHeight = bounds.getHeight();
        double originX = bounds.getMinX();
        double originY = bounds.getMinY();

        double minWidth = Math.min(MIN_WIDTH, Math.max(480, usableWidth * 0.94));
        double minHeight = Math.min(MIN_HEIGHT, Math.max(400, usableHeight * 0.92));
        stage.setMinWidth(minWidth);
        stage.setMinHeight(minHeight);

        double width = Math.max(minWidth, Math.min(WINDOW_WIDTH, usableWidth * SCREEN_FILL));
        double height = Math.max(minHeight, Math.min(WINDOW_HEIGHT, usableHeight * SCREEN_FILL));
        stage.setWidth(width);
        stage.setHeight(height);
        stage.setX(originX + Math.max(0, (usableWidth - width) / 2));
        stage.setY(originY + Math.max(0, (usableHeight - height) / 2));
    }

    private static Screen primaryScreen() {
        Screen screen = Screen.getPrimary();
        if (screen != null) {
            return screen;
        }
        var screens = Screen.getScreens();
        return screens.isEmpty() ? null : screens.get(0);
    }

    private void loadStylesheet(Scene scene) {
        var resource = McxzApplication.class.getResource("/io/github/mcxz/app/ui/mcxz.css");
        if (resource != null) {
            scene.getStylesheets().add(resource.toExternalForm());
        }
    }

    private void loadIcon(Stage stage) {
        var resource = McxzApplication.class.getResource("/io/github/mcxz/app/ui/icon.png");
        if (resource != null) {
            stage.getIcons().add(new Image(resource.toExternalForm()));
        }
    }

    @Override
    public void stop() {
        // Shutdown runs through the stage close handler so active work can unwind cleanly.
    }
}
