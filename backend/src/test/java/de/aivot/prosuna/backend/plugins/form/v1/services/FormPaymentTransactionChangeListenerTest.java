package de.aivot.prosuna.backend.plugins.form.v1.services;

import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceEventType;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FormPaymentTransactionChangeListenerTest {
    private final ProcessInstanceTaskRepository repository = mock(ProcessInstanceTaskRepository.class);
    private final ProcessWorkRequestService workRequests = mock(ProcessWorkRequestService.class);
    private final ProcessInstanceHistoryEventRepository events = mock(ProcessInstanceHistoryEventRepository.class);
    private final ProcessNodeExecutionLoggerFactory loggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final FormPaymentTransactionChangeListener listener =
            new FormPaymentTransactionChangeListener(repository, workRequests, loggerFactory, instances);

    @Test
    void onChange_RequestsResumingMatchingTasks() throws Exception {
        whenTasksAre(task(ProcessTaskStatus.AwaitingPayment));

        listener.onChange(transaction(XBezahldienstStatus.PAYED));

        verify(workRequests).enqueueResume(99L, 456L);
        verifyNoInteractions(events);
    }

    @Test
    void onChange_RequestsResumingATaskEndedByItsDeadlineToRecordTheLateNotification() throws Exception {
        whenTasksAre(task(ProcessTaskStatus.DeadlineExceeded));

        listener.onChange(transaction(XBezahldienstStatus.CANCELED));

        verify(workRequests).enqueueResume(99L, 456L);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Failed", "Restarted", "Aborted"})
    void onChange_RecordsAPaymentThatCompletesAfterTheTaskEnded(ProcessTaskStatus status) throws Exception {
        whenTasksAre(task(status).setAssignedUserId("staff").setAssignedCustomerIdentityId("applicant"));
        when(loggerFactory.create(99L, 456L, null, null)).thenReturn(new ProcessNodeExecutionLogger(99L, 456L, null, null, events));

        listener.onChange(transaction(XBezahldienstStatus.PAYED));

        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals("Zahlung für beendete Aufgabe eingegangen", event.getValue().getTitle());
        assertEquals(ProcessNodeExecutionLogLevel.Warn, event.getValue().getLevel());
        assertTrue(event.getValue().getHistoryRelevant());
        assertEquals("staff", event.getValue().getConcernedUserId());
        assertEquals("applicant", event.getValue().getConcernedIdentityId());
        assertEquals("applicant", event.getValue().getConcernedIdentityTitle());
        assertTrue(event.getValue().getMessage().contains("mit der Request-ID „request-1“"), event.getValue().getMessage());
        assertFalse(event.getValue().getMessage().contains("tx-1"));
        assertEquals("tx-1", event.getValue().getDetails().get("transactionKey"));
        // Aborted tasks have their own type of event, which the history shows as a payment warning.
        assertEquals(status != ProcessTaskStatus.Aborted, ProcessHistoryExecutionNotices.isNotice(event.getValue().getDetails()));
        assertEquals(status.name(), event.getValue().getDetails().get("taskStatus"));
        if (status == ProcessTaskStatus.Restarted) {
            assertTrue(event.getValue().getMessage().contains("noch keine eigene Zahlung angefordert, übernimmt er die frühere"));
            // A later attempt takes over this payment, even if it has been refunded.
            assertTrue(event.getValue().getMessage().contains("Erstatten Sie die frühere erst, wenn die neue bestätigt ist"));
            assertFalse(event.getValue().getMessage().contains("nicht mehr verarbeitet"));
        }
        verifyNoInteractions(workRequests);
    }

    @Test
    void onChange_DoesNotRecordPaymentsThatDidNotComplete() throws Exception {
        whenTasksAre(task(ProcessTaskStatus.Restarted));

        listener.onChange(transaction(XBezahldienstStatus.CANCELED));

        verifyNoInteractions(loggerFactory, events);
    }

    /** A notification is repeated later if it failed, so staff can have rerun the task and ended the instance meanwhile. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onChange_RecordsNothingIfAnotherAttemptHasAlreadyUsedThePayment(boolean terminated) throws Exception {
        whenTasksAre(task(ProcessTaskStatus.Restarted), task(ProcessTaskStatus.Completed).setId(457L));
        when(instances.existsByIdAndStatus(99L, ProcessInstanceStatus.Aborted)).thenReturn(terminated);
        when(loggerFactory.create(any(), any(), any(), any())).thenReturn(new ProcessNodeExecutionLogger(99L, 456L, null, null, events));

        listener.onChange(transaction(XBezahldienstStatus.PAYED));

        verifyNoInteractions(loggerFactory, events, workRequests);
    }

    @Test
    void onDelete_OnlyRequestsResumingWaitingTasks() throws Exception {
        whenTasksAre(task(ProcessTaskStatus.AwaitingPayment), task(ProcessTaskStatus.Restarted).setId(457L));

        listener.onDelete(transaction(XBezahldienstStatus.PAYED));

        verify(workRequests).enqueueResume(99L, 456L);
        verify(workRequests, never()).enqueueResume(99L, 457L);
        verifyNoInteractions(loggerFactory, events);
    }

    @SuppressWarnings("unchecked")
    private void whenTasksAre(ProcessInstanceTaskEntity... tasks) {
        when(instances.lockAccessById(99L)).thenReturn(java.util.Optional.of(99L));
        when(repository.findAll(any(Specification.class))).thenReturn(List.of(tasks));
    }

    private static ProcessInstanceTaskEntity task(ProcessTaskStatus status) {
        return new ProcessInstanceTaskEntity()
                .setId(456L)
                .setProcessInstanceId(99L)
                .setProcessNodeId(123)
                .setStatus(status);
    }

    private static PaymentTransactionEntity transaction(XBezahldienstStatus status) {
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        var request = new XBezahldienstePaymentRequest();
        request.setRequestId("request-1");
        return new PaymentTransactionEntity().setKey("tx-1").setPaymentRequest(request).setPaymentInformation(information);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Failed", "AwaitingPayment", "Aborted", "Restarted"})
    void manualTerminationTakesPrecedenceOverTaskStatusForLatePayments(ProcessTaskStatus status) throws Exception {
        whenTasksAre(task(status));
        when(instances.existsByIdAndStatus(99L, ProcessInstanceStatus.Aborted)).thenReturn(true);
        when(loggerFactory.create(99L, 456L, null, null)).thenReturn(new ProcessNodeExecutionLogger(99L, 456L, null, null, events));

        listener.onChange(transaction(XBezahldienstStatus.PAYED));

        var order = org.mockito.Mockito.inOrder(instances, events);
        order.verify(instances).lockAccessById(99L);
        order.verify(instances).existsByIdAndStatus(99L, ProcessInstanceStatus.Aborted);
        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        order.verify(events).save(event.capture());
        assertEquals(ProcessInstanceEventType.PaymentReviewRequired, event.getValue().getEventType());
        assertTrue(event.getValue().getMessage().contains("Erstattung"));
        assertFalse(event.getValue().getMessage().contains("erneut ausführen"));
        verifyNoInteractions(workRequests);
    }
}
