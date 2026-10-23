package io.github.mcxz.app.logging;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.Consumer;

/**
 * Appends log lines to a file, one file per run, rotating when a run gets long.
 *
 * <p>Kept separate from {@link RedactingLogger} on purpose: the logger formats and
 * redacts, this decides where bytes go. That split is what lets the tests assert log
 * output without touching the disk, and what lets the UI reuse the identical lines.
 *
 * <p>Every failure is swallowed. A full disk or a read-only profile must not abort an
 * install that is otherwise fine — the file is a diagnostic aid, not the operation.
 */
public final class LogFiles {

    /** Cap per file before it is rolled over to a numbered sibling. */
    public static final long MAX_BYTES = 4L * 1024 * 1024;

    /** The active file name inside the log directory. */
    public static final String FILE_NAME = "mcxz.log";

    private LogFiles() {
    }

    /**
     * Creates a sink that appends to {@code directory/mcxz.log}.
     *
     * <p>Returns a no-op sink rather than throwing when the directory cannot be
     * created: an unwritable profile directory is a reason to lose the log, not a
     * reason to refuse to start.
     *
     * @param directory where the log lives; created if missing
     */
    public static Consumer<String> sink(Path directory) {
        if (directory == null) {
            return line -> {
            };
        }
        Path file = directory.resolve(FILE_NAME);
        try {
            Files.createDirectories(directory);
        } catch (IOException | RuntimeException e) {
            return line -> {
            };
        }
        return new RotatingSink(directory, file);
    }

    /** The path a sink created by {@link #sink} writes to. */
    public static Path fileIn(Path directory) {
        return directory == null ? null : directory.resolve(FILE_NAME);
    }

    /**
     * Appends with rotation.
     *
     * <p>Rotation renames {@code mcxz.log} to {@code mcxz.1.log}, shifting the older
     * ones down, and keeps {@value #KEEP_ROTATED} generations. Renaming on a tick of
     * the size limit costs one {@code write} more than truncating would, but it keeps
     * the first lines of a run — the ones that say which version was asked for —
     * readable after a long install filled the file.
     */
    private static final class RotatingSink implements Consumer<String> {

        private static final int KEEP_ROTATED = 3;

        private final Path directory;
        private final Path file;
        private long written;

        RotatingSink(Path directory, Path file) {
            this.directory = directory;
            this.file = file;
            this.written = sizeOf(file);
        }

        @Override
        public void accept(String line) {
            if (line == null) {
                return;
            }
            byte[] bytes = (line + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
            synchronized (this) {
                try {
                    if (written + bytes.length > MAX_BYTES) {
                        rotate();
                    }
                    Files.write(file, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    written += bytes.length;
                } catch (IOException | RuntimeException ignored) {
                    // See the class comment: losing a line is not worth failing an install.
                }
            }
        }

        private void rotate() {
            try {
                for (int generation = KEEP_ROTATED; generation >= 1; generation--) {
                    Path older = directory.resolve("mcxz." + generation + ".log");
                    Path newer = generation == 1
                            ? file
                            : directory.resolve("mcxz." + (generation - 1) + ".log");
                    if (Files.exists(newer)) {
                        Files.move(newer, older,
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Rotation is best effort; a failure just means the file keeps growing.
            }
            written = 0;
        }

        private static long sizeOf(Path path) {
            try {
                return Files.exists(path) ? Files.size(path) : 0;
            } catch (IOException | RuntimeException e) {
                return 0;
            }
        }
    }
}
