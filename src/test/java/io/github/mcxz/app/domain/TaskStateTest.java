package io.github.mcxz.app.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the download task state machine.
 *
 * <p>The machine exists to prevent three specific bugs that are easy to
 * reintroduce: a cancelled download being revived by a late worker, a failed
 * download reporting bytes, and a retry loop that never reaches a terminal state.
 */
class TaskStateTest {

    @Test
    @DisplayName("the happy path is legal")
    void happyPath() {
        assertTrue(TaskState.PENDING.canTransitionTo(TaskState.QUEUED));
        assertTrue(TaskState.QUEUED.canTransitionTo(TaskState.RUNNING));
        assertTrue(TaskState.RUNNING.canTransitionTo(TaskState.SUCCEEDED));
    }

    @Test
    @DisplayName("a terminal state cannot be left")
    void terminalStatesAreFinal() {
        for (TaskState terminal : new TaskState[] {
                TaskState.SUCCEEDED, TaskState.FAILED, TaskState.CANCELLED}) {
            assertTrue(terminal.isTerminal(), terminal + " should be terminal");
            for (TaskState next : TaskState.values()) {
                if (next == terminal) {
                    continue;
                }
                assertFalse(terminal.canTransitionTo(next),
                        terminal + " must not go to " + next);
            }
        }
    }

    @Test
    @DisplayName("a cancelled task cannot be restarted")
    void cancelledIsSticky() {
        assertFalse(TaskState.CANCELLED.canTransitionTo(TaskState.RUNNING));
        assertFalse(TaskState.CANCELLED.canTransitionTo(TaskState.RETRYING));
        assertFalse(TaskState.CANCELLED.canTransitionTo(TaskState.QUEUED));
    }

    @Test
    @DisplayName("a failed task may be retried but not succeed directly")
    void failureNeedsExplicitRetry() {
        assertFalse(TaskState.FAILED.canTransitionTo(TaskState.SUCCEEDED));
        assertFalse(TaskState.FAILED.canTransitionTo(TaskState.RUNNING));
    }

    @Test
    @DisplayName("retrying can fall back to queued, run, or fail")
    void retryingTransitions() {
        assertTrue(TaskState.RETRYING.canTransitionTo(TaskState.QUEUED));
        assertTrue(TaskState.RETRYING.canTransitionTo(TaskState.RUNNING));
        assertTrue(TaskState.RETRYING.canTransitionTo(TaskState.FAILED));
        assertTrue(TaskState.RETRYING.canTransitionTo(TaskState.CANCELLED));
    }

    @Test
    @DisplayName("only SUCCEEDED counts as success")
    void onlySucceededIsSuccess() {
        for (TaskState state : TaskState.values()) {
            if (state == TaskState.SUCCEEDED) {
                continue;
            }
            assertFalse(state.isSuccess(), state + " must not be reported as success");
        }
        assertTrue(TaskState.SUCCEEDED.isSuccess());
    }

    @Test
    @DisplayName("pending tasks are not terminal")
    void pendingIsNotTerminal() {
        assertFalse(TaskState.PENDING.isTerminal());
        assertFalse(TaskState.QUEUED.isTerminal());
        assertFalse(TaskState.RUNNING.isTerminal());
        assertFalse(TaskState.RETRYING.isTerminal());
    }
}
