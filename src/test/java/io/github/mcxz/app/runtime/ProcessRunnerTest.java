package io.github.mcxz.app.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.logging.AppLogger;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProcessRunnerTest {

    @TempDir
    Path tempDir;

    /** Tiny helper main class invoked by ProcessRunner in a child JVM. */
    public static final class ChattyMain {
        public static void main(String[] args) {
            int count = Integer.parseInt(args[0]);
            for (int i = 1; i <= count; i++) {
                System.out.println("line-" + i);
            }
            System.exit(Integer.parseInt(args[1]));
        }
    }

    @Test
    @DisplayName("retains the last 400 lines of output so the failure tail is never truncated")
    void retainsTailOfOutputWhenExceedingBufferLimit() throws Exception {
        ProcessRunner runner = new ProcessRunner(AppLogger.noop());
        Path testClassesDir = Path.of(
                ChattyMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());

        ProcessRunner.Result result = runner.runJava(
                "chatty-test",
                JavaRuntimes.currentJavaExecutable(),
                tempDir,
                List.of(testClassesDir),
                ChattyMain.class.getName(),
                List.of("500", "2"),
                30);

        assertNotNull(result);
        assertEquals(2, result.exitCode());
        assertEquals(400, result.output().size());
        assertEquals("line-101", result.output().get(0));
        assertEquals("line-500", result.output().get(result.output().size() - 1));

        AppError error = ProcessRunner.failure("chatty-test", result);
        assertTrue(error.detail().contains("line-500"), error.detail());
        assertTrue(error.detail().contains("line-489"), error.detail());
    }
}
