package io.github.mcxz.app.ui;

import io.github.mcxz.app.application.AppService;
import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.domain.MinecraftVersion;
import io.github.mcxz.app.filesystem.InstalledVersion;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.stage.Window;

/**
 * Shared coordinator hooks exposed by {@link MainController} to sibling mode panes
 * ({@link ModpackPane} and {@link ResourceBrowserPane}).
 */
interface MainHost {

    AppService service();

    ExecutorService worker();

    IconCache iconCache();

    Window ownerWindow();

    Path resolvedGameDirectory();

    boolean preferMirror();

    List<InstalledVersion> installedVersions();

    Set<String> installedVersionIds();

    List<MinecraftVersion> minecraftVersions();

    boolean isBusy();

    AtomicBoolean cancelFlag();

    /** Locks the UI and switches the shared footer button into cancel mode. */
    boolean beginLongTask(String initialStatusKey, Object... args);

    /** Unlocks the UI after a long-running task finishes or fails. */
    void endLongTask(boolean succeeded, String statusKey, Object... args);

    void postProgress(InstallProgress progress);

    void setStatusKey(String key, Object... args);

    void refreshInstalledVersions();
}
