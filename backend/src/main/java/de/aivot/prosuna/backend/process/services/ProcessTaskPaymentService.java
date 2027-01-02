package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ProcessTaskPaymentService {
    private final PaymentTransactionRepository payments;
    private final ProsunaConfig config;

    public ProcessTaskPaymentService(@Nonnull PaymentTransactionRepository payments, @Nonnull ProsunaConfig config) {
        this.payments = payments;
        this.config = config;
    }

    public record PaymentReview(@Nonnull Map<Long, PaymentTransactionEntity> paid, @Nonnull List<Long> pendingTaskIds) {
        public PaymentReview {
            paid = Map.copyOf(paid);
            pendingTaskIds = List.copyOf(pendingTaskIds);
        }
    }

    /**
     * A queued restart has not consumed the original payment yet. A completed retry reuses its key. An executing task can
     * already have a confirmed payment, but nobody has received its address before the result is stored, so it is not
     * reported as pending.
     */
    @Nonnull
    public PaymentReview review(@Nonnull List<ProcessInstanceTaskEntity> tasks) {
        var completed = new HashSet<String>();
        var attempts = new LinkedHashMap<String, Long>();
        var executing = new HashSet<Long>();
        for (var task : tasks) {
            var key = transactionKey(task);
            if (key == null) continue;
            switch (task.getStatus()) {
                case Completed -> completed.add(key);
                // Keep the original attempt stable across reads, even if a failed retry copied its runtime data. A task of
                // staff refers to a payment if its dispatch failed.
                case AwaitingPayment, AwaitingStaff, InProgress, Failed, Restarted, DeadlineExceeded -> attempts.merge(key, task.getId(), Long::min);
                case Executing -> {
                    executing.add(task.getId());
                    attempts.merge(key, task.getId(), Long::min);
                }
            }
        }
        attempts.keySet().removeAll(completed);
        if (attempts.isEmpty()) return new PaymentReview(Map.of(), List.of());
        var paid = new LinkedHashMap<Long, PaymentTransactionEntity>();
        var pending = new ArrayList<Long>();
        for (var transaction : payments.findAllById(attempts.keySet())) {
            var taskId = attempts.get(transaction.getKey());
            if (transaction.getStatus() == XBezahldienstStatus.PAYED) {
                paid.put(taskId, transaction);
            } else if (transaction.getStatus() == XBezahldienstStatus.INITIAL && transaction.getPaymentInformation() != null
                    && !executing.contains(taskId)) {
                // A deadline ends the task, but a payment already started at the provider can still succeed. Without
                // payment information, nobody has received the address of the payment page.
                pending.add(taskId);
            }
        }
        pending.sort(Long::compareTo);
        return new PaymentReview(paid, pending);
    }

    /** Only for tasks already visible to this participant. The download checks identity and ownership again. */
    public boolean hasPaymentConfirmation(@Nonnull ProcessInstanceEntity instance, @Nonnull ProcessInstanceTaskEntity task) {
        var key = transactionKey(task);
        return key != null && payments.findById(key)
                .filter(transaction -> transaction.getStatus() == XBezahldienstStatus.PAYED)
                .filter(transaction -> config.createUrl("/process/", instance.getAccessKey(), "tasks", task.getAccessKey())
                        .equals(transaction.getRedirectUrl())).isPresent();
    }

    @Nullable
    private static String transactionKey(@Nonnull ProcessInstanceTaskEntity task) {
        var data = task.getRuntimeData();
        var key = data == null ? null : data.get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY);
        return key == null ? null : key.toString();
    }
}
