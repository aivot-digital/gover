package de.aivot.prosuna.backend.payment.services;

import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.DeleteEntityService;
import de.aivot.prosuna.backend.lib.services.ReadEntityService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.filters.PaymentTransactionFilter;
import de.aivot.prosuna.backend.payment.models.*;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.utils.RandomUtils;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.FilteredHostException;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Service
@EnableScheduling
public class PaymentTransactionService implements
        ReadEntityService<PaymentTransactionEntity, String>,
        DeleteEntityService<PaymentTransactionEntity, String> {
    private static final int MAX_CALLBACK_ATTEMPTS = 3;

    private final ScopedAuditService auditService;

    private final List<PaymentTransactionChangeListener> paymentTransactionChangeListeners;

    private final ProsunaConfig config;
    private final PaymentTransactionRepository paymentTransactionRepository;
    private final PaymentProviderDefinitionsService paymentProviderDefinitionsService;
    private final PaymentProviderRepository paymentProviderRepository;
    private final PaymentProviderConfigurationService paymentProviderConfigurationService;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate updateTransaction;
    private final MeterRegistry meterRegistry;

    @Autowired
    public PaymentTransactionService(
            List<PaymentTransactionChangeListener> paymentTransactionChangeListeners,
            ProsunaConfig config,
            PaymentTransactionRepository paymentTransactionRepository,
            AuditService auditService,
            PaymentProviderDefinitionsService paymentProviderDefinitionsService,
            PaymentProviderRepository paymentProviderRepository,
            PaymentProviderConfigurationService paymentProviderConfigurationService,
            PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        this.auditService = auditService.createScopedAuditService(PaymentTransactionService.class, "Zahlungen");
        this.paymentTransactionChangeListeners = paymentTransactionChangeListeners;
        this.config = config;
        this.paymentTransactionRepository = paymentTransactionRepository;
        this.paymentProviderDefinitionsService = paymentProviderDefinitionsService;
        this.paymentProviderRepository = paymentProviderRepository;
        this.paymentProviderConfigurationService = paymentProviderConfigurationService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.updateTransaction = new TransactionTemplate(transactionManager);
        // Under REPEATABLE READ, waiting for a concurrent change of the locked row would end in a serialization failure.
        this.updateTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Prepares a payment without storing it. {@link #store} must follow before {@link #initiate} asks the provider to
     * create the payment.
     *
     * @param paymentProviderEntity The payment provider the transaction should be created for
     * @param payload               The purpose, description, items and requestor of the payment
     * @param finalRedirectUrl      The URL to redirect to after the payment has been processed
     * @return The payment transaction, which is not stored yet
     * @throws PaymentException If the payment request cannot be created
     */
    @Nonnull
    public PaymentTransactionEntity prepare(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull PaymentPayload payload,
            @Nonnull String finalRedirectUrl
    ) throws PaymentException {
        var paymentProviderDefinition = requireProviderDefinition(paymentProviderEntity);

        // Prepare transaction entity
        var transactionEntity = new PaymentTransactionEntity();
        transactionEntity.setKey(RandomUtils.generateRandomString(PaymentTransactionEntity.KEY_LENGTH));
        transactionEntity.setPaymentProviderKey(paymentProviderEntity.getKey());
        transactionEntity.setRedirectUrl(finalRedirectUrl);
        transactionEntity.setCreated(Instant.now());
        transactionEntity.setUpdated(Instant.now());

        // Create initial redirect URL
        var initialRedirectUrl = config.createUrl("/api/public/payment-transaction-callback/", transactionEntity.getKey()) + "/redirect/";

        var derivedConfiguration = derivePaymentProviderConfiguration(paymentProviderEntity, paymentProviderDefinition);

        // Create and set payment request
        XBezahldienstePaymentRequest paymentRequest;
        try {
            paymentRequest = paymentProviderDefinition.createPaymentRequest(
                    paymentProviderEntity,
                    derivedConfiguration,
                    payload,
                    initialRedirectUrl
            );
        } catch (PaymentException e) {
            // Log exception and rethrow
            var metadata = new HashMap<String, Object>(Map.of(
                    "paymentProviderKey", paymentProviderEntity.getKey(),
                    "purpose", payload.getPurpose(),
                    "description", payload.getDescription(),
                    "paymentItems", payload.getPaymentItems()
            ));
            metadata.put("exceptionType", e.getClass().getName());
            auditService.create()
                    .setTriggerType("Exception")
                    .setMessage("Die Zahlungsanforderung konnte für den Zahlungsdienstleister nicht erstellt werden.")
                    .setMetadata(metadata).log();
            throw e;
        }
        return transactionEntity.setPaymentRequest(paymentRequest);
    }

    /**
     * Stores a prepared payment before its provider is asked to create it, so an interrupted request stays traceable. The
     * payment has no payment information until {@link #initiate} has stored the answer of the provider.
     */
    public void store(@Nonnull PaymentTransactionEntity prepared) {
        paymentTransactionRepository.save(prepared);
    }

    /**
     * Creates a stored payment at its provider and stores the answer. Every call can create another payment at the
     * provider, so it must not be repeated. If it fails, the payment stays stored together with the error.
     *
     * @param paymentProviderEntity The payment provider the payment was prepared for
     * @param prepared              The payment transaction passed to {@link #store}
     * @return The current payment transaction including its payment information
     * @throws PaymentException If the provider reports an error or its answer is missing or unusable
     */
    @Nonnull
    public PaymentTransactionEntity initiate(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull PaymentTransactionEntity prepared
    ) throws PaymentException {
        var paymentProviderDefinition = requireProviderDefinition(paymentProviderEntity);
        var derivedConfiguration = derivePaymentProviderConfiguration(paymentProviderEntity, paymentProviderDefinition);
        var paymentRequest = prepared.getPaymentRequest();

        XBezahldienstePaymentTransaction xBezahldienstePaymentTransaction;
        try {
            try {
                xBezahldienstePaymentTransaction = paymentProviderDefinition.initiatePayment(
                        paymentProviderEntity,
                        derivedConfiguration,
                        paymentRequest
                );
                requireStatus(xBezahldienstePaymentTransaction);
            } catch (RestClientException | FilteredHostException e) {
                // The HTTP client reports a missing answer like this. The provider may have created the payment anyway.
                throw new PaymentException(e, "Die Verbindung zum Zahlungsdienstleister ist fehlgeschlagen oder er hat nicht rechtzeitig geantwortet.");
            }
        } catch (PaymentException e) {
            // Log exception and rethrow
            var metadata = new HashMap<String, Object>();
            metadata.put("transactionKey", prepared.getKey());
            metadata.put("paymentProviderKey", paymentProviderEntity.getKey());
            metadata.put("purpose", paymentRequest.getPurpose());
            metadata.put("description", paymentRequest.getDescription());
            metadata.put("paymentItems", paymentRequest.getItems());
            metadata.put("exceptionType", e.getClass().getName());
            auditService.create()
                    .setTriggerType("Exception")
                    .setMessage("Die Zahlung konnte beim Zahlungsdienstleister nicht initialisiert werden.")
                    .setMetadata(metadata).log();
            storeError(prepared, e);
            throw e;
        }
        var paymentInformation = xBezahldienstePaymentTransaction.getPaymentInformation();
        paymentInformation.setTransactionTimestamp(
                paymentProviderDefinition.fixTransactionTimestamp(paymentInformation.getTransactionTimestamp())
        );

        var transaction = updateStored(prepared.getKey(), stored -> {
            // Anything stored meanwhile is newer than the answer to the first request.
            if (stored.getPaymentInformation() == null) {
                // The provider sends no other notification for a payment that it reports as ended at once, so this one
                // must not get lost if the listeners fail.
                stored.setPaymentInformation(paymentInformation)
                        .setNotificationPending(paymentInformation.getStatus() != XBezahldienstStatus.INITIAL);
            }
        }).orElseThrow(() -> new PaymentException(
                "Die Zahlung %s wurde gelöscht, während sie beim Zahlungsdienstleister angelegt wurde.",
                prepared.getKey()
        ));
        // The answer is already committed, so an action that ends the task from now on sees the payment. If the task has
        // ended before, the listener tells staff about it.
        deliverPendingNotification(transaction);
        return transaction;
    }

    @Nonnull
    @Override
    public Page<PaymentTransactionEntity> performList(
            @Nonnull Pageable pageable,
            @Nullable Specification<PaymentTransactionEntity> specification,
            Filter<PaymentTransactionEntity> filter) {
        return paymentTransactionRepository
                .findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<PaymentTransactionEntity> retrieve(
            @Nonnull String transactionKey
    ) {
        return paymentTransactionRepository
                .findById(transactionKey);
    }

    @Nonnull
    public Optional<PaymentTransactionEntity> retrieveByRedirectUrl(@Nonnull String redirectUrl) {
        return paymentTransactionRepository
                .findFirstByRedirectUrlOrderByCreatedDesc(redirectUrl);
    }

    @Nonnull
    @Override
    public Optional<PaymentTransactionEntity> retrieve(@Nonnull Specification<PaymentTransactionEntity> specification) {
        return paymentTransactionRepository.findOne(specification);
    }

    @Override
    public boolean exists(@Nonnull String id) {
        return paymentTransactionRepository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<PaymentTransactionEntity> specification) {
        return paymentTransactionRepository.exists(specification);
    }

    @Override
    public void performDelete(@Nonnull PaymentTransactionEntity entity) throws ResponseException {
        // Listeners request follow-up work for the deleted transaction, which commits together with the deletion.
        var failure = transactionTemplate.execute(status -> {
            for (var listener : paymentTransactionChangeListeners) {
                try {
                    listener.onDelete(entity);
                } catch (ResponseException e) {
                    status.setRollbackOnly();
                    return ResponseException.internalServerError(e, "Der Zahlungsstatus für die Zahlung %s konnte nicht weiterverarbeitet werden.", entity.getKey());
                }
            }

            paymentTransactionRepository.delete(entity);
            return null;
        });
        if (failure != null) {
            throw failure;
        }
    }

    public void processCallback(
            @Nonnull PaymentTransactionEntity transaction,
            @Nullable Map<String, Object> callbackData
    ) throws PaymentException {
        // The answer of the provider is not stored yet or was lost. Storing an error here would end the status queries
        // for this payment. GiroCheckout, which cannot be queried, repeats a notification until it is answered with
        // 200 or 400.
        if (transaction.getPaymentInformation() == null) {
            throw new PaymentException("Für die Zahlung %s liegen noch keine Zahlungsinformationen vor.", transaction.getKey());
        }

        // Fetch corresponding payment provider entity. If not found, set error and throw exception
        var provider = paymentProviderRepository
                .findById(transaction.getPaymentProviderKey())
                .orElse(null);
        if (provider == null) {
            var error = new PaymentException("Der referenzierte Zahlungsdienstleister \"%s\" konnte nicht gefunden werden.", transaction.getPaymentProviderKey());
            storeError(transaction, error);
            throw error;
        }

        // Fetch corresponding payment provider definition. If not found, set error and throw exception
        var providerDefinition = paymentProviderDefinitionsService
                .getProviderDefinition(
                        provider.getPaymentProviderDefinitionKey(),
                        provider.getPaymentProviderDefinitionVersion()
                )
                .orElse(null);
        if (providerDefinition == null) {
            var error = new PaymentException(
                    "Die Definition \"%s\" in Version %d des referenzierten Zahlungsdienstleisters \"%s\" konnte nicht gefunden werden.",
                    provider.getPaymentProviderDefinitionKey(),
                    provider.getPaymentProviderDefinitionVersion(),
                    provider.getKey()
            );
            storeError(transaction, error);
            throw error;
        }

        // Create a new transaction object with the data from the transaction entity
        var xBezahldiensteTransaction = new XBezahldienstePaymentTransaction();
        xBezahldiensteTransaction.setPaymentRequest(transaction.getPaymentRequest());
        xBezahldiensteTransaction.setPaymentInformation(transaction.getPaymentInformation());

        var derivedConfiguration = derivePaymentProviderConfiguration(provider, providerDefinition);

        // Try to check the payment status. If an error occurs, set the error message on the transaction and rethrow the exception
        XBezahldienstePaymentTransaction xBezahldiensteTransactionUpdated;
        try {
            xBezahldiensteTransactionUpdated = callbackData != null ?
                    providerDefinition
                            .onPaymentResultPush(
                                    provider,
                                    derivedConfiguration,
                                    xBezahldiensteTransaction,
                                    callbackData
                            ) :
                    providerDefinition
                            .onPaymentResultPull(
                                    provider,
                                    derivedConfiguration,
                                    xBezahldiensteTransaction
                            );
        } catch (PaymentException e) {
            storeError(transaction, e);
            throw e;
        }
        // The next query or notification may contain the status, and an error on the payment would end its queries.
        requireStatus(xBezahldiensteTransactionUpdated);

        // Check if the payment status has changed
        var originalPaymentStatus = transaction.getPaymentInformation().getStatus();
        var updatedPaymentStatus = xBezahldiensteTransactionUpdated.getPaymentInformation().getStatus();

        var paymentStatusChanged = !Objects.equals(originalPaymentStatus, updatedPaymentStatus);

        // If the payment status has changed, update the transaction and notify all listeners
        if (paymentStatusChanged) {
            var paymentInformation = xBezahldiensteTransactionUpdated.getPaymentInformation();
            paymentInformation.setTransactionTimestamp(
                    providerDefinition.fixTransactionTimestamp(paymentInformation.getTransactionTimestamp())
            );
            if (persistCallback(transaction.getKey(), originalPaymentStatus, paymentInformation)) {
                transaction.setPaymentInformation(paymentInformation);
                meterRegistry.counter("prosuna.payments", "status", String.valueOf(updatedPaymentStatus)).increment();
            }
        } else {
            deliverPendingNotification(transaction);
        }
    }

    /** Without a status, neither the task nor the status query would know that the payment is still open. */
    private static void requireStatus(@Nullable XBezahldienstePaymentTransaction answer) throws PaymentException {
        if (answer == null || answer.getPaymentInformation() == null || answer.getPaymentInformation().getStatus() == null) {
            throw new PaymentException("Die Antwort des Zahlungsdienstleisters enthält keinen Zahlungsstatus.");
        }
    }

    private void storeError(@Nonnull PaymentTransactionEntity transaction, @Nonnull PaymentException error) {
        transaction.setPaymentError(error.getMessage());
        updateStored(transaction.getKey(), stored -> stored.setPaymentError(error.getMessage()));
    }

    /**
     * Changes the current state of a payment. The entity has no version, so saving a copy that was read before a
     * provider call could undo a confirmation stored meanwhile.
     */
    @Nonnull
    private Optional<PaymentTransactionEntity> updateStored(@Nonnull String key, @Nonnull Consumer<PaymentTransactionEntity> change) {
        return Objects.requireNonNull(updateTransaction.execute(status -> paymentTransactionRepository
                .findForUpdateByKey(key)
                .map(stored -> {
                    change.accept(stored);
                    return paymentTransactionRepository.save(stored);
                })));
    }

    private boolean persistCallback(@Nonnull String key, @Nonnull XBezahldienstStatus previous,
                                    @Nonnull XBezahldienstePaymentInformation information) throws PaymentException {
        return inListenerTransaction(key, () -> {
            var stored = paymentTransactionRepository.findForUpdateByKey(key).orElse(null);
            // A concurrent callback may already have applied this result or superseded it.
            if (stored == null || stored.getStatus() == information.getStatus()
                    || (stored.getStatus() != previous && information.getStatus() != XBezahldienstStatus.PAYED)) {
                return false;
            }
            notifyListeners(paymentTransactionRepository.save(stored.setPaymentInformation(information).setNotificationPending(false)));
            return true;
        });
    }

    /** Commits together with the work of the listeners, so a repetition cannot process the same status twice. */
    private void deliverPendingNotification(@Nonnull PaymentTransactionEntity transaction) throws PaymentException {
        if (!transaction.isNotificationPending()) return;
        inListenerTransaction(transaction.getKey(), () -> {
            var stored = paymentTransactionRepository.findForUpdateByKey(transaction.getKey()).orElse(null);
            if (stored == null || !stored.isNotificationPending()) return false;
            notifyListeners(paymentTransactionRepository.save(stored.setNotificationPending(false)));
            return true;
        });
    }

    private void notifyListeners(@Nonnull PaymentTransactionEntity transaction) {
        for (var listener : paymentTransactionChangeListeners) {
            try {
                listener.onChange(transaction);
            } catch (ResponseException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }

    private boolean inListenerTransaction(@Nonnull String key, @Nonnull BooleanSupplier change) throws PaymentException {
        // The instance lock in the listener can invalidate a REPEATABLE READ snapshot. Only the owner
        // of the transaction can retry it. Keep the provider call outside the retry, including for push-only providers.
        int maxAttempts = TransactionSynchronizationManager.isActualTransactionActive() ? 1 : MAX_CALLBACK_ATTEMPTS;
        for (int attempt = 1; ; attempt++) {
            try {
                return Boolean.TRUE.equals(transactionTemplate.execute(status -> change.getAsBoolean()));
            } catch (RuntimeException exception) {
                if (attempt < maxAttempts
                        && NestedExceptionUtils.getMostSpecificCause(exception) instanceof SQLException sql
                        && "40001".equals(sql.getSQLState())) {
                    continue;
                }
                throw new PaymentException(exception, "Der Zahlungsstatus für die Zahlung %s konnte nicht weiterverarbeitet werden.", key);
            }
        }
    }

    @Scheduled(fixedRate = 15, timeUnit = TimeUnit.MINUTES)
    public void poll() {
        for (var transaction : paymentTransactionRepository.findAllByNotificationPendingTrue()) {
            try {
                deliverPendingNotification(transaction);
            } catch (PaymentException | RuntimeException e) {
                // It stays pending, so the next run repeats it.
                auditService.create()
                        .setTriggerType("Exception")
                        .setMessage("Die Zahlungstransaktion mit dem Schlüssel " + transaction.getKey() + " konnte noch nicht weiterverarbeitet werden.")
                        .setMetadata(Map.of(
                                "transactionKey", transaction.getKey(),
                                "exceptionType", e.getClass().getName()
                        )).log();
            }
        }

        var spec = PaymentTransactionFilter
                .create()
                .setStatus(XBezahldienstStatus.INITIAL)
                .setHasError(false)
                .build()
                // Without payment information, it is not known whether the provider has created the payment.
                .and((root, query, builder) -> builder.isNotNull(root.get("paymentInformation")));

        var pendingTransactions = paymentTransactionRepository
                .findAll(spec);

        for (var transactionEntity : pendingTransactions) {
            auditService.create()
                    .setTriggerType("Debug")
                    .setMessage("Der Status der Zahlungstransaktion mit dem Schlüssel " + transactionEntity.getKey() + " wird abgefragt.")
                    .setMetadata(Map.of("transactionKey", transactionEntity.getKey())).log();

            try {
                processCallback(transactionEntity, null);
            } catch (PaymentException | RuntimeException e) {
                // An unexpected error, e.g. a provider that does not answer, must not keep the other payments from being queried.
                auditService.create()
                        .setTriggerType("Exception")
                        .setMessage("Beim Abfragen der Zahlungstransaktion mit dem Schlüssel " + transactionEntity.getKey() + " ist ein Fehler aufgetreten.")
                        .setMetadata(Map.of(
                                "transactionKey", transactionEntity.getKey(),
                                "exceptionType", e.getClass().getName()
                        )).log();
                // TODO: Set error flag on transaction
            }
        }
    }

    @Nonnull
    private PaymentProviderDefinition requireProviderDefinition(@Nonnull PaymentProviderEntity paymentProviderEntity) throws PaymentException {
        return paymentProviderDefinitionsService
                .getProviderDefinition(
                        paymentProviderEntity.getPaymentProviderDefinitionKey(),
                        paymentProviderEntity.getPaymentProviderDefinitionVersion()
                )
                .orElseThrow(() -> new PaymentException(
                        "Für den Zahlungsdienstleister %s in Version %d wurde keine Definition gefunden.",
                        paymentProviderEntity.getPaymentProviderDefinitionKey(),
                        paymentProviderEntity.getPaymentProviderDefinitionVersion()
                ));
    }

    @Nonnull
    private DerivedRuntimeElementData derivePaymentProviderConfiguration(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull PaymentProviderDefinition paymentProviderDefinition
    ) throws PaymentException {
        try {
            return paymentProviderConfigurationService
                    .deriveConfiguration(paymentProviderEntity, paymentProviderDefinition);
        } catch (ResponseException e) {
            throw new PaymentException(
                    e,
                    "Die Konfiguration des Zahlungsanbieters %s (%s) konnte nicht abgeleitet werden.",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey()
            );
        }
    }
}
