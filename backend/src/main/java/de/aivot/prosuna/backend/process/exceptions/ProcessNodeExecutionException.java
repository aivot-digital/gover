package de.aivot.prosuna.backend.process.exceptions;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

public abstract class ProcessNodeExecutionException extends Exception {
    private boolean alreadyLogged = false;
    @Nullable
    private String historyMessage = null;

    public ProcessNodeExecutionException(@Nonnull String message) {
        super(message);
    }

    public ProcessNodeExecutionException(@Nonnull Throwable cause, @Nonnull String message) {
        super(message, cause);
    }

    public ProcessNodeExecutionException(@Nonnull Throwable cause) {
        super(cause);
    }

    public ProcessNodeExecutionException(@Nonnull String format, @Nonnull Object... args) {
        super(String.format(format, args));
    }

    public ProcessNodeExecutionException(@Nonnull Throwable cause, @Nonnull String format, @Nonnull Object... args) {
        super(String.format(format, args), cause);
    }

    public boolean isAlreadyLogged() {
        return alreadyLogged;
    }

    public ProcessNodeExecutionException setAlreadyLogged(boolean alreadyLogged) {
        this.alreadyLogged = alreadyLogged;
        return this;
    }

    /**
     * The message the process history shows instead of {@link #getMessage()}. Set it when the history needs details
     * such as names or email addresses: the exception message reaches the application log and Sentry.
     */
    @Nullable
    public String getHistoryMessage() {
        return historyMessage;
    }

    public ProcessNodeExecutionException setHistoryMessage(@Nullable String historyMessage) {
        this.historyMessage = historyMessage;
        return this;
    }
}
