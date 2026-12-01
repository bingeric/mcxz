package io.github.mcxz.app.runtime;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.filesystem.StagingArea;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * Settings that survive a restart.
 *
 * <h2>Why a file and not the preferences API</h2>
 *
 * <p>{@code java.util.prefs} writes to the Windows registry, to a macOS plist, or
 * to a {@code .java/.userPrefs} tree depending on the platform. All three are
 * awkward to inspect, awkward to reset, and impossible to redirect for a test.
 * A plain properties file next to the user's other application data is boring,
 * greppable, and deletable.
 *
 * <h2>Why {@code -Dmcxz.config.dir}</h2>
 *
 * <p>The platform default locations are not always writable: a locked-down
 * machine, a read-only roaming profile, or the sandboxed environment this project
 * is developed in all refuse them. Rather than silently losing the user's chosen
 * language, the directory can be overridden. It also gives tests a real
 * filesystem without touching the developer's own settings.
 *
 * <h2>Failure policy</h2>
 *
 * <p>A configuration file is a convenience, never a precondition. A missing file,
 * an unreadable file, and a corrupt file all produce an empty configuration and
 * let the application start; the reason is kept in {@link #loadError()} and
 * {@link #saveError()} so the UI can say so instead of pretending it worked.
 */
public final class UserConfig {

    /** System property that replaces the platform default directory. */
    public static final String DIRECTORY_PROPERTY = "mcxz.config.dir";

    /** File name inside the configuration directory. */
    public static final String FILE_NAME = "config.properties";

    /** Key holding the UI language: {@code auto}, {@code zh}, or {@code en}. */
    public static final String KEY_LANGUAGE = "language";

    /** Key holding the download source policy: {@code auto}, {@code official}, or {@code mirror}. */
    public static final String KEY_SOURCE = "source";

    /** Key holding the user's last selected directory. */
    public static final String KEY_GAME_DIR = "gameDirectory";

    /** Whether selecting a parent folder automatically creates a {@code .minecraft} subfolder. */
    public static final String KEY_AUTO_DOT_MINECRAFT = "autoDotMinecraft";

    /** Whether each installed version isolates its mods/saves/configs under {@code versions/<id>/}. */
    public static final String KEY_VERSION_ISOLATION = "versionIsolation";

    /** Key holding the download concurrency level: e.g. {@code 8}, {@code 16}, {@code 32}, {@code 64}. */
    public static final String KEY_CONCURRENCY = "downloadConcurrency";

    /** Key holding the UI theme: {@code light} or {@code dark}. */
    public static final String KEY_THEME = "theme";

    private final Path directory;
    private final Path file;
    private final Properties values = new Properties();
    private AppError loadError;
    private AppError saveError;

    private UserConfig(Path directory) {
        this.directory = directory;
        this.file = directory.resolve(FILE_NAME);
    }

    /**
     * Opens the configuration at the platform default location, or at the
     * directory named by {@code -Dmcxz.config.dir} when that is set.
     */
    public static UserConfig open() {
        return open(defaultDirectory());
    }

    /** Opens the configuration in {@code directory}, creating nothing yet. */
    public static UserConfig open(Path directory) {
        Objects.requireNonNull(directory, "directory");
        UserConfig config = new UserConfig(directory);
        config.load();
        return config;
    }

    /**
     * The directory used when {@code -Dmcxz.config.dir} is not set.
     *
     * <p>Follows each platform's own convention rather than inventing one:
     * {@code %APPDATA%\MCXZ} on Windows, {@code $XDG_CONFIG_HOME/mcxz} on Linux,
     * {@code ~/Library/Application Support/MCXZ} on macOS.
     */
    public static Path defaultDirectory() {
        String override = System.getProperty(DIRECTORY_PROPERTY);
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim());
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", "");
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            if (appData != null && !appData.isBlank()) {
                return Path.of(appData).resolve("MCXZ");
            }
            return Path.of(home, "AppData", "Roaming", "MCXZ");
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return Path.of(home, "Library", "Application Support", "MCXZ");
        }
        String xdg = System.getenv("XDG_CONFIG_HOME");
        if (xdg != null && !xdg.isBlank()) {
            return Path.of(xdg).resolve("mcxz");
        }
        return Path.of(home, ".config", "mcxz");
    }

    /** The directory this configuration lives in. */
    public Path directory() {
        return directory;
    }

    /** The properties file, whether or not it exists yet. */
    public Path file() {
        return file;
    }

    private void load() {
        if (!Files.isRegularFile(file)) {
            // Not an error: first run, or the user deleted the file to reset.
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            values.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            // A corrupt properties file is worth reporting but must not stop the
            // application: every setting has a default.
            values.clear();
            loadError = new AppError(
                    ErrorType.LOCAL_IO_ERROR,
                    "error.configUnreadable",
                    java.util.List.of(),
                    e.getClass().getSimpleName() + ": " + e.getMessage(),
                    e);
        }
    }

    /**
     * Reads a setting.
     *
     * @return the stored value, or {@code fallback} when absent or blank
     */
    public String get(String key, String fallback) {
        String value = values.getProperty(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim();
    }

    /**
     * Reads an enum-valued setting, ignoring case.
     *
     * <p>An unrecognised value falls back rather than throwing: a settings file
     * edited by hand, or written by a newer version, must not break startup.
     */
    public <E extends Enum<E>> E getEnum(String key, Class<E> type, E fallback) {
        Objects.requireNonNull(type, "type");
        String raw = get(key, null);
        if (raw == null) {
            return fallback;
        }
        for (E candidate : type.getEnumConstants()) {
            if (candidate.name().equalsIgnoreCase(raw)) {
                return candidate;
            }
        }
        return fallback;
    }

    /** Reads a boolean setting, returning {@code fallback} when absent or unrecognised. */
    public boolean getBoolean(String key, boolean fallback) {
        String raw = get(key, null);
        if (raw == null) {
            return fallback;
        }
        if ("true".equalsIgnoreCase(raw)) {
            return true;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return false;
        }
        return fallback;
    }

    /** Reads an integer setting, returning {@code fallback} when absent or unparsable. */
    public int getInt(String key, int fallback) {
        String raw = get(key, null);
        if (raw == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Stores a setting. Passing {@code null} removes it. */
    public void set(String key, String value) {
        Objects.requireNonNull(key, "key");
        if (value == null) {
            values.remove(key);
        } else {
            values.setProperty(key, value);
        }
    }

    /** Stores an enum-valued setting by its name, or removes it when {@code null}. */
    public void setEnum(String key, Enum<?> value) {
        set(key, value == null ? null : value.name());
    }

    /**
     * Writes the settings to disk.
     *
     * <p>Uses a temporary file plus an atomic move, so an interrupted write leaves
     * the previous settings intact instead of a half-written file. A failure is
     * recorded in {@link #saveError()} rather than thrown: losing a saved
     * preference is never a reason to abort an install.
     *
     * @return {@code true} when the file was written
     */
    public boolean save() {
        saveError = null;
        Path temp = null;
        try {
            Files.createDirectories(directory);
            temp = directory.resolve(FILE_NAME + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                values.store(writer, "MCXZ settings");
            }
            StagingArea.commit(temp, file);
            temp = null;
            return true;
        } catch (IOException e) {
            saveError = new AppError(
                    ErrorType.LOCAL_IO_ERROR,
                    "error.configUnwritable",
                    java.util.List.of(),
                    file + ": " + e.getClass().getSimpleName() + ": " + e.getMessage(),
                    e);
            return false;
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // Nothing useful to do; the next save overwrites it.
                }
            }
        }
    }

    /** Why the file could not be read, when it existed but was unusable. */
    public Optional<AppError> loadError() {
        return Optional.ofNullable(loadError);
    }

    /** Why the last {@link #save()} failed, when it did. */
    public Optional<AppError> saveError() {
        return Optional.ofNullable(saveError);
    }
}
