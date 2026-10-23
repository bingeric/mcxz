package io.github.mcxz.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for the buffering log relay.
 *
 * <p>The dispatcher is injected as an immediate executor, so no JavaFX toolkit is
 * needed: what is exercised here is exactly the logic that decides whether a line is
 * kept, lost or reordered.
 */
class LogStreamTest {

    private final List<String> delivered = new ArrayList<>();

    private LogStream stream() {
        return new LogStream(Runnable::run);
    }

    @Test
    void buffersUntilAPaneAttaches() {
        LogStream stream = stream();

        stream.accept("before the window exists");

        assertEquals(1, stream.bufferedCount());
        assertTrue(delivered.isEmpty(), "nothing can be delivered before attach");
    }

    @Test
    void replaysTheBacklogInOrderOnAttach() {
        LogStream stream = stream();
        stream.accept("a");
        stream.accept("b");
        stream.accept("c");

        stream.attach(delivered::add);

        assertEquals(List.of("a", "b", "c"), delivered);
        assertEquals(0, stream.bufferedCount(), "the backlog must not be replayed twice");
    }

    @Test
    void deliversDirectlyAfterAttach() {
        LogStream stream = stream();
        stream.attach(delivered::add);

        stream.accept("after attach");

        assertEquals(List.of("after attach"), delivered);
        assertEquals(0, stream.bufferedCount());
    }

    @Test
    void ignoresNullLines() {
        LogStream stream = stream();

        stream.accept(null);

        assertEquals(0, stream.bufferedCount());
        assertTrue(delivered.isEmpty());
    }

    @Test
    void attachingANullPaneIsIgnoredRatherThanClearingTheBuffer() {
        LogStream stream = stream();
        stream.accept("kept");

        stream.attach(null);

        assertEquals(1, stream.bufferedCount(),
                "a missing pane must not be treated as a successful handover");
    }

    @Test
    void theBufferIsBoundedSoAFailingStartUpCannotGrowWithoutLimit() {
        LogStream stream = stream();

        for (int i = 0; i < 5000; i++) {
            stream.accept("line " + i);
        }

        assertTrue(stream.bufferedCount() <= 2000, "buffered " + stream.bufferedCount());
        assertTrue(stream.bufferedCount() > 0);
    }

    @Test
    void theBoundKeepsTheNewestLinesNotTheOldest() {
        LogStream stream = stream();
        for (int i = 0; i < 5000; i++) {
            stream.accept("line " + i);
        }

        stream.attach(delivered::add);

        // The start-up banner is the first line a bug report needs, but once the
        // buffer overflows the most recent lines are the ones that explain the failure.
        assertEquals("line 4999", delivered.get(delivered.size() - 1));
    }
}
