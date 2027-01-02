package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.permissions.repositories.VUserSystemPermissionRepository;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.ProcessTaskExecutionTestSupport;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionResult;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest.DeadlineChange;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest.Strategy;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.*;
import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineConfiguration;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;

import java.time.*;
import java.util.*;

import static de.aivot.prosuna.backend.process.enums.ProcessInstanceIntervention.*;
import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessInstanceLifecycleServiceTest {
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final ProcessInstanceTaskRepository tasks = mock(ProcessInstanceTaskRepository.class);
    private final ProcessVersionRepository versions = mock(ProcessVersionRepository.class);
    private final ProcessNodeRepository nodes = mock(ProcessNodeRepository.class);
    private final ProcessInstanceHistoryEventRepository events = mock(ProcessInstanceHistoryEventRepository.class);
    private final ProcessWorkRequestRepository requests = mock(ProcessWorkRequestRepository.class);
    private final ProcessWorkRequestService work = mock(ProcessWorkRequestService.class);
    private final ProcessInstanceAttachmentService attachments = mock(ProcessInstanceAttachmentService.class);
    private final ProcessInterventionAttachmentService evidence = mock(ProcessInterventionAttachmentService.class);
    private final VUserSystemPermissionRepository system = mock(VUserSystemPermissionRepository.class);
    private final ProcessTaskDeadlineService deadlines = mock(ProcessTaskDeadlineService.class);
    private final ProcessTaskPaymentService payments = mock(ProcessTaskPaymentService.class);
    private final ScopedAuditService audit = mock(ScopedAuditService.class);
    private final UserEntity actor = new UserEntity().setId("actor");
    private final Instant now = Instant.parse("2026-03-28T11:00:00Z");
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(17L).setProcessId(1)
            .setInitialProcessVersion(2).setStatus(ProcessInstanceStatus.Running);
    private final ProcessVersionEntity version = new ProcessVersionEntity();
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(41L).setProcessInstanceId(17L)
            .setProcessNodeId(5).setStatus(ProcessTaskStatus.AwaitingCustomer);
    private ProcessInstanceLifecycleService service;

    @BeforeEach
    void setup() {
        var audits = mock(AuditService.class);
        when(audits.createScopedAuditService(any(), anyString())).thenReturn(audit);
        when(audit.create()).thenAnswer(invocation -> AuditLogPayload.create(audit));
        var permissions = new PermissionService(null, null, system, null, null, null, instances);
        service = new ProcessInstanceLifecycleService(ProcessTaskExecutionTestSupport.passthrough(), permissions, instances,
                tasks, versions, nodes, events, requests, work, attachments, evidence,
                new BusinessTime(ZoneId.of("Europe/Berlin"), Clock.fixed(now, ZoneOffset.UTC)), audits, deadlines, payments);
        when(instances.hasPermission("actor", 17L, PROCESS_INSTANCE_READ)).thenReturn(true);
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(List.of(task));
        when(versions.findById(ProcessVersionEntityId.of(1, 2))).thenReturn(Optional.of(version));
        when(events.save(any())).thenAnswer(invocation -> invocation.<ProcessInstanceEventEntity>getArgument(0).setId(83L));
        when(payments.review(anyList())).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(), List.of()));
        when(requests.findIdsByProcessInstanceId(17L)).thenReturn(List.of(23L));
    }

    private void grant(String permission) {
        when(instances.hasPermission("actor", 17L, permission)).thenReturn(true);
    }

    private void locked() {
        instance.setStatus(ProcessInstanceStatus.Locked);
        grant(PROCESS_INSTANCE_PAUSE_RESUME);
        when(events.findFirstByProcessInstanceIdAndEventTypeOrderByTimestampDescIdDesc(17L, ProcessInstanceEventType.InstanceLocked))
                .thenReturn(Optional.of(new ProcessInstanceEventEntity().setProcessInstanceId(17L).setId(79L).setTimestamp(now.minusSeconds(7200))));
    }

    private ProcessInstanceInterventionResult run(ProcessInstanceIntervention action, DeadlineChange... decisions) throws ResponseException {
        return service.intervene(17L, actor, new ProcessInstanceInterventionRequest(action, instance.getStatus(),
                instance.getStatus() == ProcessInstanceStatus.Locked ? 79L : null, List.of(), List.of(), "   Prüfung   ", List.of(decisions)), null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lockKeepsTaskAndPendingWorkAndRecordsTheTimeAndActor(boolean global) throws Exception {
        if (global) when(system.hasPermission("actor", PROCESS_INSTANCE_PAUSE_RESUME)).thenReturn(true);
        else grant(PROCESS_INSTANCE_PAUSE_RESUME);
        assertEquals(new ProcessInstanceInterventionResult(83L, ProcessInstanceStatus.Locked), run(InstanceLocked));
        assertEquals(ProcessInstanceStatus.Locked, instance.getStatus());
        verify(tasks).findAllByProcessInstanceId(17L);
        verifyNoMoreInteractions(tasks);
        verifyNoInteractions(requests, work);
        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals(ProcessInstanceEventType.InstanceLocked, event.getValue().getEventType());
        assertEquals(now, event.getValue().getTimestamp());
        assertEquals("actor", event.getValue().getTriggeringUserId());
        assertEquals("Vermerk: Prüfung", event.getValue().getMessage());
        assertTrue(event.getValue().getAudit() && event.getValue().getHistoryRelevant());
        assertEquals(true, event.getValue().getDetails().get("manualIntervention"));
        verify(audit).addRequiredAuditEntry(any());
    }

    @ParameterizedTest
    @EnumSource(ProcessInstanceIntervention.class)
    void grantForAnotherInstanceAndOtherActionsDoNotAuthorize(ProcessInstanceIntervention action) {
        when(instances.hasPermission(eq("actor"), eq(18L), any())).thenReturn(true);
        grant(action == InstanceTerminated ? PROCESS_INSTANCE_PAUSE_RESUME : PROCESS_INSTANCE_TERMINATE);
        if (action == InstanceUnlocked) instance.setStatus(ProcessInstanceStatus.Locked);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class, () -> run(action)).getStatus());
        verifyNoInteractions(tasks, events, work, audit, evidence);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Paused", "Created", "Aborted", "Completed"})
    void cannotInterveneDuringInitializationOrAfterAnEnd(ProcessInstanceStatus status) {
        grant(PROCESS_INSTANCE_PAUSE_RESUME);
        grant(PROCESS_INSTANCE_TERMINATE);
        instance.setStatus(status);
        for (var action : ProcessInstanceIntervention.values()) {
            assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> run(action)).getStatus());
        }
        verifyNoInteractions(events, work, audit);
    }

    @Test
    void scopedTerminationWithoutRetentionDoesNotScheduleDeletion() throws Exception {
        grant(PROCESS_INSTANCE_TERMINATE);
        run(InstanceTerminated);
        assertEquals(ProcessInstanceStatus.Aborted, instance.getStatus());
        assertNull(instance.getKeepUntil());
        verify(audit).addRequiredAuditEntry(any());
    }

    @Test
    void evenAValidActionGrantRequiresReadAccessToThisInstance() {
        grant(PROCESS_INSTANCE_TERMINATE);
        when(instances.hasPermission("actor", 17L, PROCESS_INSTANCE_READ)).thenReturn(false);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseException.class, () -> run(InstanceTerminated)).getStatus());
        verifyNoInteractions(tasks, events, work, audit, evidence);
    }

    @Test
    void rejectsBlankNotesAndStaleDialogs() {
        locked();
        for (var note : List.of("  ", "Begründung")) {
            var request = new ProcessInstanceInterventionRequest(InstanceUnlocked, ProcessInstanceStatus.Locked, 78L, List.of(), List.of(), note, List.of());
            assertEquals(note.isBlank() ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT,
                    assertThrows(ResponseException.class, () -> service.intervene(17L, actor, request, null)).getStatus());
        }
        verifyNoInteractions(work, audit);
    }

    @Test
    void unlockDoesNotReplayWorkIfAnExecutionFailureWasRecordedDuringTheLock() throws Exception {
        locked();
        when(events.existsByProcessInstanceIdAndEventTypeAndIdGreaterThan(17L, ProcessInstanceEventType.ExecutionFailedWhileLocked, 79L))
                .thenReturn(true);
        assertEquals(ProcessInstanceStatus.Failed, run(InstanceUnlocked).status());
        assertEquals(ProcessInstanceStatus.Failed, instance.getStatus());
        verifyNoInteractions(work);
    }

    @Test
    void unlockCanKeepExtendRecalculateAndSetDifferentDeadlinesWithoutRestartingTasks() throws Exception {
        locked();
        var original = now.plusSeconds(600);
        instance.setDeadline(original);
        task.setDeadline(original).setDeadlineKey("form").setDeadlineStrict(true);
        var paid = new ProcessInstanceTaskEntity().setId(42L).setProcessNodeId(5).setStatus(ProcessTaskStatus.AwaitingPayment)
                .setDeadline(original).setDeadlineKey("payment");
        var staff = new ProcessInstanceTaskEntity().setId(43L).setProcessNodeId(5).setStatus(ProcessTaskStatus.AwaitingStaff)
                .setDeadline(original);
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(List.of(task, paid, staff));
        when(nodes.findById(5)).thenReturn(Optional.of(new ProcessNodeEntity()
                .setDeadlines(Map.of("payment", new ProcessNodeDeadlineConfiguration(1, false)))));
        run(InstanceUnlocked, new DeadlineChange(null, original, Strategy.Keep, null, false),
                new DeadlineChange(41L, original, Strategy.Extend, null, false), new DeadlineChange(42L, original, Strategy.Recalculate, null, false),
                new DeadlineChange(43L, original, Strategy.Set, now.plusSeconds(90), false));
        assertEquals(original, instance.getDeadline());
        assertEquals(original.plusSeconds(7200), task.getDeadline());
        assertEquals(now.plus(Duration.ofHours(23)), paid.getDeadline());
        assertEquals(now.plusSeconds(90), staff.getDeadline());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        assertTrue(task.getDeadlineStrict());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        verify(work).redispatchAfterCommit(List.of(23L));
        verifyNoMoreInteractions(work);
    }

    @Test
    void missingDecisionsForeignTasksAndExpiredStrictDeadlineRequireCorrectionOrConfirmation() throws Exception {
        locked();
        task.setDeadline(now).setDeadlineStrict(true).setDeadlineKey("customer");
        assertThrows(ResponseException.class, () -> run(InstanceUnlocked));
        assertThrows(ResponseException.class, () -> run(InstanceUnlocked, new DeadlineChange(21L, now, Strategy.Extend, null, false)));
        assertThrows(ResponseException.class, () -> run(InstanceUnlocked, new DeadlineChange(41L, now, Strategy.Set, now, false)));
        assertThrows(ResponseException.class, () -> run(InstanceUnlocked, new DeadlineChange(41L, now, Strategy.Keep, null, false)));
        verifyNoInteractions(work, audit, deadlines);
        doAnswer(call -> {
            assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
            task.setStatus(ProcessTaskStatus.DeadlineExceeded);
            return null;
        }).when(deadlines).expireConfirmed(instance, task);
        run(InstanceUnlocked, new DeadlineChange(41L, now, Strategy.Keep, null, true));
        var order = inOrder(requests, deadlines, work);
        order.verify(requests).findIdsByProcessInstanceId(17L);
        order.verify(deadlines).expireConfirmed(instance, task);
        order.verify(work).redispatchAfterCommit(List.of(23L));
        assertEquals(ProcessTaskStatus.DeadlineExceeded, task.getStatus());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(now, task.getDeadline());
    }

    /** The payment request was sent while the dialog was open, so the task now waits for the payment with a new deadline. */
    @ParameterizedTest
    @EnumSource(Strategy.class)
    void rejectsADecisionOnTheDeadlineOfAnEarlierPhase(Strategy strategy) throws Exception {
        locked();
        var dispatch = now.plusSeconds(600);
        var payment = now.plusSeconds(86400);
        task.setStatus(ProcessTaskStatus.AwaitingPayment).setDeadline(payment).setDeadlineKey("payment").setDeadlineStrict(true);
        when(nodes.findById(5)).thenReturn(Optional.of(new ProcessNodeEntity()
                .setDeadlines(Map.of("payment", new ProcessNodeDeadlineConfiguration(1, true)))));
        var date = strategy == Strategy.Set ? now.plusSeconds(90) : null;

        for (var previous : Arrays.asList(dispatch, null)) {
            var error = assertThrows(ResponseException.class, () -> run(InstanceUnlocked,
                    new DeadlineChange(41L, previous, strategy, date, true)));
            assertEquals(HttpStatus.CONFLICT, error.getStatus());
        }
        assertEquals(payment, task.getDeadline());
        assertEquals(ProcessInstanceStatus.Locked, instance.getStatus());
        verifyNoInteractions(deadlines, requests, work, audit);

        run(InstanceUnlocked, new DeadlineChange(41L, payment, strategy, date, true));
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
    }

    /** The dialog showed no deadline, or one that the next phase of the task no longer has. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsDecisionsIfADeadlineWasAddedOrRemovedMeanwhile(boolean removed) {
        locked();
        task.setDeadline(removed ? null : now.plusSeconds(600));
        var decisions = removed ? new DeadlineChange[]{new DeadlineChange(41L, now, Strategy.Keep, null, false)} : new DeadlineChange[0];

        var error = assertThrows(ResponseException.class, () -> run(InstanceUnlocked, decisions));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals("Die Fristen haben sich geändert. Aktualisieren Sie den Vorgang und prüfen Sie die Angaben erneut.", error.getMessage());
        assertEquals(ProcessInstanceStatus.Locked, instance.getStatus());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Locked", "Running", "Failed"})
    void terminationEndsOnlyOpenTasksAndDiscardsWork(ProcessInstanceStatus status) throws Exception {
        if (status == ProcessInstanceStatus.Locked) locked();
        instance.setStatus(status).setStatusOverride("Manuelle Prüfung");
        when(system.hasPermission("actor", PROCESS_INSTANCE_TERMINATE)).thenReturn(true);
        var previous = new ProcessInstanceTaskEntity().setId(5L).setStatus(ProcessTaskStatus.Completed);
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(List.of(task, previous));
        version.setRetentionTimeUnit(ProcessRetentionTimeUnit.Years).setRetentionTimeValue(1);
        run(InstanceTerminated);
        assertNull(instance.getStatusOverride());
        assertEquals(ProcessInstanceStatus.Aborted, instance.getStatus());
        assertEquals(now, instance.getFinished());
        assertNotNull(instance.getKeepUntil());
        assertEquals(ProcessTaskStatus.Completed, previous.getStatus());
        assertEquals(ProcessTaskStatus.Aborted, task.getStatus());
        assertEquals(now, task.getFinished());
        verify(attachments).deleteRemovedUploadsOfTask(task, "actor");
        verify(requests).deleteAllByIdInBatch(List.of(23L));
        verifyNoInteractions(work);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceIntervention.class, names = {"InstanceLocked", "InstanceTerminated"})
    void aFullLockCycleInvalidatesRunningDialogs(ProcessInstanceIntervention action) throws Exception {
        grant(PROCESS_INSTANCE_TERMINATE);
        grant(PROCESS_INSTANCE_PAUSE_RESUME);
        when(events.findFirstByProcessInstanceIdAndEventTypeOrderByTimestampDescIdDesc(17L, ProcessInstanceEventType.InstanceLocked))
                .thenReturn(Optional.of(new ProcessInstanceEventEntity().setId(81L)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> run(action)).getStatus());
        verifyNoInteractions(work, tasks, audit, evidence);

        service.intervene(17L, actor, new ProcessInstanceInterventionRequest(action, ProcessInstanceStatus.Running,
                81L, List.of(), List.of(), "Erneut geprüft", List.of()), null);
        verify(audit).addRequiredAuditEntry(any());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Executing", "AwaitingPayment", "Failed", "Restarted", "DeadlineExceeded"})
    void requiresFreshPaymentConfirmationAndRecordsTheRefundWarning(ProcessTaskStatus status) throws Exception {
        locked();
        grant(PROCESS_INSTANCE_TERMINATE);
        task.setStatus(status);
        when(payments.review(List.of(task))).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(41L, payment()), List.of()));

        var conflict = assertThrows(ResponseException.class, () -> run(InstanceTerminated));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
        assertEquals(Map.of("reason", "payments_changed", "paidTaskIds", List.of(41L), "pendingPaymentTaskIds", List.of()), conflict.getDetails());
        assertEquals(ProcessInstanceStatus.Locked, instance.getStatus());
        verifyNoInteractions(requests, audit);
        verify(events, never()).save(any());

        service.intervene(17L, actor, new ProcessInstanceInterventionRequest(InstanceTerminated,
                ProcessInstanceStatus.Locked, 79L, List.of(41L), List.of(), "Geprüft", List.of()), null);
        var recorded = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events, times(2)).save(recorded.capture());
        var warning = recorded.getAllValues().getFirst();
        assertTrue(warning.getHistoryRelevant());
        assertEquals(ProcessInstanceEventType.PaymentReviewRequired, warning.getEventType());
        assertEquals("Die Zahlung mit der Request-ID „request-1“ wurde bereits bestätigt. Prüfen Sie, ob eine Erstattung erforderlich ist.", warning.getMessage());
        assertEquals("tx-1", warning.getDetails().get("transactionKey"));
        assertEquals(41L, warning.getProcessInstanceTaskId());
        assertEquals(ProcessInstanceStatus.Aborted, instance.getStatus());
        verify(audit).addRequiredAuditEntry(any());
    }

    private static PaymentTransactionEntity payment() {
        var request = new XBezahldienstePaymentRequest();
        request.setRequestId("request-1");
        return new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(request);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceIntervention.class, names = {"InstanceLocked", "InstanceTerminated"})
    void requiresFreshDecisionIfPaymentWasRequestedWhileDialogWasOpen(ProcessInstanceIntervention action) throws Exception {
        grant(action == InstanceTerminated ? PROCESS_INSTANCE_TERMINATE : PROCESS_INSTANCE_PAUSE_RESUME);
        task.setStatus(ProcessTaskStatus.AwaitingPayment);
        when(payments.review(List.of(task))).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(), List.of(41L)));
        var stale = new ProcessInstanceInterventionRequest(action, ProcessInstanceStatus.Running,
                null, List.of(), List.of(40L), "Prüfung", List.of());
        var files = new MultipartFile[]{mock(MultipartFile.class)};
        var conflict = assertThrows(ResponseException.class, () -> service.intervene(17L, actor, stale, files));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
        assertEquals(Map.of("reason", "payments_changed", "paidTaskIds", List.of(), "pendingPaymentTaskIds", List.of(41L)),
                conflict.getDetails());
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        assertEquals(ProcessTaskStatus.AwaitingPayment, task.getStatus());
        verifyNoInteractions(requests, audit, evidence);
        verify(events, never()).save(any());

        var reviewed = new ProcessInstanceInterventionRequest(action, ProcessInstanceStatus.Running,
                null, List.of(), List.of(41L), "Prüfung", List.of());
        assertEquals(action == InstanceTerminated ? ProcessInstanceStatus.Aborted : ProcessInstanceStatus.Locked,
                service.intervene(17L, actor, reviewed, files).status());
        verify(evidence).store(eq(17L), eq("actor"), anyString(), eq(files), anyMap());
        verify(audit).addRequiredAuditEntry(any());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Executing", "AwaitingPayment", "AwaitingStaff", "InProgress"})
    void paymentArrivingBeforeUnlockRequiresAnotherDecisionOnTheExpiredPaymentDeadline(ProcessTaskStatus status) throws Exception {
        locked();
        task.setStatus(status).setDeadline(now).setDeadlineKey("payment").setDeadlineStrict(true);
        when(payments.review(List.of(task))).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(41L, payment()), List.of()));

        var error = assertThrows(ResponseException.class, () -> run(InstanceUnlocked,
                new DeadlineChange(41L, now, Strategy.Keep, null, true)));
        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals(Map.of("reason", "payments_changed", "paidTaskIds", List.of(41L), "pendingPaymentTaskIds", List.of()), error.getDetails());
        assertEquals(ProcessInstanceStatus.Locked, instance.getStatus());
        verifyNoInteractions(deadlines, requests, work, audit);

        service.intervene(17L, actor, new ProcessInstanceInterventionRequest(InstanceUnlocked, ProcessInstanceStatus.Locked, 79L,
                List.of(41L), List.of(), "Geprüft", List.of(new DeadlineChange(41L, now, Strategy.Keep, null, true))), null);
        assertEquals(ProcessInstanceStatus.Running, instance.getStatus());
        verify(deadlines).expireConfirmed(instance, task);
    }
}
