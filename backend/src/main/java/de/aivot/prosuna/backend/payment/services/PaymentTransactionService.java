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
import org.springframework.core.NestedExceptionUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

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
    }

    /**
     * Create a new payment transaction.
     * A payment transaction is only saved, when the payment request was successfully created and the payment process was successfully initiated.
     * Otherwise, a PaymentException is logged and thrown.
     *
     * @param paymentProviderEntity The payment provider the transaction should be created for
     * @param purpose               The purpose of the payment
     * @param description           The description of the payment
     * @param finalRedirectUrl      The URL to redirect to after the payment has been processed
     * @param paymentItems          The items to be paid
     * @return The created payment transaction
     * @throws PaymentException If an error occurs during the payment process
     */
    @Nonnull
    public PaymentTransactionEntity create(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull PaymentPayload payload,
            @Nonnull String finalRedirectUrl
    ) throws PaymentException {
        // Fetch corresponding payment provider definition
        var paymentProviderDefinition = paymentProviderDefinitionsService
                .getProviderDefinition(
                        paymentProviderEntity.getPaymentProviderDefinitionKey(),
                        paymentProviderEntity.getPaymentProviderDefinitionVersion()
                )
                .orElseThrow(() -> new PaymentException(
                        "Für den Zahlungsdienstleister %s in Version %d wurde keine Definition gefunden.",
                        paymentProviderEntity.getPaymentProviderDefinitionKey(),
                        paymentProviderEntity.getPaymentProviderDefinitionVersion()
                ));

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
        transactionEntity.setPaymentRequest(paymentRequest);

        // Initiate and set payment
        XBezahldienstePaymentTransaction xBezahldienstePaymentTransaction;
        try {
            xBezahldienstePaymentTransaction = paymentProviderDefinition.initiatePayment(
                    paymentProviderEntity,
                    derivedConfiguration,
                    transactionEntity.getPaymentRequest()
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
                    .setMessage("Die Zahlung konnte beim Zahlungsdienstleister nicht initialisiert werden.")
                    .setMetadata(metadata).log();
            throw e;
        }
        var paymentInformation = xBezahldienstePaymentTransaction.getPaymentInformation();
        paymentInformation.setTransactionTimestamp(
                paymentProviderDefinition.fixTransactionTimestamp(paymentInformation.getTransactionTimestamp())
        );
        transactionEntity.setPaymentInformation(paymentInformation);

        return paymentTransactionRepository.save(transactionEntity);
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
        // Fetch corresponding payment provider entity. If not found, set error and throw exception
        var provider = paymentProviderRepository
                .findById(transaction.getPaymentProviderKey())
                .orElse(null);
        if (provider == null) {
            var error = new PaymentException("Der referenzierte Zahlungsdienstleister \"%s\" konnte nicht gefunden werden.", transaction.getPaymentProviderKey());
            transaction.setPaymentError(error.getMessage());
            paymentTransactionRepository.save(transaction);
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
            transaction.setPaymentError(error.getMessage());
            paymentTransactionRepository.save(transaction);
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
            transaction.setPaymentError(e.getMessage());
            paymentTransactionRepository.save(transaction);
            throw e;
        }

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
        }
    }

    private boolean persistCallback(@Nonnull String key, @Nonnull XBezahldienstStatus previous,
                                    @Nonnull XBezahldienstePaymentInformation information) throws PaymentException {
        // The instance lock in the listener can invalidate a REPEATABLE READ snapshot. Only the owner
        // of the transaction can retry it. Keep the provider call outside the retry, including for push-only providers.
        int maxAttempts = TransactionSynchronizationManager.isActualTransactionActive() ? 1 : MAX_CALLBACK_ATTEMPTS;
        for (int attempt = 1; ; attempt++) {
            try {
                return Boolean.TRUE.equals(transactionTemplate.execute(status -> {
                    var stored = paymentTransactionRepository.findForUpdateByKey(key).orElse(null);
                    // A concurrent callback may already have applied this result or superseded it.
                    if (stored == null || stored.getStatus() == information.getStatus()
                            || (stored.getStatus() != previous && information.getStatus() != XBezahldienstStatus.PAYED)) {
                        return false;
                    }
                    var updated = paymentTransactionRepository.save(stored.setPaymentInformation(information));
                    for (var listener : paymentTransactionChangeListeners) {
                        try {
                            listener.onChange(updated);
                        } catch (ResponseException exception) {
                            throw new IllegalStateException(exception);
                        }
                    }
                    return true;
                }));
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
        var spec = PaymentTransactionFilter
                .create()
                .setStatus(XBezahldienstStatus.INITIAL)
                .setHasError(false)
                .build();

        var pendingTransactions = paymentTransactionRepository
                .findAll(spec);

        for (var transactionEntity : pendingTransactions) {
            auditService.create()
                    .setTriggerType("Debug")
                    .setMessage("Der Status der Zahlungstransaktion mit dem Schlüssel " + transactionEntity.getKey() + " wird abgefragt.")
                    .setMetadata(Map.of("transactionKey", transactionEntity.getKey())).log();

            try {
                processCallback(transactionEntity, null);
            } catch (PaymentException e) {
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
