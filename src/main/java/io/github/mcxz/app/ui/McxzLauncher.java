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

        private static final int WINDOW_WIDTH = 960;
        private static final int WINDOW_HEIGHT = 680;
        private static final int MIN_WIDTH = 820;
        private static final int MIN_HEIGHT = 560;
        /** Never open taller or wider than this fraction of the usable screen. */
        private static final double SCREEN_FILL = 0.9;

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
            stage.setMinWidth(MIN_WIDTH);
            stage.setMinHeight(MIN_HEIGHT);
            // The logical size above is a wish, not a guarantee. On a laptop panel
            // running at 150% scaling the usable height can be under 700 logical
            // pixels, and a window taller than the screen hides the install button
            // and the log with no way to scroll to them.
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

        /** Shrinks the opening window when the usable screen area is smaller. */
        private void fitToScreen(Stage stage) {
            var screen = primaryScreen();
            if (screen == null) {
                return;
            }
            // Screen.getVisualBounds() reports the panel in its own pixel grid, while
            // a Stage is positioned and sized in logical units. At 150% scaling those
            // differ by a factor of 1.5, so using the bounds directly made the window
            // taller than the screen and pushed the install button and log out of
            // reach. Divide by the output scale to get comparable numbers.
            var bounds = screen.getVisualBounds();
            double scale = Math.max(1.0, screen.getOutputScaleX());
            double usableWidth = bounds.getWidth() / scale;
            double usableHeight = bounds.getHeight() / scale;
            double originX = bounds.getMinX() / scale;
            double originY = bounds.getMinY() / scale;

            double width = Math.max(MIN_WIDTH,
                    Math.min(WINDOW_WIDTH, usableWidth * SCREEN_FILL));
            double height = Math.max(MIN_HEIGHT,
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
    static Path defaultGameDirectory() {
        String home = System.getProperty("user.home");
        if (home == null || home.isBlank()) {
            return Path.of(".").toAbsolutePath().normalize();
        }
        Path candidate = Path.of(home, ".minecraft");
        return Files.isDirectory(candidate) ? candidate : candidate;
    }
}
