package de.aivot.prosuna.backend.process.exceptions;

import jakarta.annotation.Nonnull;

/** Rejects a task action with a user-facing message while leaving the assignment in place. */
public class ProcessNodeExecutionExceptionTaskConflict extends ProcessNodeExecutionException {
    public ProcessNodeExecutionExceptionTaskConflict(@Nonnull String message, @Nonnull String historyMessage) {
        super(message);
        setHistoryMessage(historyMessage);
    }
}
