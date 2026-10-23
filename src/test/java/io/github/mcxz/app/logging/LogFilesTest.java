package io.github.mcxz.app.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for the file sink: it must never be the reason an install fails. */
class LogFilesTest {

    private static List<String> read(Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.UTF_8);
    }

    @Test
    void writesEachLineOnItsOwnRow(@TempDir Path directory) throws IOException {
        Consumer<String> sink = LogFiles.sink(directory);

        sink.accept("first line");
        sink.accept("second line");

        assertEquals(List.of("first line", "second line"), read(LogFiles.fileIn(directory)));
    }

    @Test
    void appendsToAnExistingFileInsteadOfTruncating(@TempDir Path directory)
            throws IOException {
        Consumer<String> sink = LogFiles.sink(directory);
        sink.accept("from this run");

        // A second "run" in the same directory must not wipe the first one's lines.
        Consumer<String> second = LogFiles.sink(directory);
        second.accept("from the next run");

        List<String> lines = read(LogFiles.fileIn(directory));
        assertTrue(lines.contains("from this run"), lines.toString());
        assertTrue(lines.contains("from the next run"), lines.toString());
    }

    @Test
    void createsAMissingDirectory(@TempDir Path directory) {
        Path nested = directory.resolve("a").resolve("b");

        Consumer<String> sink = LogFiles.sink(nested);
        sink.accept("line");

        assertTrue(Files.exists(LogFiles.fileIn(nested)));
    }

    @Test
    void aBrokenDirectoryYieldsAQuietSinkInsteadOfThrowing(@TempDir Path directory)
            throws IOException {
        // A regular file where the log directory should be: creating the directory
        // fails, and the sink must degrade to a no-op rather than abort start-up.
        Path occupied = directory.resolve("logs");
        Files.writeString(occupied, "not a directory");

        Consumer<String> sink = LogFiles.sink(occupied);

        assertNotNull(sink);
        sink.accept("this must not throw");
    }

    @Test
    void aNullLineIsIgnored(@TempDir Path directory) throws IOException {
        Consumer<String> sink = LogFiles.sink(directory);

        sink.accept(null);

        assertTrue(Files.notExists(LogFiles.fileIn(directory)) || read(LogFiles.fileIn(directory))
                .isEmpty());
    }

    @Test
    void rotatesWhenTheFileWouldExceedTheCap(@TempDir Path directory) throws IOException {
        Consumer<String> sink = LogFiles.sink(directory);

        // Lines of roughly 1 KB, so a few thousand of them cross the 4 MB cap.
        String padding = "x".repeat(1000);
        int lines = (int) (LogFiles.MAX_BYTES / 500);
        for (int i = 0; i < lines; i++) {
            sink.accept("line " + i + " " + padding);
        }

        // The active file must still be under the cap and its predecessor kept.
        assertTrue(Files.size(LogFiles.fileIn(directory)) <= LogFiles.MAX_BYTES);
        assertTrue(Files.exists(directory.resolve("mcxz.1.log")),
                "the first generation must be rotated out");
        // Rotation keeps the newest lines in the active file, not the oldest.
        List<String> newest = read(LogFiles.fileIn(directory));
        assertTrue(newest.get(newest.size() - 1).startsWith("line " + (lines - 1) + " "),
                newest.get(newest.size() - 1));
    }

    @Test
    void keepsAtMostThreeGenerations(@TempDir Path directory) throws IOException {
        Consumer<String> sink = LogFiles.sink(directory);

        // Enough data to force more than three rollovers.
        String padding = "y".repeat(1000);
        int lines = (int) (LogFiles.MAX_BYTES / 200);
        for (int i = 0; i < lines; i++) {
            sink.accept("line " + i + " " + padding);
        }

        assertTrue(Files.exists(directory.resolve("mcxz.1.log")));
        assertTrue(Files.exists(directory.resolve("mcxz.3.log")));
        assertTrue(Files.notExists(directory.resolve("mcxz.4.log")),
                "only three rotated generations are kept, so a long install cannot fill the disk");
    }

    @Test
    void fileInIsNullSafe() {
        assertEquals(null, LogFiles.fileIn(null));
    }
}
