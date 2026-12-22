package de.aivot.prosuna.backend.plugins.form.v1.services;

import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.PaymentTransactionChangeListener;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.utils.specification.SpecificationBuilderJsonEquals;
import jakarta.annotation.Nonnull;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;

@Component
public class FormPaymentTransactionChangeListener implements PaymentTransactionChangeListener {
    private final ProcessInstanceTaskRepository processInstanceTaskRepository;
    private final ProcessWorkRequestService workRequests;
    private final ProcessInstanceRepository instances;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;

    public FormPaymentTransactionChangeListener(ProcessInstanceTaskRepository processInstanceTaskRepository,
                                                ProcessWorkRequestService workRequests,
                                                ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory,
                                                @Nonnull ProcessInstanceRepository instances) {
        this.instances = instances;
        this.processInstanceTaskRepository = processInstanceTaskRepository;
        this.workRequests = workRequests;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
    }

    @Override
    public void onChange(PaymentTransactionEntity paymentTransactionEntity) throws ResponseException {
        var tasks = findTasks(paymentTransactionEntity);
        if (paymentTransactionEntity.getStatus() != XBezahldienstStatus.PAYED) {
            resume(tasks);
            return;
        }
        for (var task : tasks) {
            // Serialize with termination. Either it sees this payment, or this callback records
            // the refund warning. PaymentTransactionService retries serialization failures in a fresh transaction.
            var id = task.getProcessInstanceId();
            if (instances.lockAccessById(id).isEmpty()) continue;
            var ended = instances.existsByIdAndStatus(id, ProcessInstanceStatus.Aborted);
            recordPaymentForEndedTask(task, paymentTransactionEntity, ended);
            if (!ended) resume(List.of(task));
        }
    }

    @Override
    public void onDelete(PaymentTransactionEntity paymentTransactionEntity) throws ResponseException {
        resume(findTasks(paymentTransactionEntity));
    }

    @Nonnull
    private List<ProcessInstanceTaskEntity> findTasks(@Nonnull PaymentTransactionEntity paymentTransactionEntity) {
        var specificationBuilderJsonEquals = new SpecificationBuilderJsonEquals<ProcessInstanceTaskEntity>(
                "runtimeData",
                List.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY),
                paymentTransactionEntity.getKey()
        );

        Specification<ProcessInstanceTaskEntity> spec = specificationBuilderJsonEquals::toPredicate;

        return processInstanceTaskRepository.findAll(spec);
    }

    private void resume(@Nonnull List<ProcessInstanceTaskEntity> tasks) {
        for (ProcessInstanceTaskEntity task : tasks) {
            // Ended tasks are not resumed; only a task ended by its deadline records the late notification.
            if (task.getStatus().isTerminal() && task.getStatus() != ProcessTaskStatus.DeadlineExceeded) {
                continue;
            }
            workRequests.enqueueResume(task.getProcessInstanceId(), task.getId());
        }
    }

    /**
     * Failed and rerun tasks no longer process payment notifications. Record a payment that completes afterwards, so
     * staff can see it before a payment is requested again or refund a payment that was made twice.
     */
    private void recordPaymentForEndedTask(@Nonnull ProcessInstanceTaskEntity task,
                                           @Nonnull PaymentTransactionEntity transaction, boolean instanceEnded) {
        if (instanceEnded || task.getStatus() == ProcessTaskStatus.Aborted) {
            processNodeExecutionLoggerFactory.create(task.getProcessInstanceId(), task.getId(), null, null)
                    .recordPaymentAfterTermination(task, transaction.getKey());
            return;
        }
        var message = switch (task.getStatus()) {
            case Failed -> "Die Zahlung „%s“ wurde abgeschlossen, nachdem diese Aufgabe fehlgeschlagen war. " +
                    "Wenn Sie die Aufgabe erneut ausführen, wird diese Zahlung übernommen und keine neue Zahlung angefordert.";
            case Restarted -> "Die Zahlung „%s“ wurde bestätigt, nachdem die erneute Ausführung der Aufgabe angefordert wurde. " +
                    "Eine noch ausstehende Ausführung kann die Zahlung übernehmen. Prüfen Sie vor einer Erstattung, " +
                    "ob die Zahlung übernommen oder eine weitere Zahlung angefordert wurde.";
            default -> null;
        };
        if (message == null) {
            return;
        }
        var details = new LinkedHashMap<String, Object>();
        details.put("transactionKey", transaction.getKey());
        details.put("taskStatus", task.getStatus().name());
        processNodeExecutionLoggerFactory
                .create(task.getProcessInstanceId(), task.getId(), null, null)
                .logf(
                        ProcessNodeExecutionLogLevel.Warn,
                        false,
                        true,
                        true,
                        task.getAssignedUserId(),
                        task.getAssignedCustomerIdentityId(),
                        task.getAssignedCustomerIdentityId(), // No identity title is available for this notification.
                        "Zahlung für beendete Aufgabe eingegangen",
                        details,
                        message,
                        transaction.getKey()
                );
    }
}
