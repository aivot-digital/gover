package de.aivot.prosuna.backend.payment.services;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerView;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Service;

import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Requests the payment of a task and finds payments that the task or its earlier attempts requested before.
 *
 * <p>A task can fail after its payment succeeded, e.g. while the payment confirmation is processed. Rerunning the task
 * must not ask the customer to pay again for the same request. The same applies if staff repeat an action of a task.
 */
@Service
public class PaymentTaskAttemptService {
    // Must exceed the limits of every payment provider. The longest are the two requests of pmPayment (about 124 s).
    private static final Duration PROVIDER_LIMIT = Duration.ofMinutes(3);

    private final ProcessInstanceTaskRepository tasks;
    private final PaymentTransactionService transactions;

    public PaymentTaskAttemptService(@Nonnull ProcessInstanceTaskRepository tasks,
                                     @Nonnull PaymentTransactionService transactions) {
        this.tasks = tasks;
        this.transactions = transactions;
    }

    @Nonnull
    public Optional<PaidAttempt> findPaidEarlierAttempt(@Nonnull ProcessInstanceTaskEntity task) {
        return findEarlierAttempts(task).stream()
                .filter(attempt -> attempt.transaction().getStatus() == XBezahldienstStatus.PAYED)
                .findFirst();
    }

    /**
     * Finds the payment that a task uses instead of requesting a new one: the one that an action of this task has already
     * requested, or the paid one of an earlier attempt. If the outcome of its own request is unknown, the task can neither
     * use this payment nor request another one until staff have checked it and removed the reference from the task.
     */
    @Nonnull
    public Optional<RequestedPayment> findExistingPayment(@Nonnull ProcessInstanceTaskEntity task) {
        var own = findPayment(task).map(transaction -> new RequestedPayment(transaction, null));
        // Staff are told to refund the earlier payment once the new one is confirmed.
        if (own.isPresent() && own.get().transaction().getStatus() == XBezahldienstStatus.PAYED) return own;
        return findPaidEarlierAttempt(task)
                .map(earlier -> new RequestedPayment(earlier.transaction(), earlier))
                // Nobody can pay a failed or cancelled payment anymore.
                .or(() -> own.filter(payment -> payment.transaction().getStatus() == XBezahldienstStatus.INITIAL));
    }

    /**
     * Whether an earlier attempt of the task was paid while its own payment is still open. Nobody should pay that one,
     * because the task would be paid twice.
     */
    public boolean isPaidByEarlierAttempt(@Nonnull ProcessInstanceTaskEntity task) {
        return findPayment(task).filter(own -> own.getStatus() == XBezahldienstStatus.INITIAL).isPresent()
                && findPaidEarlierAttempt(task).isPresent();
    }

    @Nonnull
    private Optional<PaymentTransactionEntity> findPayment(@Nonnull ProcessInstanceTaskEntity task) {
        var transactionKey = task.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY);
        return transactionKey == null ? Optional.empty() : transactions.retrieve(String.valueOf(transactionKey));
    }

    /** Returns the earlier attempts that have a payment, latest first. */
    @Nonnull
    private List<PaidAttempt> findEarlierAttempts(@Nonnull ProcessInstanceTaskEntity task) {
        var attempts = new ArrayList<PaidAttempt>();
        // Only the restart chain counts. A later loop iteration of the same element is a new request and must be paid.
        var visited = new HashSet<Long>();
        var attemptId = task.getRestartForTaskId();
        while (attemptId != null && visited.add(attemptId)) {
            var attempt = tasks.findById(attemptId).orElse(null);
            if (attempt == null
                    || !Objects.equals(attempt.getProcessInstanceId(), task.getProcessInstanceId())
                    || !Objects.equals(attempt.getProcessNodeId(), task.getProcessNodeId())) {
                break;
            }
            findPayment(attempt).ifPresent(transaction -> attempts.add(new PaidAttempt(attempt, transaction)));
            attemptId = attempt.getRestartForTaskId();
        }
        return attempts;
    }

    /**
     * Warns staff about payments of earlier attempts that can still be paid or whose creation has an unknown outcome,
     * because the rerun task does not use them.
     */
    public void logOpenEarlierPayments(@Nonnull ProcessNodeExecutionLogger logger, @Nonnull ProcessInstanceTaskEntity task) {
        for (var earlier : findEarlierAttempts(task)) {
            var transaction = earlier.transaction();
            if (transaction.getStatus() != XBezahldienstStatus.INITIAL) continue;
            logger.logf(
                    ProcessNodeExecutionLogLevel.Warn,
                    false,
                    true,
                    true,
                    null,
                    null,
                    null,
                    "Frühere Zahlung prüfen",
                    Map.of(
                            ProcessHistoryExecutionNotices.DETAILS_KEY, true,
                            "transactionKey", transaction.getKey(),
                            "earlierTaskId", earlier.attempt().getId()
                    ),
                    transaction.getPaymentInformation() == null
                            ? "Für einen früheren Versuch (Aufgabe %d) ist nicht bekannt, ob die Zahlung mit der Request-ID „%s“ beim Zahlungsanbieter angelegt wurde. "
                                    + "Solange sie nicht bestätigt ist, wird sie nicht für diesen Versuch übernommen. Prüfen Sie beim Zahlungsanbieter, ob die frühere Zahlung angelegt wurde und storniert werden muss."
                            : "Die Zahlung mit der Request-ID „%2$s“ aus einem früheren Versuch (Aufgabe %1$d) ist noch offen und kann weiterhin bezahlt werden. "
                                    + "Solange sie nicht bestätigt ist, wird sie nicht für diesen Versuch übernommen. Prüfen Sie beim Zahlungsanbieter, ob die frühere Zahlung storniert werden muss.",
                    earlier.attempt().getId(),
                    transaction.getPaymentRequest().getRequestId()
            );
        }
    }

    /** The entries of the runtime data for a requested payment. A result replaces the recorded ones, so it needs them, too. */
    @Nonnull
    public static Map<String, Object> runtimeData(@Nonnull PaymentPayload payload, @Nonnull PaymentTransactionEntity transaction) {
        return Map.of(
                PaymentTaskRuntimeDataKeys.PAYMENT_PAYLOAD, payload,
                PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, transaction.getKey(),
                PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID, transaction.getPaymentRequest().getRequestId()
        );
    }

    /**
     * Creates the payment of a task at the provider, unless {@link #findExistingPayment} finds one that the task uses
     * instead. The task refers to the payment before the provider is called, so staff can look for it if the call is
     * interrupted, and notifications of the provider find the task.
     *
     * @param nodeData       creates the node data to store with the payment before the call
     * @param failureMessage what staff see if the provider did not create the payment
     */
    @Nonnull
    public RequestedPayment requestPayment(@Nonnull ProcessNodeExecutionInitContext<?> context,
                                           @Nonnull PaymentProviderEntity provider,
                                           @Nonnull PaymentPayload payload,
                                           @Nonnull String redirectUrl,
                                           @Nonnull Function<PaymentTransactionEntity, Map<String, Object>> nodeData,
                                           @Nonnull String failureMessage) throws ProcessNodeExecutionException {
        var existing = findExistingPayment(context.getThisTask()).orElse(null);
        if (existing != null) {
            if (!existing.isOutcomeUnknown()) return existing;
            throw new ProcessNodeExecutionExceptionUnknown(
                    "Es ist nicht bekannt, ob die Zahlung mit der Request-ID „%s“ beim Zahlungsanbieter angelegt wurde. Prüfen Sie dies dort, bevor Sie eine neue Zahlung anfordern.",
                    existing.transaction().getPaymentRequest().getRequestId()
            );
        }
        try {
            var prepared = transactions.prepare(provider, payload, redirectUrl);
            var earlier = new AtomicReference<PaidAttempt>();
            // A confirmation takes the same instance lock. It either commits before this decision or finds the new payment.
            context.recordRuntimeData(() -> {
                earlier.set(findPaidEarlierAttempt(context.getThisTask()).orElse(null));
                if (earlier.get() != null) return Map.of();
                transactions.store(prepared);
                return runtimeData(payload, prepared);
            });
            if (earlier.get() != null) return new RequestedPayment(earlier.get().transaction(), earlier.get());
            return new RequestedPayment(Objects.requireNonNull(context.runExternalCall(
                    nodeData.apply(prepared),
                    ProcessTaskExecutionStep.WaitingForPaymentProvider,
                    PROVIDER_LIMIT,
                    () -> transactions.initiate(provider, prepared)
            )), null);
        } catch (PaymentException | TimeoutException | InterruptedException e) {
            var interrupted = e instanceof InterruptedException;
            if (interrupted) Thread.currentThread().interrupt();
            // The clients of the providers have shorter limits and report them as the cause of a payment exception.
            var cause = NestedExceptionUtils.getMostSpecificCause(e);
            var timedOut = cause instanceof TimeoutException
                    || cause instanceof HttpTimeoutException && !(cause instanceof HttpConnectTimeoutException);
            if (!interrupted && !timedOut) throw new ProcessNodeExecutionExceptionUnknown(e, failureMessage);
            throw new ProcessNodeExecutionExceptionTimeout(e, "%s", "Es ist nicht bekannt, ob die Zahlung beim Zahlungsanbieter angelegt wurde. "
                    + (interrupted ? "Die Anfrage an den Zahlungsanbieter wurde unterbrochen." : "Der Zahlungsanbieter hat nicht rechtzeitig geantwortet."));
        }
    }

    /**
     * Returns what participants see instead of an open payment that nobody should pay anymore, or null if the payment may
     * be shown. This applies to the payment of a replaced attempt, because the new one can request its own, and to the
     * payment of a new attempt once an earlier one was paid. A failed task still offers its payment, because nothing else
     * has been requested yet and the next attempt takes over a confirmed one.
     */
    @Nullable
    public ProcessNodeCustomerView replacedPaymentView(@Nonnull ProcessNodeExecutionContextUICustomer<?> context,
                                                       @Nonnull PaymentTransactionEntity transaction) {
        if (transaction.getStatus() != XBezahldienstStatus.INITIAL) return null;
        var alert = new AlertContentElement().setAlertType(AlertType.Warning);
        if (context.getThisTask().getStatus() == ProcessTaskStatus.Restarted) {
            alert.setTitle("Zahlungsaufforderung nicht mehr aktuell")
                    .setText("Bitte bezahlen Sie nicht mehr über diese Seite. Wenn weiterhin eine Zahlung erforderlich ist, finden Sie den neuen Link "
                            + "in der neuesten Nachricht zu Ihrem Vorgang oder auf der Seite, die Sie nach der Übermittlung Ihrer Angaben gesehen haben. "
                            + "Wenn Sie bereits bezahlt haben oder keinen neuen Link finden, wenden Sie sich bitte an die verantwortliche Stelle. "
                            + "Öffnen Sie „Hilfe“ am Ende der Seite. Dort finden Sie die Kontaktinformationen.");
        } else if (findPaidEarlierAttempt(context.getThisTask()).isPresent()) {
            // The link to the earlier receipt stays with its own access key, which the holder of this one may not know.
            alert.setTitle("Bitte bezahlen Sie nicht erneut")
                    .setText("Eine frühere Zahlung für diese Aufgabe wurde bereits bestätigt. Bitte wenden Sie sich an die verantwortliche Stelle, "
                            + "damit sie die Zahlung zuordnen kann. Öffnen Sie „Hilfe“ am Ende der Seite. Dort finden Sie die Kontaktinformationen.");
        } else {
            return null;
        }
        alert.setId("replaced-payment");
        var layout = new GroupLayoutElement();
        layout.setId("replaced-payment-view");
        layout.addChild(alert);
        return ProcessNodeCustomerView.of(context, layout, List.of(), new AuthoredElementValues());
    }

    /** Records that the rerun task uses the earlier payment, so staff can see why no new payment was requested. */
    public void logReuse(@Nonnull ProcessNodeExecutionLogger logger, @Nonnull PaidAttempt paidAttempt) {
        var details = new LinkedHashMap<String, Object>();
        details.put("transactionKey", paidAttempt.transaction().getKey());
        details.put("earlierTaskId", paidAttempt.attempt().getId());
        logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                true,
                null,
                null,
                null,
                "Zahlung aus früherem Versuch übernommen",
                details,
                "Die Zahlung mit der Request-ID „%s“ wurde bereits in einem früheren Versuch dieser Aufgabe erfolgreich abgeschlossen. " +
                        "Es wird keine neue Zahlung angefordert.",
                paidAttempt.transaction().getPaymentRequest().getRequestId()
        );
    }

    public record PaidAttempt(@Nonnull ProcessInstanceTaskEntity attempt,
                              @Nonnull PaymentTransactionEntity transaction) {
    }

    /** @param earlier the paid attempt whose payment the task uses, or null if this task requested the payment itself */
    public record RequestedPayment(@Nonnull PaymentTransactionEntity transaction,
                                   @Nullable PaidAttempt earlier) {
        /** The provider can have created the payment without an answer that has arrived, so staff have to check it there. */
        public boolean isOutcomeUnknown() {
            return transaction.getPaymentInformation() == null;
        }
    }
}
