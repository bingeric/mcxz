package io.github.mcxz.app.runtime;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.logging.AppLogger;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Runs a child Java process and captures its output.
 *
 * <p>Loader processors (jarsplitter, ForgeAutoRenamingTool, binarypatcher,
 * installertools) are ordinary programs that print to stdout. They have to be run
 * as separate processes rather than loaded in-process: they are not on our
 * classpath, some of them re-launch the JVM themselves, and a crash in one must
 * not take the GUI down with it.
 *
 * <h2>Why the exit code is not trusted</h2>
 *
 * <p>Forge's {@code installertools} catches option errors, prints help, and exits
 * {@code 0} anyway (confirmed against the 1.20.1 processor). A "successful" exit
 * therefore proves only that the process ended. Callers must verify the outputs
 * they expected; see {@code InstallVerifier}.
 */
public final class ProcessRunner {

    /** Output lines kept per process, so a chatty processor cannot exhaust memory. */
    private static final int MAX_CAPTURED_LINES = 400;

    /** A finished process. */
    public record Result(int exitCode, List<String> output, boolean timedOut, boolean cancelled) {
        public Result {
            output = List.copyOf(output);
        }

        public boolean started() {
            return exitCode >= 0 || timedOut || cancelled;
        }
    }

    private final AppLogger logger;

    public ProcessRunner(AppLogger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Runs a Java program in a child process.
     *
     * @param label a short name for logs, e.g. {@code "jarsplitter"}
     * @param javaExecutable the java binary
     * @param workingDirectory the child's working directory
     * @param classpathJars jars to put on {@code -cp}, in order
     * @param mainClass the main class read from the jar manifest
     * @param arguments program arguments, already expanded to absolute paths
     * @param timeoutSeconds how long to wait before giving up
     * @return the result, or {@code null} when the process could not be started
     */
    public Result runJava(
            String label,
            Path javaExecutable,
            Path workingDirectory,
            List<Path> classpathJars,
            String mainClass,
            List<String> arguments,
            long timeoutSeconds) {

        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(javaExecutable, "javaExecutable");
        Objects.requireNonNull(workingDirectory, "workingDirectory");
        Objects.requireNonNull(classpathJars, "classpathJars");
        Objects.requireNonNull(mainClass, "mainClass");
        Objects.requireNonNull(arguments, "arguments");

        StringBuilder classpath = new StringBuilder();
        for (Path jar : classpathJars) {
            if (classpath.length() > 0) {
                classpath.append(java.io.File.pathSeparatorChar);
            }
            classpath.append(jar.toAbsolutePath());
        }

        List<String> command = new ArrayList<>();
        command.add(javaExecutable.toAbsolutePath().toString());
        // -Xss is deliberately left alone: these processors are not deeply
        // recursive and imposing a stack size would mask a real problem.
        command.add("-cp");
        command.add(classpath.toString());
        command.add(mainClass);
        command.addAll(arguments);

        logger.debug("Running " + label + ": " + command.get(0) + " " + mainClass
                + " (" + arguments.size() + " arguments)");

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(workingDirectory.toAbsolutePath().toFile());
        // Merge stderr into stdout: processors write diagnostics to both and the
        // relative order is what makes a failure readable.
        builder.redirectErrorStream(true);

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            logger.error("Cannot start " + label + ": " + e.getClass().getSimpleName());
            return null;
        }

        Deque<String> captured = new ArrayDeque<>(MAX_CAPTURED_LINES);
        Thread reader = new Thread(() -> capture(process, captured, label), "mcxz-proc-" + label);
        reader.setDaemon(true);
        reader.start();

        boolean timedOut = false;
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                timedOut = true;
                process.destroy();
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            }
            reader.join(TimeUnit.SECONDS.toMillis(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return new Result(-1, snapshot(captured), false, true);
        }

        int exit = timedOut ? -1 : process.exitValue();
        if (timedOut) {
            logger.error(label + " did not finish within " + timeoutSeconds + " s; terminated");
        } else if (exit != 0) {
            logger.error(label + " exited with code " + exit);
        } else {
            logger.debug(label + " finished with exit code 0");
        }
        return new Result(exit, snapshot(captured), timedOut, false);
    }

    private static List<String> snapshot(Deque<String> sink) {
        synchronized (sink) {
            return List.copyOf(sink);
        }
    }

    private void capture(Process process, Deque<String> sink, String label) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                synchronized (sink) {
                    if (sink.size() >= MAX_CAPTURED_LINES) {
                        sink.pollFirst();
                    }
                    sink.addLast(line);
                }
                // Processors are chatty; only the tail matters for diagnosis.
                if (!line.isBlank()) {
                    logger.debug("[" + label + "] " + line);
                }
            }
        } catch (IOException e) {
            // The process died or the pipe closed; the exit code carries the
            // real outcome, so a lost tail is not itself an error.
            logger.debug("Interrupted while reading the output of " + label + ": " + e.getClass().getSimpleName());
        }
    }

    /**
     * Builds the error reported when a processor fails.
     *
     * <p>The tail of the output is included because the exit code alone is
     * useless to the user, and because these tools explain the problem in text.
     */
    public static AppError failure(String label, Result result) {
        Objects.requireNonNull(result, "result");
        StringBuilder detail = new StringBuilder();
        if (result.timedOut()) {
            detail.append("Timed out waiting. ");
        } else {
            detail.append("Exit code ").append(result.exitCode()).append(". ");
        }
        List<String> lines = result.output();
        int from = Math.max(0, lines.size() - 12);
        for (int i = from; i < lines.size(); i++) {
            detail.append('\n').append(lines.get(i));
        }
        return new AppError(
                ErrorType.LOADER_INSTALL_FAILED,
                result.timedOut() ? "err.runtime.processTimedOut" : "err.runtime.processFailed",
                List.<Object>of(label),
                detail.toString(),
                null);
    }
}
