package de.aivot.prosuna.backend.payment.services;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PaymentTaskAttemptServiceTest {
    private static final long INSTANCE_ID = 7L;
    private static final int NODE_ID = 3;

    private final ProcessInstanceTaskRepository tasks = mock(ProcessInstanceTaskRepository.class);
    private final PaymentTransactionService transactions = mock(PaymentTransactionService.class);
    private final PaymentTaskAttemptService service = new PaymentTaskAttemptService(tasks, transactions);

    @Test
    void findsThePaymentOfTheRestartedAttempt() {
        var earlier = stored(attempt(1L, null, "tx-1"));
        var paid = transaction("tx-1", XBezahldienstStatus.PAYED);

        var result = service.findPaidEarlierAttempt(attempt(2L, 1L, null)).orElseThrow();

        assertSame(earlier, result.attempt());
        assertSame(paid, result.transaction());
    }

    @Test
    void keepsSearchingTheRestartChainPastAttemptsWithoutAPayment() {
        stored(attempt(3L, 2L, "tx-3"));
        transaction("tx-3", XBezahldienstStatus.CANCELED);
        stored(attempt(2L, 1L, null));
        var earliest = stored(attempt(1L, null, "tx-1"));
        transaction("tx-1", XBezahldienstStatus.PAYED);

        var result = service.findPaidEarlierAttempt(attempt(4L, 3L, null)).orElseThrow();

        assertSame(earliest, result.attempt());
    }

    @Test
    void ignoresPendingPayments() {
        stored(attempt(1L, null, "tx-1"));
        transaction("tx-1", XBezahldienstStatus.INITIAL);

        assertTrue(service.findPaidEarlierAttempt(attempt(2L, 1L, null)).isEmpty());
    }

    @Test
    void doesNotReuseAPaymentForATaskThatIsNoRerun() {
        // A later loop iteration of the same element is a new payment request.
        assertTrue(service.findPaidEarlierAttempt(attempt(2L, null, null)).isEmpty());

        verifyNoInteractions(tasks, transactions);
    }

    @Test
    void ignoresAttemptsOfAnotherInstanceOrElement() {
        stored(attempt(1L, null, "tx-1").setProcessInstanceId(INSTANCE_ID + 1));
        stored(attempt(2L, null, "tx-2").setProcessNodeId(NODE_ID + 1));
        transaction("tx-1", XBezahldienstStatus.PAYED);
        transaction("tx-2", XBezahldienstStatus.PAYED);

        assertTrue(service.findPaidEarlierAttempt(attempt(3L, 1L, null)).isEmpty());
        assertTrue(service.findPaidEarlierAttempt(attempt(4L, 2L, null)).isEmpty());
    }

    @Test
    void stopsAtACycleInTheRestartChain() {
        stored(attempt(1L, 2L, null));
        stored(attempt(2L, 1L, null));

        assertTrue(service.findPaidEarlierAttempt(attempt(3L, 1L, null)).isEmpty());
    }

    @Test
    void recordsTheReuseInTheHistory() {
        var events = mock(ProcessInstanceHistoryEventRepository.class);
        var paidAttempt = new PaymentTaskAttemptService.PaidAttempt(attempt(1L, null, "tx-1"),
                payment("tx-1"));

        service.logReuse(new ProcessNodeExecutionLogger(INSTANCE_ID, 2L, null, null, events), paidAttempt);

        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals("Zahlung aus früherem Versuch übernommen", event.getValue().getTitle());
        assertTrue(event.getValue().getHistoryRelevant());
        assertEquals("tx-1", event.getValue().getDetails().get("transactionKey"));
        assertEquals(1L, ((Number) event.getValue().getDetails().get("earlierTaskId")).longValue());
        assertTrue(event.getValue().getMessage().startsWith("Die Zahlung mit der Request-ID „request-tx-1“ wurde bereits"), event.getValue().getMessage());
    }

    /** The payment is created before its address is known, so a row without information can stand for a payable payment. */
    @ParameterizedTest
    @CsvSource({"true,false", "true,true", "false,false"})
    void warnsAboutEarlierPaymentsThatCanStillBePaid(boolean outcomeUnknown, boolean withError) {
        var events = mock(ProcessInstanceHistoryEventRepository.class);
        stored(attempt(3L, 2L, "tx-3"));
        var open = transaction("tx-3", XBezahldienstStatus.INITIAL);
        if (outcomeUnknown) open.setPaymentInformation(null);
        if (withError) open.setPaymentError("timeout");
        stored(attempt(2L, 1L, "tx-2"));
        transaction("tx-2", XBezahldienstStatus.CANCELED);
        stored(attempt(1L, null, "tx-1"));
        transaction("tx-1", XBezahldienstStatus.FAILED);

        service.logOpenEarlierPayments(new ProcessNodeExecutionLogger(INSTANCE_ID, 4L, null, null, events), attempt(4L, 3L, null));

        var event = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(events).save(event.capture());
        assertEquals("Frühere Zahlung prüfen", event.getValue().getTitle());
        assertEquals(ProcessNodeExecutionLogLevel.Warn, event.getValue().getLevel());
        assertTrue(event.getValue().getHistoryRelevant());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(event.getValue().getDetails()));
        assertEquals("tx-3", event.getValue().getDetails().get("transactionKey"));
        var message = event.getValue().getMessage();
        // The provider does not know the key, and the export of the instance removes it.
        assertTrue(message.contains("Request-ID „request-tx-3“") && !message.contains("„tx-3“") && message.contains("(Aufgabe 3)"), message);
        assertTrue(message.contains(outcomeUnknown ? "ist nicht bekannt" : "ist noch offen"), message);
    }

    @Test
    void taskRefersToThePaymentBeforeTheProviderIsCalled() throws Exception {
        var provider = new PaymentProviderEntity();
        var payload = new PaymentPayload();
        var prepared = payment("tx-1");
        var created = payment("tx-1");
        var steps = new ArrayList<String>();
        when(transactions.prepare(provider, payload, "https://prosuna.example/zahlung")).thenReturn(prepared);
        when(transactions.initiate(provider, prepared)).thenAnswer(call -> {
            steps.add("initiate");
            return created;
        });
        var context = context(
                (nodeData, call) -> {
                    steps.add("node data " + nodeData);
                    call.run();
                },
                entries -> {
                    steps.add("lock");
                    var runtimeData = entries.get();
                    steps.add("payment " + runtimeData.get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY)
                            + " " + runtimeData.get(PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID)
                            + " " + (runtimeData.get(PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD) == payload));
                });
        doAnswer(call -> steps.add("store")).when(transactions).store(prepared);

        var result = service.requestPayment(context, provider, payload, "https://prosuna.example/zahlung",
                transaction -> Map.of("key", transaction.getKey()), "Fehlgeschlagen.");

        assertSame(created, result.transaction());
        assertNull(result.earlier());
        assertEquals(List.of("lock", "store", "payment tx-1 request-tx-1 true", "node data {key=tx-1}", "initiate"), steps);
    }

    @Test
    void providerIsNotCalledIfTheTaskHasEnded() throws Exception {
        var ended = new ProcessNodeExecutionExceptionTaskConflict("beendet", "beendet");
        when(transactions.prepare(any(), any(), any())).thenReturn(payment("tx-1"));

        assertSame(ended, assertThrows(ProcessNodeExecutionException.class, () -> request(context((nodeData, call) -> call.run(),
                runtimeData -> { throw ended; }))));

        verify(transactions, never()).store(any());
        verify(transactions, never()).initiate(any(), any());
    }

    /** The confirmation of the earlier payment waits for the same lock, so nothing can change after this decision. */
    @Test
    void usesAnEarlierPaymentThatIsConfirmedBeforeTheNewOneIsReserved() throws Exception {
        var earlier = stored(attempt(1L, null, "tx-1"));
        var transaction = transaction("tx-1", XBezahldienstStatus.INITIAL);
        when(transactions.prepare(any(), any(), any())).thenReturn(payment("tx-2"));
        var recorded = new ArrayList<Map<String, Object>>();
        var context = context(attempt(2L, 1L, null), (nodeData, call) -> fail("No provider call expected"), entries -> {
            transaction.getPaymentInformation().setStatus(XBezahldienstStatus.PAYED);
            recorded.add(entries.get());
        });

        var result = request(context);

        assertSame(earlier, result.earlier().attempt());
        assertSame(transaction, result.transaction());
        assertEquals(List.of(Map.of()), recorded);
        verify(transactions, never()).store(any());
        verify(transactions, never()).initiate(any(), any());
    }

    /** Staff repeat an action of the same task if the message of the first one could not be sent. */
    @ParameterizedTest
    @CsvSource({"INITIAL,true", "PAYED,true", "FAILED,false", "CANCELED,false"})
    void usesThePaymentThatTheTaskHasAlreadyRequested(XBezahldienstStatus status, boolean used) throws Exception {
        var own = transaction("tx-1", status);
        when(transactions.prepare(any(), any(), any())).thenReturn(payment("tx-2"));
        when(transactions.initiate(any(), any())).thenReturn(payment("tx-2"));

        var result = request(context(attempt(2L, null, "tx-1"), (nodeData, call) -> call.run(), Supplier::get));

        assertNull(result.earlier());
        assertEquals(used ? "tx-1" : "tx-2", result.transaction().getKey());
        if (used) assertSame(own, result.transaction());
        verify(transactions, times(used ? 0 : 1)).initiate(any(), any());
    }

    @Test
    void requestsNoOtherPaymentUntilStaffHaveCheckedOneWithAnUnknownOutcome() throws Exception {
        transaction("tx-1", XBezahldienstStatus.INITIAL).setPaymentInformation(null).setPaymentError("timeout");
        var task = attempt(2L, null, "tx-1");

        assertTrue(service.findExistingPayment(task).orElseThrow().isOutcomeUnknown());
        var failure = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> request(context(task, (nodeData, call) -> call.run(), Supplier::get)));

        assertTrue(failure.getMessage().contains("Request-ID „request-tx-1“"), failure.getMessage());
        verify(transactions, never()).prepare(any(), any(), any());
        verify(transactions, never()).store(any());
        verify(transactions, never()).initiate(any(), any());
    }

    /** Both are paid in the second case. Staff are then told to refund the earlier payment. */
    @ParameterizedTest
    @CsvSource({"INITIAL,true", "PAYED,false"})
    void prefersThePaidPaymentOfAnEarlierAttemptToAnOpenOneOfTheTask(XBezahldienstStatus own, boolean earlierUsed) {
        var earlier = stored(attempt(1L, null, "tx-1"));
        transaction("tx-1", XBezahldienstStatus.PAYED);
        transaction("tx-2", own);
        var task = attempt(2L, 1L, "tx-2");

        var existing = service.findExistingPayment(task).orElseThrow();

        assertEquals(earlierUsed ? "tx-1" : "tx-2", existing.transaction().getKey());
        assertSame(earlierUsed ? earlier : null, existing.earlier() == null ? null : existing.earlier().attempt());
        assertEquals(earlierUsed, service.isPaidByEarlierAttempt(task));
        // Without a payment of its own, nobody can pay twice.
        assertFalse(service.isPaidByEarlierAttempt(attempt(3L, 1L, null)));
    }

    @Test
    void failuresOfTheProviderNameThePurposeAndWhetherTheOutcomeIsKnown() throws Exception {
        when(transactions.prepare(any(), any(), any())).thenReturn(payment("tx-1"));
        var context = context((nodeData, call) -> call.run(), Supplier::get);
        var notConnected = new HttpConnectionException(new HttpConnectTimeoutException("intern"));
        when(transactions.initiate(any(), any())).thenThrow(new PaymentException("intern"), new PaymentException(notConnected, "intern"));
        for (var i = 0; i < 2; i++) {
            var rejected = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> request(context));
            assertEquals("Fehlgeschlagen.", rejected.getMessage());
        }

        // The clients of the providers give up before the limit of the task and wrap the reason.
        var noAnswer = new HttpConnectionException(new HttpTimeoutException("intern"));
        doThrow(new PaymentException(noAnswer, "intern")).when(transactions).initiate(any(), any());
        var unanswered = assertThrows(ProcessNodeExecutionExceptionTimeout.class, () -> request(context));
        assertEquals("Es ist nicht bekannt, ob die Zahlung beim Zahlungsanbieter angelegt wurde. Der Zahlungsanbieter hat nicht rechtzeitig geantwortet.",
                unanswered.getMessage());

        ProcessNodeExecutionInitContext<?> slow = mock(ProcessNodeExecutionInitContext.class);
        when(slow.getThisTask()).thenReturn(attempt(1L, null, null));
        when(slow.runExternalCall(any(), any(), any(), any())).thenThrow(new TimeoutException(), new InterruptedException());
        var timeout = assertThrows(ProcessNodeExecutionExceptionTimeout.class, () -> request(slow));
        assertEquals(unanswered.getMessage(), timeout.getMessage());
        var interrupted = assertThrows(ProcessNodeExecutionExceptionTimeout.class, () -> request(slow));
        assertTrue(Thread.interrupted());
        assertEquals("Es ist nicht bekannt, ob die Zahlung beim Zahlungsanbieter angelegt wurde. Die Anfrage an den Zahlungsanbieter wurde unterbrochen.",
                interrupted.getMessage());
    }

    private PaymentTaskAttemptService.RequestedPayment request(ProcessNodeExecutionInitContext<?> context) throws ProcessNodeExecutionException {
        return service.requestPayment(context, new PaymentProviderEntity(), new PaymentPayload(), "https://prosuna.example/zahlung",
                transaction -> Map.of(), "Fehlgeschlagen.");
    }

    private static ProcessNodeExecutionInitContext<?> context(ProcessNodeExecutionInitContext.ExternalCallStarter starter,
                                                              ProcessNodeExecutionInitContext.RuntimeDataRecorder recorder) {
        return context(attempt(1L, null, null), starter, recorder);
    }

    private static ProcessNodeExecutionInitContext<?> context(ProcessInstanceTaskEntity task,
                                                              ProcessNodeExecutionInitContext.ExternalCallStarter starter,
                                                              ProcessNodeExecutionInitContext.RuntimeDataRecorder recorder) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), new ProcessNodeEntity(), new ProcessInstanceEntity(),
                task, null, new ProcessExecutionData(), new Object(), new EffectiveElementValues(), starter,
                (step, current, total) -> {}, recorder);
    }

    private ProcessInstanceTaskEntity stored(ProcessInstanceTaskEntity attempt) {
        when(tasks.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        return attempt;
    }

    private PaymentTransactionEntity transaction(String key, XBezahldienstStatus status) {
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        var transaction = payment(key).setPaymentInformation(information);
        when(transactions.retrieve(key)).thenReturn(Optional.of(transaction));
        return transaction;
    }

    private static PaymentTransactionEntity payment(String key) {
        var request = new XBezahldienstePaymentRequest();
        request.setRequestId("request-" + key);
        return new PaymentTransactionEntity().setKey(key).setPaymentRequest(request);
    }

    private static ProcessInstanceTaskEntity attempt(Long id, Long restartForTaskId, String transactionKey) {
        return new ProcessInstanceTaskEntity()
                .setId(id)
                .setProcessInstanceId(INSTANCE_ID)
                .setProcessNodeId(NODE_ID)
                .setStatus(restartForTaskId == null ? ProcessTaskStatus.Restarted : ProcessTaskStatus.Running)
                .setRestartForTaskId(restartForTaskId)
                .setRuntimeData(transactionKey == null
                        ? Map.of()
                        : Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, transactionKey))
                .setNodeData(Map.of());
    }
}
