package de.aivot.prosuna.backend.process.exceptions;

import jakarta.annotation.Nonnull;

/** The current attempt cannot proceed with its prepared inputs. Staff can start a new attempt. */
public class ProcessNodeExecutionExceptionTaskInvalidated extends ProcessNodeExecutionException {
    public ProcessNodeExecutionExceptionTaskInvalidated(@Nonnull String message, @Nonnull String historyMessage) {
        super(message);
        setHistoryMessage(historyMessage);
    }
}
