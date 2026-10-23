package io.github.mcxz.app.ui;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;
import javafx.application.Platform;

/**
 * Carries log lines from the worker threads to the log pane.
 *
 * <h2>Why a buffer is needed</h2>
 *
 * <p>The context is built before the window exists: the logger is a constructor
 * argument of nearly every layer, while the log pane is a child of the scene the
 * controller only produces later. Any line logged in between — the start-up banner,
 * a settings file that could not be read — would otherwise be dropped, and those are
 * exactly the lines a user pastes into a bug report.
 *
 * <p>Lines that arrive before {@link #attach} are held and then flushed in order, so
 * the pane and the file agree on what happened. The queue is bounded: a start-up that
 * goes wrong should not be able to grow it without limit before anyone can look.
 *
 * <h2>Why the dispatcher is injectable</h2>
 *
 * <p>{@link #accept} is called from download workers and processor readers, so it
 * cannot touch JavaFX state directly and has to hand work to the FX thread. That
 * handover is the only thing in this class that needs a toolkit, so it is taken as a
 * constructor argument: production passes {@code Platform::runLater}, the offline
 * tests pass an immediate executor and can therefore assert the ordering and buffering
 * behaviour without starting JavaFX.
 */
public final class LogStream implements Consumer<String> {

    /** Enough for a failed start-up; far less than the 40000 characters the pane keeps. */
    private static final int MAX_BUFFERED = 2000;

    private final Deque<String> pending = new ArrayDeque<>();
    private final Consumer<Runnable> dispatcher;
    private Consumer<String> delegate;

    /** Production constructor: delivers on the JavaFX application thread. */
    public LogStream() {
        this(Platform::runLater);
    }

    /** Test constructor: lets the caller choose how work reaches the FX thread. */
    LogStream(Consumer<Runnable> dispatcher) {
        this.dispatcher = dispatcher;
    }

    /**
     * Starts forwarding to a consumer that must be called on the JavaFX thread.
     *
     * @param target receives each line on the FX thread; a null target is ignored
     *     rather than treated as a successful handover
     */
    public void attach(Consumer<String> target) {
        if (target == null) {
            return;
        }
        Deque<String> backlog;
        synchronized (this) {
            this.delegate = target;
            if (pending.isEmpty()) {
                return;
            }
            backlog = new ArrayDeque<>(pending);
            pending.clear();
        }
        // Replay in the order the lines were produced, outside the lock: the
        // dispatcher may run the consumer inline.
        for (String line : backlog) {
            dispatcher.accept(() -> target.accept(line));
        }
    }

    @Override
    public void accept(String line) {
        if (line == null) {
            return;
        }
        Consumer<String> target;
        synchronized (this) {
            if (delegate == null) {
                if (pending.size() >= MAX_BUFFERED) {
                    pending.removeFirst();
                }
                pending.addLast(line);
                return;
            }
            target = delegate;
        }
        dispatcher.accept(() -> target.accept(line));
    }

    /** Lines still waiting for a pane. Used by the window probe and the tests. */
    public synchronized int bufferedCount() {
        return pending.size();
    }
}
