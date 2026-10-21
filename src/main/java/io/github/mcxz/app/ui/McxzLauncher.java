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

        @Override
        public void start(Stage stage) {
            AppContext context = AppContext.create(true, null);
            MainController controller = new MainController(context);

            Scene scene = new Scene(controller.root(), WINDOW_WIDTH, WINDOW_HEIGHT);
            loadStylesheet(scene);

            stage.setTitle("MCXZ — Minecraft 安装器");
            stage.setScene(scene);
            stage.setMinWidth(820);
            stage.setMinHeight(600);
            loadIcon(stage);
            stage.setOnCloseRequest(event -> controller.shutdown());
            stage.show();

            controller.start();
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
