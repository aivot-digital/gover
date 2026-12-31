package de.aivot.prosuna.backend.process.utils;

import jakarta.annotation.Nonnull;

import java.util.Map;

/**
 * Shared marker for notices on an outcome that the task itself cannot show, because it is unknown or arrived after the
 * task had ended. It is not an event type, because an older backend could not read the history with an unknown type.
 */
public final class ProcessHistoryExecutionNotices {
    public static final String DETAILS_KEY = "executionNotice";
    /**
     * For {@code ProcessNodeExecutionException.setHistoryDetails}, if it is unknown whether an external action took
     * place. The history then still shows the message after a restart.
     */
    public static final Map<String, Object> DETAILS = Map.of(DETAILS_KEY, true);

    private ProcessHistoryExecutionNotices() {
    }

    public static boolean isNotice(@Nonnull Map<String, Object> details) {
        return Boolean.TRUE.equals(details.get(DETAILS_KEY));
    }
}
