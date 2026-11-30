package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppContext;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The JavaFX entry point.
 *
 * <h2>Why this class does not extend Application</h2>
 *
 * <p>When JavaFX is on the classpath rather than the module path, launching a
 * class that extends {@link Application} directly fails with "JavaFX runtime
 * components are missing", because the launcher checks for the JavaFX modules
 * before it hands control to the application class. Launching a separate main
 * class that then calls {@link Application#launch} sidesteps that check
 * completely. This is the reason for the otherwise puzzling two-class layout.
 */
public final class McxzLauncher {

    private McxzLauncher() {
    }

    public static void main(String[] args) {
        Application.launch(McxzApplication.class, args);
    }

    /** The actual application, kept separate so the launcher above stays trivial. */
    public static final class McxzApplication extends Application {

        private static final int WINDOW_WIDTH = 1040;
        private static final int WINDOW_HEIGHT = 720;
        private static final int MIN_WIDTH = 760;
        private static final int MIN_HEIGHT = 520;
        /** Never open taller or wider than this fraction of the usable screen. */
        private static final double SCREEN_FILL = 0.92;

        @Override
        public void start(Stage stage) {
            // Apply the saved settings before anything renders. Doing it later
            // means the first frame is drawn in the wrong language and the title
            // visibly flips a moment after the window appears.
            io.github.mcxz.app.runtime.UserConfig config =
                    io.github.mcxz.app.runtime.UserConfig.open();
            io.github.mcxz.app.i18n.Messages.setLocale(
                    io.github.mcxz.app.i18n.Messages.fromTag(
                            config.get(io.github.mcxz.app.runtime.UserConfig.KEY_LANGUAGE, "auto")));

            // Both sinks are wired before anything can log. The UI sink buffers
            // until the controller exists; the file sink writes from the first line,
            // so a crash before the window appears still leaves a trace on disk.
            LogStream uiLog = new LogStream();
            java.util.function.Consumer<String> fileLog =
                    io.github.mcxz.app.logging.LogFiles.sink(
                            io.github.mcxz.app.runtime.UserConfig.defaultDirectory()
                                    .resolve("logs"));

            AppContext context = AppContext.create(sourceMode(config), uiLog, fileLog);
            MainController controller = new MainController(context, config);
            uiLog.attach(controller::appendLogLine);

            Scene scene = new Scene(controller.root(), WINDOW_WIDTH, WINDOW_HEIGHT);
            loadStylesheet(scene);

            stage.setTitle(io.github.mcxz.app.i18n.Messages.get("app.title"));
            stage.setScene(scene);
            // The logical size above is a wish, not a guarantee. On a laptop panel
            // running at 150%/175% scaling the usable height can be under 650 logical
            // pixels; fitToScreen clamps both initial and minimum dimensions to the
            // actual usable screen area so the window never overflows off-screen.
            fitToScreen(stage);
            loadIcon(stage);
            stage.setOnCloseRequest(event -> controller.shutdown());
            stage.show();

            controller.start();
        }

        /**
         * The download-source mode saved in the settings, defaulting to auto.
         *
         * <p>Kept here rather than inside the controller because the mode decides
         * the whole wiring of the source layer, which is built once at start-up.
         * Changing it takes effect on the next launch, and the UI says so next to
         * the selector.
         */
        private static io.github.mcxz.app.domain.SourceMode sourceMode(
                io.github.mcxz.app.runtime.UserConfig config) {
            return io.github.mcxz.app.domain.SourceMode.fromName(
                    config.get(io.github.mcxz.app.runtime.UserConfig.KEY_SOURCE, "AUTO"));
        }

        /** Shrinks the opening window and minimum bounds when the usable screen area is smaller. */
        private void fitToScreen(Stage stage) {
            var screen = primaryScreen();
            if (screen == null) {
                stage.setMinWidth(MIN_WIDTH);
                stage.setMinHeight(MIN_HEIGHT);
                return;
            }
            // Screen.getVisualBounds() already returns coordinates and dimensions in
            // JavaFX logical pixels (DIP). Dividing by output scale would shrink the
            // window twice on high-DPI displays and shift multi-monitor coordinates.
            var bounds = screen.getVisualBounds();
            double usableWidth = bounds.getWidth();
            double usableHeight = bounds.getHeight();
            double originX = bounds.getMinX();
            double originY = bounds.getMinY();

            double minWidth = Math.min(MIN_WIDTH, Math.max(480, usableWidth * 0.94));
            double minHeight = Math.min(MIN_HEIGHT, Math.max(400, usableHeight * 0.92));
            stage.setMinWidth(minWidth);
            stage.setMinHeight(minHeight);

            double width = Math.max(minWidth,
                    Math.min(WINDOW_WIDTH, usableWidth * SCREEN_FILL));
            double height = Math.max(minHeight,
                    Math.min(WINDOW_HEIGHT, usableHeight * SCREEN_FILL));
            stage.setWidth(width);
            stage.setHeight(height);
            // Centre using the numbers just computed rather than reading them back:
            // the width and height of a stage that has not been shown yet report NaN
            // on some window managers, and a NaN coordinate silently cancels the
            // placement.
            stage.setX(originX + Math.max(0, (usableWidth - width) / 2));
            stage.setY(originY + Math.max(0, (usableHeight - height) / 2));
        }

        /**
         * The primary screen, falling back to whatever screen exists.
         *
         * <p>{@code Screen.getPrimary()} can answer null on a single-monitor setup
         * while {@code getScreens()} is not empty, which used to skip the sizing
         * pass entirely and leave the window at its unscaled default size.
         */
        private static javafx.stage.Screen primaryScreen() {
            var screen = javafx.stage.Screen.getPrimary();
            if (screen != null) {
                return screen;
            }
            var screens = javafx.stage.Screen.getScreens();
            return screens.isEmpty() ? null : screens.get(0);
        }

        private void loadStylesheet(Scene scene) {
            var resource = McxzLauncher.class.getResource("/io/github/mcxz/app/ui/mcxz.css");
            if (resource != null) {
                scene.getStylesheets().add(resource.toExternalForm());
            }
            // A missing stylesheet is not fatal: the UI is fully usable with the
            // default JavaFX theme, so there is nothing to report to the user.
        }

        private void loadIcon(Stage stage) {
            var resource = McxzLauncher.class.getResource("/io/github/mcxz/app/ui/icon.png");
            if (resource != null) {
                stage.getIcons().add(new Image(resource.toExternalForm()));
            }
        }

        @Override
        public void stop() {
            // Controllers shut down through the close handler so a cancelled
            // install gets the chance to unwind; nothing to do here.
        }
    }

    /** Where the default game directory is guessed from, for the first launch. */
    public static Path defaultGameDirectory() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        String home = System.getProperty("user.home");
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            if (appData != null && !appData.isBlank()) {
                return Path.of(appData, ".minecraft").toAbsolutePath().normalize();
            }
            if (home != null && !home.isBlank()) {
                return Path.of(home, "AppData", "Roaming", ".minecraft").toAbsolutePath().normalize();
            }
        } else if (os.contains("mac") || os.contains("darwin")) {
            if (home != null && !home.isBlank()) {
                return Path.of(home, "Library", "Application Support", "minecraft")
                        .toAbsolutePath().normalize();
            }
        }
        if (home == null || home.isBlank()) {
            return Path.of(".minecraft").toAbsolutePath().normalize();
        }
        return Path.of(home, ".minecraft").toAbsolutePath().normalize();
    }
}
