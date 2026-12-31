package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionResult;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest.DeadlineChange;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest.Strategy;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.*;
import de.aivot.prosuna.backend.process.models.ProcessRetentionTime;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryInterventions;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;

@Service
public class ProcessInstanceLifecycleService {
    private final ProcessTaskExecutionService execution;
    private final PermissionService permissions;
    private final ProcessInstanceRepository instances;
    private final ProcessInstanceTaskRepository tasks;
    private final ProcessVersionRepository versions;
    private final ProcessNodeRepository nodes;
    private final ProcessInstanceHistoryEventRepository events;
    private final ProcessWorkRequestRepository requests;
    private final ProcessWorkRequestService work;
    private final ProcessInstanceAttachmentService attachments;
    private final ProcessInterventionAttachmentService evidence;
    private final ProcessTaskDeadlineService deadlines;
    private final ProcessTaskPaymentService payments;
    private final BusinessTime time;
    private final ScopedAuditService audit;

    public ProcessInstanceLifecycleService(@Nonnull ProcessTaskExecutionService execution, @Nonnull PermissionService permissions,
                                           @Nonnull ProcessInstanceRepository instances, @Nonnull ProcessInstanceTaskRepository tasks,
                                           @Nonnull ProcessVersionRepository versions, @Nonnull ProcessNodeRepository nodes,
                                           @Nonnull ProcessInstanceHistoryEventRepository events, @Nonnull ProcessWorkRequestRepository requests,
                                           @Nonnull ProcessWorkRequestService work, @Nonnull ProcessInstanceAttachmentService attachments,
                                           @Nonnull ProcessInterventionAttachmentService evidence, @Nonnull BusinessTime time,
                                           @Nonnull AuditService audit, @Nonnull ProcessTaskDeadlineService deadlines,
                                           @Nonnull ProcessTaskPaymentService payments) {
        this.deadlines = deadlines;
        this.payments = payments;
        this.execution = execution;
        this.permissions = permissions;
        this.instances = instances;
        this.tasks = tasks;
        this.versions = versions;
        this.nodes = nodes;
        this.events = events;
        this.requests = requests;
        this.work = work;
        this.attachments = attachments;
        this.evidence = evidence;
        this.time = time;
        this.audit = audit.createScopedAuditService(ProcessInstanceLifecycleService.class, "Vorgänge");
    }

    @Nonnull
    public ProcessInstanceInterventionResult intervene(@Nonnull Long id, @Nonnull UserEntity actor,
                                                       @Nonnull ProcessInstanceInterventionRequest request,
                                                       @Nullable MultipartFile[] files) throws ResponseException {
        var action = request.intervention();
        if (action == null || request.deadlines() == null || request.paidTaskIds() == null || request.pendingPaymentTaskIds() == null) {
            throw ResponseException.badRequest();
        }
        if (request.note() == null || request.note().isBlank() || request.note().length() > 4087) {
            throw ResponseException.badRequest("Geben Sie einen Vermerk mit höchstens 4087 Zeichen ein.");
        }
        return Objects.requireNonNull(execution.inInstance(id, () -> {
            permissions.requireProcessInstancePermission(actor.getId(), id, PROCESS_INSTANCE_READ);
            permissions.requireProcessInstancePermission(actor.getId(), id,
                    action == ProcessInstanceIntervention.InstanceTerminated ? PROCESS_INSTANCE_TERMINATE : PROCESS_INSTANCE_PAUSE_RESUME);
            var instance = instances.findById(id).orElseThrow(ResponseException::notFound);
            var previous = instance.getStatus();
            boolean allowed = switch (action) {
                case InstanceLocked -> previous == ProcessInstanceStatus.Running;
                case InstanceUnlocked -> previous == ProcessInstanceStatus.Locked;
                case InstanceTerminated -> previous == ProcessInstanceStatus.Running || previous == ProcessInstanceStatus.Locked
                        || previous == ProcessInstanceStatus.Failed;
            };
            if (!allowed || previous != request.expectedStatus()) throw changed();
            var lock = previous == ProcessInstanceStatus.Locked ? currentLock(id) : null;
            // The status alone cannot detect a lock and unlock while a dialog stayed open.
            if (!Objects.equals(request.lastLockEventId(), lock == null ? lastLockEventId(id) : lock.getId())) throw changed();
            if (action != ProcessInstanceIntervention.InstanceUnlocked && !request.deadlines().isEmpty()) {
                throw ResponseException.badRequest("Fristen können nur beim Entsperren geändert werden.");
            }

            // Reject stale decisions before writing evidence to external storage. The instance lock
            // prevents a payment confirmation or a new payment request until this action commits.
            var allTasks = tasks.findAllByProcessInstanceId(id);
            Map<Long, PaymentTransactionEntity> paid = action == ProcessInstanceIntervention.InstanceUnlocked
                    ? Map.of() : checkedPayments(allTasks, request);
            var details = new LinkedHashMap<>(ProcessHistoryInterventions.details());
            details.put("previousStatus", previous);
            if (lock != null) details.put("lockEventId", lock.getId());
            if (files != null && files.length > 0) {
                var prefix = switch (action) {
                    case InstanceLocked -> "Nachweise zur Sperrung";
                    case InstanceUnlocked -> "Nachweise zur Entsperrung";
                    case InstanceTerminated -> "Nachweise zur manuellen Beendigung";
                };
                evidence.store(id, actor.getId(), prefix + time.zonedNow().format(DateTimeFormatter.ofPattern(" 'vom' dd.MM.yyyy, HH:mm 'Uhr'")),
                        files, details);
            }

            // Evaluate deadlines after uploads, under the same row lock as the workers and HTTP submissions.
            var now = time.now();
            var title = switch (action) {
                case InstanceLocked -> {
                    instance.setStatus(ProcessInstanceStatus.Locked);
                    yield "Vorgang gesperrt";
                }
                case InstanceUnlocked -> {
                    unlock(instance, Objects.requireNonNull(lock), allTasks, request, now, details);
                    yield "Vorgang entsperrt";
                }
                case InstanceTerminated -> {
                    terminate(instance, actor, allTasks, paid, now, details);
                    yield "Vorgang manuell beendet";
                }
            };
            instances.save(instance.setUpdated(now));
            details.put("status", instance.getStatus());
            // The lock event is also the source of the lock time. Persistence must succeed with the state change.
            var event = events.save(new ProcessInstanceEventEntity().setProcessInstanceId(id).setEventType(action.eventType())
                    .setLevel(ProcessNodeExecutionLogLevel.Info).setAudit(true).setHistoryRelevant(true)
                    .setTitle(title).setMessage("Vermerk: " + request.note().strip()).setDetails(details)
                    .setTimestamp(now).setTriggeringUserId(actor.getId()));
            audit.create().withUser(actor).withAuditAction(AuditAction.Update, ProcessInstanceEntity.class, id,
                            "id", Map.of("id", id, "eventId", event.getId()))
                    .withDiff(Map.of("status", previous), Map.of("status", instance.getStatus()))
                    .withMessage("%s (Vorgangs-ID %s).", title, id).logRequired();
            return new ProcessInstanceInterventionResult(event.getId(), instance.getStatus());
        }));
    }

    @Nonnull
    private static ResponseException changed() {
        return ResponseException.conflict("Der Vorgangsstatus hat sich geändert. Aktualisieren Sie den Vorgang und prüfen Sie die Angaben erneut.");
    }

    /** A running call may finish during the lock and thereby add, replace or remove the deadline of its task. */
    @Nonnull
    private static ResponseException deadlinesChanged() {
        return ResponseException.conflict("Die Fristen haben sich geändert. Aktualisieren Sie den Vorgang und prüfen Sie die Angaben erneut.");
    }

    @Nonnull
    ProcessInstanceEventEntity currentLock(@Nonnull Long id) throws ResponseException {
        return events.findFirstByProcessInstanceIdAndEventTypeOrderByTimestampDescIdDesc(id, ProcessInstanceEventType.InstanceLocked)
                .orElseThrow(ProcessInstanceLifecycleService::changed);
    }

    @Nullable
    Long lastLockEventId(@Nonnull Long id) {
        return events.findFirstByProcessInstanceIdAndEventTypeOrderByTimestampDescIdDesc(id, ProcessInstanceEventType.InstanceLocked)
                .map(ProcessInstanceEventEntity::getId).orElse(null);
    }

    boolean failedWhileLocked(@Nonnull ProcessInstanceEventEntity lock) {
        return events.existsByProcessInstanceIdAndEventTypeAndIdGreaterThan(
                lock.getProcessInstanceId(), ProcessInstanceEventType.ExecutionFailedWhileLocked, lock.getId());
    }

    @Nonnull
    ProcessVersionEntity version(@Nonnull ProcessInstanceEntity instance) throws ResponseException {
        return versions.findById(ProcessVersionEntityId.of(instance.getProcessId(), instance.getInitialProcessVersion()))
                .orElseThrow(() -> ResponseException.conflict("Die Prozessversion des Vorgangs konnte nicht ermittelt werden."));
    }

    private void terminate(@Nonnull ProcessInstanceEntity instance, @Nonnull UserEntity actor,
                           @Nonnull List<ProcessInstanceTaskEntity> allTasks, @Nonnull Map<Long, PaymentTransactionEntity> paid,
                           @Nonnull Instant now, @Nonnull Map<String, Object> details) throws ResponseException {
        var version = version(instance);
        var value = version.getRetentionTimeValue();
        var unit = version.getRetentionTimeUnit();
        if ((value == null) != (unit == null)) {
            throw ResponseException.conflict("Die Aufbewahrungsfrist der Prozessversion ist unvollständig.");
        }
        var keepUntil = value == null ? null : ProcessRetentionTime.calculate(now, value, unit);
        for (var entry : paid.entrySet()) {
            events.save(new ProcessInstanceEventEntity().setProcessInstanceId(instance.getId()).setProcessInstanceTaskId(entry.getKey())
                    .setEventType(ProcessInstanceEventType.PaymentReviewRequired)
                    .setLevel(ProcessNodeExecutionLogLevel.Warn).setHistoryRelevant(true).setTimestamp(now)
                    .setTriggeringUserId(actor.getId()).setTitle("Bestätigte Zahlung bei manueller Beendigung")
                    .setMessage("Die Zahlung mit der Request-ID „%s“ wurde bereits bestätigt. Prüfen Sie, ob eine Erstattung erforderlich ist."
                            .formatted(entry.getValue().getPaymentRequest().getRequestId()))
                    .setDetails(Map.of("transactionKey", entry.getValue().getKey())));
        }
        instance.setStatus(ProcessInstanceStatus.Aborted).setStatusOverride(null).setFinished(now).setKeepUntil(keepUntil);
        var ended = new ArrayList<Long>();
        for (var task : allTasks) {
            if (task.getStatus().isTerminal()) continue;
            ended.add(task.getId());
            tasks.save(task.setStatus(ProcessTaskStatus.Aborted).setStatusOverride(null).setUpdated(now).setFinished(now));
            attachments.deleteRemovedUploadsOfTask(task, actor.getId());
        }
        requests.deleteAllByIdInBatch(requests.findIdsByProcessInstanceId(instance.getId()));
        details.put("abortedTaskIds", ended);
        details.put("keepUntil", keepUntil);
    }

    @Nonnull
    private Map<Long, PaymentTransactionEntity> checkedPayments(@Nonnull List<ProcessInstanceTaskEntity> allTasks,
                                               @Nonnull ProcessInstanceInterventionRequest request) throws ResponseException {
        var review = payments.review(allTasks);
        var paid = review.paid();
        var pending = review.pendingTaskIds();
        // Locking only needs to warn about payments that can still complete at the provider.
        if ((request.intervention() != ProcessInstanceIntervention.InstanceLocked
                && !paid.keySet().equals(new HashSet<>(request.paidTaskIds())))
                || !new HashSet<>(pending).equals(new HashSet<>(request.pendingPaymentTaskIds()))) {
            throw ResponseException.conflictWithDetails("Der Zahlungsstatus hat sich geändert. Prüfen Sie die Angaben erneut.",
                    Map.of("reason", "payments_changed", "paidTaskIds", List.copyOf(paid.keySet()), "pendingPaymentTaskIds", pending));
        }
        return paid;
    }

    private void unlock(@Nonnull ProcessInstanceEntity instance, @Nonnull ProcessInstanceEventEntity lock,
                        @Nonnull List<ProcessInstanceTaskEntity> allTasks,
                        @Nonnull ProcessInstanceInterventionRequest request, @Nonnull Instant now,
                        @Nonnull Map<String, Object> details) throws ResponseException {
        var byTask = new HashMap<Long, DeadlineChange>();
        for (var decision : request.deadlines()) {
            if (decision == null || decision.strategy() == null || byTask.put(decision.taskId(), decision) != null) {
                throw ResponseException.badRequest("Wählen Sie für jede Frist genau eine Option aus.");
            }
        }
        var duration = Duration.between(lock.getTimestamp(), now);
        var changes = new ArrayList<Map<String, Object>>();
        var expired = new ArrayList<ProcessInstanceTaskEntity>();
        if (instance.getDeadline() != null) {
            instance.setDeadline(resolve(byTask.remove(null), instance.getDeadline(), false,
                    version(instance).getInstanceDeadlineDays(), duration, now, changes));
        }
        for (var task : allTasks) {
            if (task.getStatus().isTerminal() || task.getDeadline() == null) continue;
            var days = nodes.findById(task.getProcessNodeId()).map(node -> deadlineDays(node, task)).orElse(null);
            var deadline = resolve(byTask.remove(task.getId()), task.getDeadline(), task.getDeadlineStrict(), days,
                    duration, now, changes);
            tasks.save(task.setDeadline(deadline).setUpdated(now));
            if (task.getDeadlineStrict() && !deadline.isAfter(now)) expired.add(task);
        }
        if (!byTask.isEmpty()) throw deadlinesChanged();
        if (expired.stream().anyMatch(task -> task.getStatus() == ProcessTaskStatus.AwaitingPayment
                || task.getStatus() == ProcessTaskStatus.Executing)) {
            checkedPayments(allTasks, request);
        }
        details.put("lockedAt", lock.getTimestamp());
        details.put("lockDuration", duration.toString());
        details.put("deadlines", changes);
        // Resolve confirmed expiries before releasing the instance lock. New transitions publish
        // their own signals, so only redispatch requests that were held before expiry.
        var heldRequests = requests.findIdsByProcessInstanceId(instance.getId());
        instance.setStatus(ProcessInstanceStatus.Running);
        for (var task : expired) {
            deadlines.expireConfirmed(instance, task);
        }
        // An execution rollback can be reported after the manual lock won the race for the instance row.
        // Leave the failed request for an explicit restart, as we would without the intervening lock.
        if (failedWhileLocked(lock)) {
            instance.setStatus(ProcessInstanceStatus.Failed);
            return;
        }
        if (instance.getStatus() == ProcessInstanceStatus.Running) {
            work.redispatchAfterCommit(heldRequests);
        }
    }

    @Nullable
    static Integer deadlineDays(@Nonnull ProcessNodeEntity node, @Nonnull ProcessInstanceTaskEntity task) {
        if (task.getDeadlineKey() == null) return null;
        var setting = node.getDeadlines().get(task.getDeadlineKey());
        return setting == null ? null : setting.days();
    }

    @Nonnull
    private Instant resolve(@Nullable DeadlineChange decision, @Nonnull Instant previous, boolean strict, @Nullable Integer days,
                            @Nonnull Duration duration, @Nonnull Instant now, @Nonnull List<Map<String, Object>> changes)
            throws ResponseException {
        if (decision == null || !previous.equals(decision.previous())) throw deadlinesChanged();
        var result = switch (decision.strategy()) {
            case Keep -> previous;
            case Extend -> previous.plus(duration);
            case Recalculate -> {
                if (days == null) throw ResponseException.conflict("Für diese Frist ist keine Dauer hinterlegt.");
                yield now.atZone(time.zoneId()).plusDays(days).toInstant();
            }
            case Set -> {
                if (decision.date() == null || !decision.date().isAfter(now)) {
                    throw ResponseException.badRequest("Legen Sie einen Fristzeitpunkt in der Zukunft fest.");
                }
                yield decision.date();
            }
        };
        if (strict && !result.isAfter(now) && !decision.confirmExpiry()) {
            throw ResponseException.conflict("Bestätigen Sie die automatische Beendigung der Aufgabe oder passen Sie die Frist an.");
        }
        var change = new LinkedHashMap<String, Object>();
        change.put("taskId", decision.taskId());
        change.put("strategy", decision.strategy());
        change.put("previous", previous);
        change.put("deadline", result);
        if (strict && !result.isAfter(now)) change.put("expiryConfirmed", true);
        changes.add(change);
        return result;
    }
}
