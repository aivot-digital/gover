package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceEventType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryLabels;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ProcessNodeExecutionLogger {
    private static final Logger logger = LoggerFactory.getLogger(ProcessNodeExecutionLogger.class);
    public static final String REPRESENTED_USER_ID_DETAIL = "representedUserId";

    @Nonnull
    private final Long processInstanceId;
    @Nullable
    private final Long processInstanceTaskId;
    @Nullable
    private final String userId;
    @Nullable
    private final String identityId;
    @Nullable
    private final String representedUserId;

    @Nonnull
    private final ProcessInstanceHistoryEventRepository repository;

    public ProcessNodeExecutionLogger(@Nonnull Long processInstanceId,
                                      @Nullable Long processInstanceTaskId,
                                      @Nullable String userId,
                                      @Nullable String identityId,
                                      @Nonnull ProcessInstanceHistoryEventRepository repository) {
        this(processInstanceId, processInstanceTaskId, userId, identityId, null, repository);
    }

    /**
     * @param representedUserId The assignee of the task when the user acts as their active deputy. Every event of
     *                          this logger records it, so the history keeps it after the deputy period.
     */
    public ProcessNodeExecutionLogger(@Nonnull Long processInstanceId,
                                      @Nullable Long processInstanceTaskId,
                                      @Nullable String userId,
                                      @Nullable String identityId,
                                      @Nullable String representedUserId,
                                      @Nonnull ProcessInstanceHistoryEventRepository repository) {
        this.processInstanceId = processInstanceId;
        this.processInstanceTaskId = processInstanceTaskId;
        this.userId = userId;
        this.identityId = identityId;
        this.representedUserId = representedUserId;
        this.repository = repository;
    }

    public ProcessNodeExecutionLogger withTaskId(Long taskId) {
        return new ProcessNodeExecutionLogger(
                processInstanceId,
                taskId,
                userId,
                identityId,
                representedUserId,
                repository
        );
    }

    public void logf(@Nonnull ProcessNodeExecutionLogLevel level,
                     @Nonnull Boolean isTechnical,
                     @Nonnull Boolean isAuditable,
                     @Nonnull String title,
                     @Nonnull String format,
                     @Nullable Object... args) {
        logf(level, isTechnical, isAuditable, title, Map.of(), format, args);
    }

    public void logf(@Nonnull ProcessNodeExecutionLogLevel level,
                     @Nonnull Boolean isTechnical,
                     @Nonnull Boolean isAuditable,
                     @Nonnull String title,
                     @Nonnull Map<String, Object> details,
                     @Nonnull String format,
                     @Nullable Object... args) {
        logf(level, isTechnical, isAuditable, false, null, null, null, title, details, format, args);
    }

    public void logf(@Nonnull ProcessNodeExecutionLogLevel level,
                     @Nonnull Boolean isTechnical,
                     @Nonnull Boolean isAuditable,
                     @Nonnull Boolean isHistoryRelevant,
                     @Nullable String concernedUserId,
                     @Nullable String concernedIdentityId,
                     @Nullable String concernedIdentityTitle,
                     @Nonnull String title,
                     @Nonnull Map<String, Object> details,
                     @Nonnull String format,
                     @Nullable Object... args) {
        String message = String.format(format, args);
        var eventDetails = new HashMap<>(details);
        if (identityId != null) {
            eventDetails.put("identityId", identityId);
        }
        saveEvent(level,
                isTechnical,
                isAuditable,
                isHistoryRelevant,
                title,
                message,
                eventDetails,
                Instant.now(),
                concernedUserId,
                concernedIdentityId,
                concernedIdentityTitle);
    }

    /** A terminated instance has no worker left to report this payment. Persist the notice with the confirmation. */
    public void recordPaymentAfterTermination(@Nonnull ProcessInstanceTaskEntity task, @Nonnull PaymentTransactionEntity transaction) {
        // The notification can be late, so whoever ended the instance may already have reviewed this payment.
        if (repository.findAllByProcessInstanceIdAndEventType(processInstanceId, ProcessInstanceEventType.PaymentReviewRequired).stream()
                .anyMatch(event -> transaction.getKey().equals(event.getDetails().get("transactionKey")))) return;
        repository.save(new ProcessInstanceEventEntity().setProcessInstanceId(processInstanceId)
                .setProcessInstanceTaskId(processInstanceTaskId).setEventType(ProcessInstanceEventType.PaymentReviewRequired)
                .setLevel(ProcessNodeExecutionLogLevel.Warn).setAudit(true).setHistoryRelevant(true)
                .setConcernedUserId(task.getAssignedUserId()).setConcernedIdentityId(task.getAssignedCustomerIdentityId())
                .setConcernedIdentityTitle(task.getAssignedCustomerIdentityId())
                .setTitle("Zahlung für beendete Aufgabe eingegangen")
                .setMessage(("Die Zahlung mit der Request-ID „%s“ wurde nach der manuellen Beendigung des Vorgangs bestätigt. " +
                        "Der Vorgang bleibt beendet. Prüfen Sie, ob eine Erstattung erforderlich ist.").formatted(transaction.getPaymentRequest().getRequestId()))
                .setDetails(Map.of("transactionKey", transaction.getKey(), "taskStatus", task.getStatus().name()))
                .setTimestamp(Instant.now()));
    }

    /**
     * This event must commit together with the task failure to prevent an automatic retry on unlock. The latest error of
     * a task is shown as its reason, so for a task this is only a warning: its actual failure is recorded separately.
     */
    public void recordFailureWhileLocked() {
        repository.save(new ProcessInstanceEventEntity().setProcessInstanceId(processInstanceId)
                .setProcessInstanceTaskId(processInstanceTaskId).setEventType(ProcessInstanceEventType.ExecutionFailedWhileLocked)
                .setLevel(processInstanceTaskId == null ? ProcessNodeExecutionLogLevel.Error : ProcessNodeExecutionLogLevel.Warn).setAudit(true).setHistoryRelevant(true)
                .setTitle("Verarbeitungsschritt fehlgeschlagen")
                .setMessage("Ein vor der Sperre begonnener Verarbeitungsschritt ist fehlgeschlagen. " +
                        "Nach dem Entsperren muss der Vorgang manuell neu gestartet werden.")
                .setDetails(Map.of()).setTimestamp(Instant.now()));
    }

    /** Whether this task already has an event with this title, e.g. from a commit that was not acknowledged. */
    public boolean hasLogged(@Nonnull String title) {
        return countLogged(title) > 0;
    }

    public long countLogged(@Nonnull String title) {
        return repository.countByProcessInstanceTaskIdAndTitle(processInstanceTaskId, title);
    }

    /** The last event of this task so far, to find out with {@link #eventsAfter} what has happened since. */
    @Nullable
    public Long latestEventId() {
        return repository.findFirstByProcessInstanceTaskIdOrderByIdDesc(processInstanceTaskId)
                .map(ProcessInstanceEventEntity::getId)
                .orElse(null);
    }

    /** The events of this task with one of these titles that were recorded after the given one. */
    @Nonnull
    public List<ProcessInstanceEventEntity> eventsAfter(@Nullable Long eventId, @Nonnull Collection<String> titles) {
        return eventId == null ? List.of()
                : repository.findAllByProcessInstanceTaskIdAndIdGreaterThanAndTitleIn(processInstanceTaskId, eventId, titles);
    }

    public void logException(@Nonnull ProcessNodeExecutionException exception) {
        if (exception.isAlreadyLogged()) {
            return;
        }

        exception.setAlreadyLogged(true);
        logExceptionInternal(exception);
    }

    public void logException(@Nonnull Exception exception) {
        if (exception instanceof ProcessNodeExecutionException processNodeExecutionException) {
            logException(processNodeExecutionException);
            return;
        }

        logExceptionInternal(exception);
    }

    /**
     * The latest error of a task is shown as its reason, and a notification can still fail after the task has. For a
     * task this is therefore only a warning.
     */
    public void logNotificationFailure(@Nonnull ProcessNodeExecutionException exception) {
        logExceptionInternal(exception, processInstanceTaskId == null ? ProcessNodeExecutionLogLevel.Error : ProcessNodeExecutionLogLevel.Warn,
                true, "E-Mail-Benachrichtigung nicht versendet");
    }

    private void logExceptionInternal(@Nonnull Exception exception) {
        logExceptionInternal(exception, ProcessNodeExecutionLogLevel.Error, false, "Prozessausführungsfehler");
    }

    private void logExceptionInternal(@Nonnull Exception exception, @Nonnull ProcessNodeExecutionLogLevel level,
                                      boolean isHistoryRelevant, @Nonnull String title) {
        logger
                .atError()
                .setMessage(exception.getMessage())
                .setCause(exception)
                .log();

        saveExceptionEvent(exception, level, isHistoryRelevant, title);
    }

    private void saveExceptionEvent(@Nonnull Exception exception, @Nonnull ProcessNodeExecutionLogLevel level,
                                    boolean isHistoryRelevant, @Nonnull String title) {
        var message = exception.getMessage();
        var details = new HashMap<String, Object>();
        if (exception instanceof ProcessNodeExecutionException processException) {
            details.putAll(processException.getHistoryDetails());
            if (processException.getHistoryMessage() != null) {
                message = processException.getHistoryMessage();
            }
        }
        details.put("exceptionType", exception.getClass().getName());
        details.put("message", message == null ? "N/A" : message);
        if (identityId != null) {
            details.put("identityId", identityId);
        }
        if (exception.getCause() != null) {
            details.put("causeType", exception.getCause().getClass().getName());
            details.put("causeMessage", exception.getCause().getMessage());
        }

        saveEvent(
                level,
                true,
                true,
                isHistoryRelevant,
                title,
                message == null ? exception.getClass().getSimpleName() : message,
                details,
                Instant.now(),
                null,
                null,
                null
        );
    }

    /**
     * @deprecated Use {@link #saveEvent(ProcessNodeExecutionLogLevel, Boolean, Boolean, Boolean, String, String, Map, Instant, String, String, String)}
     * to specify history relevance, timestamp, and concerned users or identities.
     */
    @Deprecated
    private void saveEvent(@Nonnull ProcessNodeExecutionLogLevel level,
                           @Nonnull Boolean isTechnical,
                           @Nonnull Boolean isAuditable,
                           @Nonnull String title,
                           @Nonnull String message,
                           @Nonnull Map<String, Object> details) {
        saveEvent(level, isTechnical, isAuditable, false, title, message, details, Instant.now(), null, null, null);
    }

    /**
     * Uses the logger's process, task, and triggering user context. Details are copied without
     * identity enrichment; concerned identities are independent of the triggering identity.
     * Persistence failures are logged without interrupting the calling operation.
     */
    public void saveEvent(@Nonnull ProcessNodeExecutionLogLevel level,
                          @Nonnull Boolean isTechnical,
                          @Nonnull Boolean isAuditable,
                          @Nonnull Boolean isHistoryRelevant,
                          @Nonnull String title,
                          @Nonnull String message,
                          @Nonnull Map<String, Object> details,
                          @Nonnull Instant timestamp,
                          @Nullable String concernedUserId,
                          @Nullable String concernedIdentityId,
                          @Nullable String concernedIdentityTitle) {
        var eventDetails = new LinkedHashMap<>(details);
        if (representedUserId != null) {
            eventDetails.put(REPRESENTED_USER_ID_DETAIL, representedUserId);
        }
        try {
            repository.save(new ProcessInstanceEventEntity(
                    null,
                    processInstanceId,
                    processInstanceTaskId,
                    level,
                    isTechnical,
                    isAuditable,
                    isHistoryRelevant,
                    title,
                    message,
                    eventDetails,
                    timestamp,
                    userId,
                    concernedUserId,
                    concernedIdentityId,
                    // The database only accepts the ID and the title together, but not every identity has a title.
                    concernedIdentityId == null ? null : ProcessHistoryLabels.nameOrId(concernedIdentityId, concernedIdentityTitle)
            ));
        } catch (Exception e) {
            logger
                    .atError()
                    .setMessage("Failed to persist process execution event")
                    .setCause(e)
                    .addKeyValue("processInstanceId", processInstanceId)
                    .addKeyValue("processInstanceTaskId", processInstanceTaskId)
                    .log();
        }
    }
}
