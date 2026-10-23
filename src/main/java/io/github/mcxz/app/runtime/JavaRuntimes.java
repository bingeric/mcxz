package io.github.mcxz.app.runtime;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.i18n.Messages;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Finds the Java executables this application can use.
 *
 * <h2>Two different Javas</h2>
 *
 * <p>There are two unrelated questions and conflating them causes bugs:
 *
 * <ul>
 *   <li><strong>Which Java runs the installers?</strong> Always the JVM that runs
 *       this application. Anyone with Java 21 to start a JavaFX app has a JVM
 *       capable of running the Forge/NeoForge processor jars, all of which are
 *       plain Java programs. Using the current runtime is deterministic; scanning
 *       {@code PATH} would pick up whatever the user happens to have first.
 *   <li><strong>Which Java will run the installed game?</strong> That is a
 *       property of the version being installed, not of us. It is reported to the
 *       user and checked against what is available, but never used to run our own
 *       code.
 * </ul>
 *
 * <p>The installers do need a real {@code java} executable on disk: they are
 * separate processes, so {@code java.home} has to be resolved to a path. That is
 * all this class is for.
 */
public final class JavaRuntimes {

    /** Executable name for the current platform. */
    private static final String JAVA_EXE =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                    ? "java.exe"
                    : "java";

    private JavaRuntimes() {
    }

    /**
     * The {@code java} executable of the JVM running this application.
     *
     * @throws IllegalStateException if it cannot be located, which means the JDK
     *     layout is not a normal one and every loader install would fail anyway
     */
    public static Path currentJavaExecutable() {
        return find()
                .orElseThrow(() -> new IllegalStateException(
                        "cannot locate the java executable of the running JVM"));
    }

    /** The {@code java} executable of the running JVM, if it exists. */
    public static Optional<Path> find() {
        String javaHome = System.getProperty("java.home");
        if (javaHome == null || javaHome.isBlank()) {
            return Optional.empty();
        }
        Path home = Path.of(javaHome);
        Path direct = home.resolve("bin").resolve(JAVA_EXE);
        if (Files.isRegularFile(direct)) {
            return Optional.of(direct);
        }
        // Some distributions (and macOS bundles) nest the real runtime one level
        // down under jre/.
        Path nested = home.resolve("jre").resolve("bin").resolve(JAVA_EXE);
        if (Files.isRegularFile(nested)) {
            return Optional.of(nested);
        }
        return Optional.empty();
    }

    /** The Java feature release of the running JVM, e.g. {@code 21}. */
    public static int currentFeatureRelease() {
        return Runtime.version().feature();
    }

    /**
     * Checks that this application can run loader installers at all.
     *
     * <p>Only a missing java executable is a hard error. A JVM older than the
     * installed game needs is a warning for the user, not a failure: the install
     * itself would still be correct and the game can be launched elsewhere.
     *
     * @param requiredJavaMajor the game's Java requirement, or 0 when unknown
     * @return an error when installers cannot run, otherwise empty
     */
    public static Optional<AppError> checkInstallerRuntime(int requiredJavaMajor) {
        if (find().isEmpty()) {
            return Optional.of(new AppError(
                    ErrorType.JAVA_RUNTIME_UNSUPPORTED,
                    "err.runtime.noJava",
                    "cannot locate the java executable of the running JVM",
                    null));
        }
        return Optional.empty();
    }

    /**
     * A warning note when the running JVM is older than the game needs.
     *
     * @return a warning note, or empty when there is nothing to warn about
     */
    public static Optional<Note> gameRuntimeWarning(int requiredJavaMajor) {
        Objects.requireNonNull(requiredJavaMajor, "requiredJavaMajor");
        int current = currentFeatureRelease();
        if (requiredJavaMajor > 0 && current < requiredJavaMajor) {
            return Optional.of(Note.of("note.runtime.javaTooOld", requiredJavaMajor, current));
        }
        return Optional.empty();
    }

    /**
     * Turns a failed process start into a domain error.
     *
     * @param what what was being started, e.g. {@code "jarsplitter"}
     */
    public static AppError spawnError(String what, IOException cause) {
        return new AppError(
                ErrorType.LOADER_INSTALL_FAILED,
                "err.runtime.spawn",
                List.<Object>of(what),
                cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                cause);
    }
}
