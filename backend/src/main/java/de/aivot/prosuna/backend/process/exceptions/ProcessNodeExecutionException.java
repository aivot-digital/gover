package de.aivot.prosuna.backend.process.exceptions;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Map;

public abstract class ProcessNodeExecutionException extends Exception {
    private boolean alreadyLogged = false;
    @Nullable
    private String historyMessage = null;
    @Nonnull
    private Map<String, Object> historyDetails = Map.of();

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
     * such as names or email addresses. The exception message is written to the application log.
     * Sentry strips exception messages before sending events.
     */
    @Nullable
    public String getHistoryMessage() {
        return historyMessage;
    }

    public ProcessNodeExecutionException setHistoryMessage(@Nullable String historyMessage) {
        this.historyMessage = historyMessage;
        return this;
    }

    @Nonnull
    public Map<String, Object> getHistoryDetails() {
        return historyDetails;
    }

    /** Adds diagnostic fields to the stored event without including them in the exception message. */
    @Nonnull
    public ProcessNodeExecutionException setHistoryDetails(@Nonnull Map<String, Object> historyDetails) {
        this.historyDetails = Map.copyOf(historyDetails);
        return this;
    }
}
