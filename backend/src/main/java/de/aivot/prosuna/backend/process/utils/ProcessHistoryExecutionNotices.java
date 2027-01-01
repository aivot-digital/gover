package de.aivot.prosuna.backend.process.utils;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import jakarta.annotation.Nonnull;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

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

    /**
     * Keeps the reason of a failure that followed an external action and adds the advice to check the action before a
     * repetition. A failure that already gives such advice stays unchanged.
     */
    @Nonnull
    public static ProcessNodeExecutionException withAdvice(@Nonnull ProcessNodeExecutionException exception, @Nonnull String advice) {
        if (isNotice(exception.getHistoryDetails())) return exception;
        var details = new HashMap<>(exception.getHistoryDetails());
        details.putAll(DETAILS);
        return exception
                .setHistoryMessage(Objects.requireNonNullElse(exception.getHistoryMessage(), exception.getMessage()) + " " + advice)
                .setHistoryDetails(details);
    }

    public static boolean isNotice(@Nonnull Map<String, Object> details) {
        return Boolean.TRUE.equals(details.get(DETAILS_KEY));
    }

    /**
     * Reports a failed staff event. Staff can repeat the event, so a notice has to reach them before that and not only
     * through the history.
     */
    @Nonnull
    public static ResponseException toStaffResponse(@Nonnull Exception failure) {
        if (failure instanceof ProcessNodeExecutionException notice && isNotice(notice.getHistoryDetails())) {
            return ResponseException.conflictWithDetails(
                    Objects.requireNonNullElse(notice.getHistoryMessage(), notice.getMessage()),
                    Map.of("reason", "check_before_repetition")
            );
        }
        return ResponseException.internalServerError(failure);
    }
}
