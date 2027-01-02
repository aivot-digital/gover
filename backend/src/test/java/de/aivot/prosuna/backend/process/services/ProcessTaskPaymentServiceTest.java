package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessTaskPaymentServiceTest {
    private final PaymentTransactionRepository payments = mock(PaymentTransactionRepository.class);
    private final ProsunaConfig config = mock(ProsunaConfig.class);
    private final ProcessTaskPaymentService service = new ProcessTaskPaymentService(payments, config);
    private final PaymentTransactionEntity transaction = mock(PaymentTransactionEntity.class);
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(9L).setAccessKey("task")
            .setRuntimeData(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "tx"));

    @BeforeEach
    void setup() {
        when(transaction.getKey()).thenReturn("tx");
        when(transaction.getStatus()).thenReturn(XBezahldienstStatus.PAYED);
        when(transaction.getPaymentInformation()).thenReturn(new XBezahldienstePaymentInformation());
        when(payments.findById("tx")).thenReturn(Optional.of(transaction));
        when(payments.findAllById(Set.of("tx"))).thenReturn(List.of(transaction));
    }

    @Test
    void onlyUnprocessedPaymentsRequireReview() {
        for (var status : ProcessTaskStatus.values()) {
            var paid = service.review(List.of(task.setStatus(status))).paid();
            assertEquals(Set.of(ProcessTaskStatus.Executing, ProcessTaskStatus.AwaitingPayment, ProcessTaskStatus.AwaitingStaff,
                    ProcessTaskStatus.InProgress, ProcessTaskStatus.Failed, ProcessTaskStatus.Restarted, ProcessTaskStatus.DeadlineExceeded).contains(status)
                    ? Map.of(9L, transaction) : Map.of(), paid, status.name());
        }
        when(transaction.getStatus()).thenReturn(XBezahldienstStatus.INITIAL);
        assertTrue(service.review(List.of(task.setStatus(ProcessTaskStatus.AwaitingPayment))).paid().isEmpty());
        // Nobody has received the address of the payment page before the result of the task is stored.
        assertEquals(new ProcessTaskPaymentService.PaymentReview(Map.of(), List.of()),
                service.review(List.of(task.setStatus(ProcessTaskStatus.Executing))));
    }

    @Test
    void deduplicatesEarlierAttemptsAndExcludesPaymentsAdoptedByACompletedRetry() {
        task.setStatus(ProcessTaskStatus.Restarted);
        var retry = new ProcessInstanceTaskEntity().setId(10L).setRestartForTaskId(9L)
                .setRuntimeData(task.getRuntimeData()).setStatus(ProcessTaskStatus.Failed);
        assertEquals(Map.of(9L, transaction), service.review(List.of(task)).paid());
        assertEquals(Map.of(9L, transaction), service.review(List.of(task, retry)).paid());
        assertEquals(Map.of(9L, transaction), service.review(List.of(retry, task)).paid());
        retry.setStatus(ProcessTaskStatus.Completed);
        assertTrue(service.review(List.of(task, retry)).paid().isEmpty());
        assertTrue(service.review(List.of(retry, task)).paid().isEmpty());
        retry.setRuntimeData(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "different"));
        assertEquals(Map.of(9L, transaction), service.review(List.of(retry, task)).paid());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"AwaitingPayment", "AwaitingStaff", "InProgress", "DeadlineExceeded", "Failed", "Restarted"})
    void onlyInitialTransactionsCanStillBePaidEvenWhenTheTaskHasEnded(ProcessTaskStatus status) {
        task.setStatus(status);
        for (var paymentStatus : List.of(XBezahldienstStatus.INITIAL, XBezahldienstStatus.CANCELED, XBezahldienstStatus.FAILED)) {
            when(transaction.getStatus()).thenReturn(paymentStatus);
            var review = service.review(List.of(task));
            assertEquals(paymentStatus == XBezahldienstStatus.INITIAL ? List.of(9L) : List.of(), review.pendingTaskIds());
            assertTrue(review.paid().isEmpty());
        }
    }

    @Test
    void readsPendingAndConfirmedPaymentsTogetherAndIgnoresMissingTransactions() {
        var open = new ProcessInstanceTaskEntity().setId(10L).setStatus(ProcessTaskStatus.DeadlineExceeded)
                .setRuntimeData(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "open"));
        var missing = new ProcessInstanceTaskEntity().setId(11L).setStatus(ProcessTaskStatus.AwaitingPayment)
                .setRuntimeData(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "missing"));
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(XBezahldienstStatus.INITIAL);
        var initial = new PaymentTransactionEntity().setKey("open").setPaymentInformation(information);
        var keys = Set.of("tx", "open", "missing");
        when(payments.findAllById(keys)).thenReturn(List.of(initial, transaction));
        var review = service.review(List.of(task.setStatus(ProcessTaskStatus.AwaitingPayment), open, missing));
        assertEquals(Map.of(9L, transaction), review.paid());
        assertEquals(List.of(10L), review.pendingTaskIds());
        verify(payments).findAllById(keys);
        verifyNoMoreInteractions(payments);
    }

    @Test
    void paymentsThatTheProviderDidNotConfirmToHaveCreatedAreNotPending() {
        when(payments.findAllById(Set.of("tx"))).thenReturn(List.of(
                new PaymentTransactionEntity().setKey("tx").setPaymentError("Anbieter nicht erreichbar")));
        var review = service.review(List.of(task.setStatus(ProcessTaskStatus.Failed)));
        assertTrue(review.paid().isEmpty());
        assertTrue(review.pendingTaskIds().isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Locked", "Aborted", "Running", "Completed"})
    void receiptsRequireAConfirmedPaymentForThisExactTask(ProcessInstanceStatus status) {
        var instance = new ProcessInstanceEntity().setStatus(status).setAccessKey("instance");
        task.setStatus(status == ProcessInstanceStatus.Aborted ? ProcessTaskStatus.Aborted : ProcessTaskStatus.AwaitingPayment);
        when(config.createUrl("/process/", "instance", "tasks", "task")).thenReturn("url");
        when(transaction.getRedirectUrl()).thenReturn("other", "url");
        assertFalse(service.hasPaymentConfirmation(instance, task));
        assertTrue(service.hasPaymentConfirmation(instance, task));
        for (var taskStatus : List.of(ProcessTaskStatus.DeadlineExceeded, ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed)) {
            assertTrue(service.hasPaymentConfirmation(instance, task.setStatus(taskStatus)));
        }
        when(transaction.getStatus()).thenReturn(XBezahldienstStatus.INITIAL);
        assertFalse(service.hasPaymentConfirmation(instance.setStatus(status), task));
    }
}
