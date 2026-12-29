package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Serializes execution with expiry before providers, uploads or communications can have side effects. */
@Service
public class ProcessTaskExecutionService {
    public static final String TASK_DEADLINE_EXCEEDED_REASON = "task_deadline_exceeded";

    private final ProcessInstanceRepository instances;
    private final ProcessInstanceTaskRepository tasks;
    private final ProcessTaskDeadlineService deadlines;
    private final TransactionTemplate transaction;

    public ProcessTaskExecutionService(@Nonnull ProcessInstanceRepository instances, @Nonnull ProcessInstanceTaskRepository tasks,
                                        @Nonnull ProcessTaskDeadlineService deadlines, @Nonnull PlatformTransactionManager transactionManager) {
        this.instances = instances;
        this.tasks = tasks;
        this.deadlines = deadlines;
        this.transaction = new TransactionTemplate(transactionManager);
        // Callers recheck state after waiting for the instance lock. Under REPEATABLE READ, their snapshot would
        // predate the previous lock holder's commit, so they would miss its changes, e.g. an already created task.
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Nullable
    public <T> T inInstance(@Nonnull Long instanceId, @Nonnull Operation<T> operation) throws ResponseException {
        try {
            return transaction.execute(status -> {
                try {
                    instances.lockAccessById(instanceId).orElseThrow(ResponseException::notFound);
                    return operation.run();
                } catch (ResponseException exception) {
                    throw new OperationFailure(exception);
                }
            });
        } catch (OperationFailure failure) {
            throw failure.response;
        }
    }

    @Nullable
    public <T> T execute(@Nonnull Long instanceId, @Nonnull Long taskId, @Nonnull Authorization authorization,
                         @Nonnull Operation<T> operation) throws ResponseException {
        return valueOrThrow(inspectAndExecute(instanceId, taskId, true, authorization, operation));
    }

    /**
     * Runs an operation that changes an open task without processing it, such as a reassignment. Paused tasks and open
     * tasks of instances that are not running, e.g. failed ones, cannot be processed, but still block deleting their
     * assignee's account. Deadlines only expire while the instance is running, so overdue tasks can be open as well.
     */
    @Nullable
    public <T> T executeOnOpenTask(@Nonnull Long instanceId, @Nonnull Long taskId, @Nonnull Authorization authorization,
                                   @Nonnull Operation<T> operation) throws ResponseException {
        return valueOrThrow(inspectAndExecute(instanceId, taskId, false, authorization, operation));
    }

    @Nullable
    private static <T> T valueOrThrow(@Nonnull Outcome<T> outcome) throws ResponseException {
        // Throw only after committing expiry, so a rejected late HTTP request cannot undo the transition.
        if (outcome.failure != null) throw outcome.failure;
        return outcome.value;
    }

    /** Returns whether the operation ran; it is skipped when the task has expired or cannot be processed now. */
    public boolean executeBackground(@Nonnull Long instanceId, @Nonnull Long taskId,
                                     @Nonnull Operation<Void> operation) throws ResponseException {
        return inspectAndExecute(instanceId, taskId, true, () -> {}, operation).failure == null;
    }

    /** Records a failed attempt after the action rolled back, provided the same assignment is still active. */
    public void failInvalidatedTask(@Nonnull ProcessInstanceTaskEntity invalidatedTask,
                                    @Nonnull ProcessNodeExecutionLogger logger,
                                    @Nonnull ProcessNodeExecutionExceptionTaskInvalidated failure) {
        var instanceId = invalidatedTask.getProcessInstanceId();
        var taskId = invalidatedTask.getId();
        try {
            executeBackground(instanceId, taskId, () -> {
                var task = tasks.findById(taskId).orElseThrow(ResponseException::notFound);
                // A concurrent hand-off or staff action may have advanced the assignment after the rollback.
                if (task.getStatus() != invalidatedTask.getStatus()
                        || !Objects.equals(task.getAccessKey(), invalidatedTask.getAccessKey())
                        || !Objects.equals(task.getAssignedCustomerIdentityId(), invalidatedTask.getAssignedCustomerIdentityId())
                        || !Objects.equals(task.getAssignedUserId(), invalidatedTask.getAssignedUserId())
                        || !Objects.equals(task.getUpdated(), invalidatedTask.getUpdated())) {
                    return null;
                }

                var instance = instances.findById(instanceId).orElseThrow(ResponseException::notFound);
                var finished = Instant.now();
                tasks.save(task.setStatus(ProcessTaskStatus.Failed).setFinished(finished).setUpdated(finished));
                instances.save(instance.setStatus(ProcessInstanceStatus.Failed).setUpdated(finished));
                logger.logf(ProcessNodeExecutionLogLevel.Error, false, true, true, null, null, null,
                        "Aufgabe fehlgeschlagen", Map.of(), "%s", failure.getHistoryMessage());
                return null;
            });
        } catch (ResponseException exception) {
            if (exception.getStatus() != HttpStatus.NOT_FOUND) {
                throw new IllegalStateException("Could not record the invalidated task", exception);
            }
        }
    }

    @Nonnull
    private <T> Outcome<T> inspectAndExecute(@Nonnull Long instanceId, @Nonnull Long taskId, boolean processing,
                                             @Nonnull Authorization authorization, @Nonnull Operation<T> operation) throws ResponseException {
        return inInstance(instanceId, () -> {
            var instance = instances.findById(instanceId).orElseThrow(ResponseException::notFound);
            var task = tasks.findById(taskId).orElseThrow(ResponseException::notFound);
            if (!instanceId.equals(task.getProcessInstanceId())) throw ResponseException.notFound();
            authorization.run();
            if (instance.getStatus() == ProcessInstanceStatus.Locked || instance.getStatus() == ProcessInstanceStatus.Aborted) {
                return new Outcome<>(null, instanceBlocked(instance.getStatus()));
            }
            deadlines.expireIfDue(instance, task);
            if (task.getStatus() == ProcessTaskStatus.DeadlineExceeded) {
                return new Outcome<>(null, ResponseException.conflictWithDetails(
                        "Die Bearbeitungsfrist dieser Aufgabe ist abgelaufen. Eine Bearbeitung ist nicht mehr möglich.",
                        Map.of("reason", TASK_DEADLINE_EXCEEDED_REASON)));
            }
            // Automatic executions have no assignee yet and only accept their own outcome, so nothing may change them.
            if (task.getStatus().isTerminal() || task.getStatus() == ProcessTaskStatus.Executing
                    || processing && (instance.getStatus() != ProcessInstanceStatus.Running
                    || task.getStatus() == ProcessTaskStatus.Paused)) {
                return new Outcome<>(null, ResponseException.conflict("Diese Aufgabe kann derzeit nicht bearbeitet werden."));
            }
            return new Outcome<>(operation.run(), null);
        });
    }

    @Nonnull
    public static ResponseException instanceBlocked(@Nonnull ProcessInstanceStatus status) {
        return ResponseException.conflictWithDetails(status == ProcessInstanceStatus.Locked
                ? "Der Vorgang ist vorübergehend gesperrt." : "Der Vorgang wurde manuell beendet.",
                Map.of("reason", "instance_blocked"));
    }

    public static boolean isInstanceBlocked(@Nonnull ResponseException exception) {
        return exception.getDetails() instanceof Map<?, ?> details && "instance_blocked".equals(details.get("reason"));
    }

    /** Whether a request was rejected because a hard deadline has ended the task. */
    public static boolean isTaskDeadlineExceeded(@Nonnull ResponseException exception) {
        return exception.getDetails() instanceof Map<?, ?> details
                && TASK_DEADLINE_EXCEEDED_REASON.equals(details.get("reason"));
    }

    @FunctionalInterface
    public interface Operation<T> { @Nullable T run() throws ResponseException; }
    @FunctionalInterface
    public interface Authorization { void run() throws ResponseException; }
    private record Outcome<T>(@Nullable T value, @Nullable ResponseException failure) {}
    private static final class OperationFailure extends RuntimeException {
        private final ResponseException response;
        private OperationFailure(ResponseException response) { super(response); this.response = response; }
    }
}
