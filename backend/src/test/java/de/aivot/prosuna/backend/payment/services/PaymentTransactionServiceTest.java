package de.aivot.prosuna.backend.payment.services;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.PaymentTransactionChangeListener;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.plugins.form.v1.services.FormPaymentTransactionChangeListener;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PaymentTransactionServiceTest {
    private static final String ORIGINAL_TIMESTAMP = "2026-10-08T11:42:14.181Z";
    private static final String CORRECTED_TIMESTAMP = "2026-10-08T09:42:14.181Z";
    private static final String REQUEST_TIMESTAMP = "2026-10-08T09:40:00Z";

    private final PaymentTransactionRepository repository = mock(PaymentTransactionRepository.class);
    private final PaymentProviderDefinitionsService definitions = mock(PaymentProviderDefinitionsService.class);
    private final PaymentProviderRepository providers = mock(PaymentProviderRepository.class);
    private final PaymentProviderConfigurationService configuration = mock(PaymentProviderConfigurationService.class);
    private final PaymentProviderDefinition definition = mock(PaymentProviderDefinition.class);
    private final PaymentTransactionChangeListener listener = mock(PaymentTransactionChangeListener.class);
    private final DerivedRuntimeElementData derivedConfiguration = mock(DerivedRuntimeElementData.class);
    private final PaymentProviderEntity provider = new PaymentProviderEntity()
            .setKey(UUID.randomUUID())
            .setPaymentProviderDefinitionKey("test-provider")
            .setPaymentProviderDefinitionVersion(1);
    private final AtomicInteger completion = new AtomicInteger(-1);

    private PaymentTransactionService service;
    private DataSourceTransactionManager transactionManager;

    @BeforeEach
    void setUp() throws Exception {
        when(definitions.getProviderDefinition("test-provider", 1)).thenReturn(Optional.of(definition));
        when(providers.findById(provider.getKey())).thenReturn(Optional.of(provider));
        when(configuration.deriveConfiguration(provider, definition)).thenReturn(derivedConfiguration);
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        transactionManager = new DataSourceTransactionManager(source);
        service = new PaymentTransactionService(
                List.of(listener), mock(ProsunaConfig.class), repository, mock(AuditService.class, RETURNS_DEEP_STUBS),
                definitions, providers, configuration, transactionManager,
                new SimpleMeterRegistry()
        );
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = CORRECTED_TIMESTAMP)
    void correctsTimestampBeforeSavingNewTransaction(String correctedTimestamp) throws Exception {
        var prepared = preparedTransaction();
        var request = prepared.getPaymentRequest();
        var response = providerResponse(XBezahldienstStatus.INITIAL);
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.of(prepared));
        when(definition.initiatePayment(provider, derivedConfiguration, request)).thenReturn(response);
        when(definition.fixTransactionTimestamp(ORIGINAL_TIMESTAMP)).thenReturn(correctedTimestamp);
        assertTimestampWhenSaved(correctedTimestamp, XBezahldienstStatus.INITIAL);

        var transaction = service.initiate(provider, prepared);

        assertEquals(correctedTimestamp, transaction.getPaymentInformation().getTransactionTimestamp());
        assertSame(request, transaction.getPaymentRequest());
        assertEquals(REQUEST_TIMESTAMP, request.getRequestTimestamp());
        verify(definition).fixTransactionTimestamp(ORIGINAL_TIMESTAMP);
        verify(repository).save(transaction);
        verifyNoInteractions(listener);
    }

    @Test
    void storesAPreparedPaymentWithoutAskingTheProvider() throws Exception {
        var payload = new PaymentPayload();
        var request = paymentRequest();
        when(definition.createPaymentRequest(eq(provider), eq(derivedConfiguration), eq(payload), anyString())).thenReturn(request);
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));

        var prepared = service.prepare(provider, payload, "https://example.com/return/");
        // The task decides under its lock whether the payment is needed.
        verify(repository, never()).save(any());

        service.store(prepared);

        verify(repository).save(prepared);
        assertNotNull(prepared.getKey());
        assertEquals(provider.getKey(), prepared.getPaymentProviderKey());
        assertEquals("https://example.com/return/", prepared.getRedirectUrl());
        assertSame(request, prepared.getPaymentRequest());
        assertNull(prepared.getPaymentInformation());
        assertNull(prepared.getPaymentError());
        assertEquals(XBezahldienstStatus.INITIAL, prepared.getStatus());
        verify(definition, never()).initiatePayment(any(), any(), any());
    }

    @Test
    void keepsAPaymentThatTheProviderDidNotCreateTogetherWithTheError() throws Exception {
        var row = mockRow(preparedTransaction());
        var failure = new PaymentException("Anbieter nicht erreichbar");
        when(definition.initiatePayment(any(), any(), any())).thenThrow(failure);

        assertSame(failure, assertThrows(PaymentException.class, () -> service.initiate(provider, preparedTransaction())));

        assertEquals("Anbieter nicht erreichbar", row.get().getPaymentError());
        assertNull(row.get().getPaymentInformation());
        verifyNoInteractions(listener);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theAnswerOfTheProviderDoesNotReplaceNewerState(boolean providerFails) throws Exception {
        var row = mockRow(preparedTransaction());
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            row.set(storedTransaction(XBezahldienstStatus.PAYED));
            if (providerFails) throw new PaymentException("Zeitüberschreitung");
            return providerResponse(XBezahldienstStatus.INITIAL);
        });

        if (providerFails) {
            assertThrows(PaymentException.class, () -> service.initiate(provider, preparedTransaction()));
        } else {
            assertEquals(XBezahldienstStatus.PAYED, service.initiate(provider, preparedTransaction()).getStatus());
        }

        assertEquals(storedTransaction(XBezahldienstStatus.PAYED).getPaymentInformation(), row.get().getPaymentInformation());
    }

    /** The HTTP client of most providers reports a missing answer with an unchecked exception. */
    @Test
    void recordsAnErrorIfTheProviderDoesNotAnswerInTime() throws Exception {
        var row = mockRow(preparedTransaction());
        var answered = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try (exchange) {
                answered.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            var properties = new HttpServiceProperties();
            properties.setConnectionTimeoutSeconds(5);
            properties.setReadTimeoutSeconds(1);
            var http = new HttpService(properties);
            when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
                http.post(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "{}");
                return providerResponse(XBezahldienstStatus.INITIAL);
            });

            var failure = assertThrows(PaymentException.class, () -> service.initiate(provider, preparedTransaction()));

            // The task then tells staff that the payment may exist.
            assertInstanceOf(HttpTimeoutException.class, NestedExceptionUtils.getMostSpecificCause(failure));
            assertEquals(failure.getMessage(), row.get().getPaymentError());
            assertTrue(row.get().hasError());
            assertNull(row.get().getPaymentInformation());
        } finally {
            answered.countDown();
            server.stop(0);
        }
    }

    @ParameterizedTest
    @EnumSource(value = XBezahldienstStatus.class, names = {"PAYED", "FAILED", "CANCELED"})
    void notifiesListenersIfTheFirstAnswerAlreadyEndsThePayment(XBezahldienstStatus status) throws Exception {
        var row = mockRow(preparedTransaction());
        when(definition.initiatePayment(any(), any(), any())).thenReturn(providerResponse(status));
        // The listener locks the instance, which can conflict with the action that ends it.
        doThrow(new IllegalStateException(new SQLException("concurrent update", "40001"))).doAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            // Whoever ends the task afterwards must already see the payment.
            assertEquals(status, row.get().getStatus());
            return null;
        }).when(listener).onChange(any());

        var transaction = service.initiate(provider, preparedTransaction());

        assertEquals(status, transaction.getStatus());
        assertFalse(row.get().isNotificationPending());
        verify(listener, times(2)).onChange(any());
    }

    /** The status query only covers open payments, so nothing else would repeat the notification. */
    @ParameterizedTest
    @ValueSource(strings = {"push", "pull", "poll"})
    void keepsTheAnswerOfTheProviderIfAListenerFailsAndNotifiesItOnceAfterItHasRecovered(String repeatedBy) throws Exception {
        var row = mockRow(preparedTransaction());
        when(definition.initiatePayment(any(), any(), any())).thenReturn(providerResponse(XBezahldienstStatus.PAYED));
        doThrow(ResponseException.internalServerError("Fehler")).when(listener).onChange(any());

        assertThrows(PaymentException.class, () -> service.initiate(provider, preparedTransaction()));

        assertEquals(XBezahldienstStatus.PAYED, row.get().getStatus());
        assertTrue(row.get().isNotificationPending());
        var data = mockCallback(repeatedBy.equals("push"), XBezahldienstStatus.PAYED);
        doNothing().when(listener).onChange(any());

        for (int i = 0; i < 2; i++) {
            if (repeatedBy.equals("poll")) service.poll();
            else service.processCallback(row.get(), data);
        }

        verify(listener, times(2)).onChange(any());
        assertEquals(XBezahldienstStatus.PAYED, row.get().getStatus());
        assertFalse(row.get().isNotificationPending());
        verify(definition).initiatePayment(any(), any(), any());
    }

    @Test
    void aNotificationThatStillFailsDoesNotKeepTheOtherPaymentsFromBeingProcessed() throws Exception {
        mockRow(storedTransaction(XBezahldienstStatus.PAYED).setNotificationPending(true));
        when(repository.findAll(any(Specification.class))).thenReturn(List.of(storedTransaction(XBezahldienstStatus.INITIAL)));
        mockCallback(false, XBezahldienstStatus.INITIAL);
        doThrow(new IllegalStateException("Fehler")).when(listener).onChange(any());

        assertDoesNotThrow(() -> service.poll());

        verify(listener).onChange(any());
        verify(definition).onPaymentResultPull(any(), any(), any());
    }

    /** The provider may have created the payment, so staff have to look for it with its request ID. */
    @ParameterizedTest
    @ValueSource(strings = {"status", "information", "answer"})
    void treatsAnAnswerWithoutAStatusLikeAMissingOne(String missing) throws Exception {
        var row = mockRow(preparedTransaction());
        var response = providerResponse(null);
        if (missing.equals("information")) response.setPaymentInformation(null);
        when(definition.initiatePayment(any(), any(), any())).thenReturn(missing.equals("answer") ? null : response);

        assertThrows(PaymentException.class, () -> service.initiate(provider, preparedTransaction()));

        assertNull(row.get().getPaymentInformation());
        assertEquals("Die Antwort des Zahlungsdienstleisters enthält keinen Zahlungsstatus.", row.get().getPaymentError());
        verifyNoInteractions(listener);
    }

    /** With an error or without a status, the payment would no longer be queried. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aResultWithoutAStatusLeavesThePaymentOpen(boolean push) throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        var data = mockCallback(push, null);

        assertThrows(PaymentException.class, () -> service.processCallback(transaction, data));

        assertEquals(XBezahldienstStatus.INITIAL, transaction.getStatus());
        assertFalse(transaction.hasError());
        verifyNoInteractions(repository, listener);
    }

    @Test
    void anUnexpectedErrorOfOnePaymentDoesNotKeepTheOthersFromBeingQueried() throws Exception {
        when(repository.findAll(any(Specification.class))).thenReturn(List.of(
                storedTransaction(XBezahldienstStatus.INITIAL), storedTransaction(XBezahldienstStatus.INITIAL)));
        when(definition.onPaymentResultPull(any(), any(), any())).thenThrow(new ResourceAccessException("timeout"));

        service.poll();

        verify(definition, times(2)).onPaymentResultPull(any(), any(), any());
        // The next query may succeed, and an error on the payment would end its queries.
        verify(repository, never()).save(any());
    }

    @Test
    void reportsAPaymentThatWasDeletedDuringTheRequest() throws Exception {
        when(definition.initiatePayment(any(), any(), any())).thenReturn(providerResponse(XBezahldienstStatus.INITIAL));
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.empty());

        assertThrows(PaymentException.class, () -> service.initiate(provider, preparedTransaction()));

        verify(repository, never()).save(any());
    }

    @Test
    void storesNoErrorIfTheTaskEndsBeforeTheProviderIsAsked() throws Exception {
        when(definition.initiatePayment(any(), any(), any()))
                .thenAnswer(call -> ExternalRequestGuard.dispatch(() -> providerResponse(XBezahldienstStatus.INITIAL)));

        try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> service.initiate(provider, preparedTransaction()));
        }

        verifyNoInteractions(repository);
    }

    /** An error on this payment would end its status queries, and saving it could undo the answer of the provider. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsAResultForAPaymentWithoutPaymentInformationAndChangesNothing(boolean push) throws Exception {
        var prepared = preparedTransaction();
        var data = mockCallback(push, XBezahldienstStatus.PAYED);

        assertThrows(PaymentException.class, () -> service.processCallback(prepared, data));

        assertNull(prepared.getPaymentError());
        verify(definition, never()).onPaymentResultPush(any(), any(), any(), any());
        verify(definition, never()).onPaymentResultPull(any(), any(), any());
        verifyNoInteractions(repository, listener);
    }

    @ParameterizedTest
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void anErrorDoesNotUndoAConfirmationStoredMeanwhile(boolean push, boolean providerKnown) throws Exception {
        var row = mockRow(storedTransaction(XBezahldienstStatus.PAYED));
        var data = mockCallback(push, XBezahldienstStatus.PAYED);
        if (providerKnown) {
            var failure = new PaymentException("Abfrage fehlgeschlagen");
            when(definition.onPaymentResultPush(any(), any(), any(), any())).thenThrow(failure);
            when(definition.onPaymentResultPull(any(), any(), any())).thenThrow(failure);
        } else {
            when(providers.findById(provider.getKey())).thenReturn(Optional.empty());
        }

        assertThrows(PaymentException.class, () -> service.processCallback(storedTransaction(XBezahldienstStatus.INITIAL), data));

        assertEquals(XBezahldienstStatus.PAYED, row.get().getStatus());
        assertTrue(row.get().hasError());
    }

    @ParameterizedTest
    @CsvSource({
            "false, 2026-10-08T09:42:14.181Z",
            "true, 2026-10-08T09:42:14.181Z",
            "false,",
            "true,"
    })
    void correctsTimestampBeforeSavingAndNotifyingOnStatusChange(boolean push, String correctedTimestamp) throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.of(transaction));
        var previousInformation = transaction.getPaymentInformation();
        var callbackData = mockCallback(push, XBezahldienstStatus.PAYED);
        when(definition.fixTransactionTimestamp(ORIGINAL_TIMESTAMP)).thenReturn(correctedTimestamp);
        assertTimestampWhenSaved(correctedTimestamp, XBezahldienstStatus.PAYED);
        doAnswer(invocation -> {
            var notified = invocation.getArgument(0, PaymentTransactionEntity.class);
            assertSame(transaction, notified);
            assertEquals(correctedTimestamp, notified.getPaymentInformation().getTransactionTimestamp());
            assertEquals(XBezahldienstStatus.PAYED, notified.getStatus());
            verify(repository).save(notified);
            return null;
        }).when(listener).onChange(any());

        service.processCallback(transaction, callbackData);

        assertEquals(CORRECTED_TIMESTAMP, previousInformation.getTransactionTimestamp());
        assertEquals(correctedTimestamp, transaction.getPaymentInformation().getTransactionTimestamp());
        assertEquals(REQUEST_TIMESTAMP, transaction.getPaymentRequest().getRequestTimestamp());
        assertNull(transaction.getPaymentError());
        verify(definition).fixTransactionTimestamp(ORIGINAL_TIMESTAMP);
        verify(listener).onChange(transaction);

        service.processCallback(transaction, callbackData);

        assertEquals(correctedTimestamp, transaction.getPaymentInformation().getTransactionTimestamp());
        verify(definition).fixTransactionTimestamp(nullable(String.class));
        verify(repository).save(transaction);
        verify(listener).onChange(transaction);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void doesNotCorrectOrSaveWhenStatusIsUnchanged(boolean push) throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.PAYED);
        var previousInformation = transaction.getPaymentInformation();
        var callbackData = mockCallback(push, XBezahldienstStatus.PAYED);

        service.processCallback(transaction, callbackData);

        assertSame(previousInformation, transaction.getPaymentInformation());
        assertEquals(CORRECTED_TIMESTAMP, previousInformation.getTransactionTimestamp());
        verify(definition, org.mockito.Mockito.never()).fixTransactionTimestamp(nullable(String.class));
        verifyNoInteractions(repository, listener);
    }

    // Listeners request follow-up work, which must commit or roll back together with the payment change.
    @Test
    void savesTheNewStatusAndNotifiesListenersInOneTransaction() throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.of(transaction));
        mockCallback(false, XBezahldienstStatus.PAYED);
        recordCompletionWhenSaved();
        doAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(listener).onChange(transaction);

        service.processCallback(transaction, null);

        var order = inOrder(repository, listener);
        order.verify(repository).save(transaction);
        order.verify(listener).onChange(transaction);
        assertEquals(TransactionSynchronization.STATUS_COMMITTED, completion.get());
    }

    @Test
    void failingListenerRollsBackTheStatusChange() throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.of(transaction));
        mockCallback(false, XBezahldienstStatus.PAYED);
        recordCompletionWhenSaved();
        doThrow(ResponseException.internalServerError("Fehler")).when(listener).onChange(transaction);

        assertThrows(PaymentException.class, () -> service.processCallback(transaction, null));

        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, completion.get());
    }

    @Test
    void joinsAnExistingTransactionSoTheCallerCanRollBackThePaymentAndListenerTogether() throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.of(transaction));
        var data = mockCallback(true, XBezahldienstStatus.PAYED);
        recordCompletionWhenSaved();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertDoesNotThrow(() -> service.processCallback(transaction, data));
            assertEquals(-1, completion.get());
            status.setRollbackOnly();
        });
        verify(listener).onChange(transaction);
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, completion.get());
    }

    @Test
    void leavesSerializationRetryToTheOwnerOfAnExistingTransaction() throws Exception {
        var data = mockCallback(true, XBezahldienstStatus.PAYED);
        when(repository.findForUpdateByKey("transaction")).thenThrow(new IllegalStateException(new SQLException("conflict", "40001")));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThrows(PaymentException.class, () -> service.processCallback(storedTransaction(XBezahldienstStatus.INITIAL), data));
            assertTrue(status.isRollbackOnly());
            status.setRollbackOnly();
        });
        verify(repository).findForUpdateByKey("transaction");
        verifyNoInteractions(listener);
    }

    @Test
    void retriesOnlyPersistenceOfVerifiedPushInAFreshTransaction() throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        var data = mockCallback(true, XBezahldienstStatus.PAYED);
        var outcomes = new ArrayList<Integer>();
        when(repository.findForUpdateByKey("transaction")).thenAnswer(call -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) { outcomes.add(status); }
            });
            return Optional.of(storedTransaction(XBezahldienstStatus.INITIAL));
        });
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        doThrow(new IllegalStateException(new SQLException("concurrent update", "40001")))
                .doNothing().when(listener).onChange(any());

        service.processCallback(transaction, data);

        assertEquals(List.of(TransactionSynchronization.STATUS_ROLLED_BACK, TransactionSynchronization.STATUS_COMMITTED), outcomes);
        assertEquals(XBezahldienstStatus.PAYED, transaction.getStatus());
        verify(definition).onPaymentResultPush(eq(provider), eq(derivedConfiguration), any(), eq(data));
        verify(definition).fixTransactionTimestamp(ORIGINAL_TIMESTAMP);
        verify(listener, times(2)).onChange(any());
    }

    @ParameterizedTest
    @CsvSource({"40001,3", "23505,1"})
    void limitsRetriesAndDoesNotRetryConstraintFailures(String state, int attempts) throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        var data = mockCallback(true, XBezahldienstStatus.PAYED);
        when(repository.findForUpdateByKey("transaction")).thenThrow(new IllegalStateException(new SQLException("failure", state)));
        assertThrows(PaymentException.class, () -> service.processCallback(transaction, data));
        verify(repository, times(attempts)).findForUpdateByKey("transaction");
        assertEquals(XBezahldienstStatus.INITIAL, transaction.getStatus());
        verifyNoInteractions(listener);
    }

    @Test
    void duplicateCallbackAfterConcurrentCommitDoesNotNotifyAgain() throws Exception {
        var data = mockCallback(true, XBezahldienstStatus.PAYED);
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.of(storedTransaction(XBezahldienstStatus.PAYED)));
        service.processCallback(storedTransaction(XBezahldienstStatus.INITIAL), data);
        verify(repository, never()).save(any());
        verifyNoInteractions(listener);
    }

    @Test
    void staleCancellationDoesNotOverwriteAConcurrentPaymentConfirmation() throws Exception {
        var data = mockCallback(true, XBezahldienstStatus.CANCELED);
        when(repository.findForUpdateByKey("transaction")).thenReturn(Optional.of(storedTransaction(XBezahldienstStatus.PAYED)));
        service.processCallback(storedTransaction(XBezahldienstStatus.INITIAL), data);
        verify(repository, never()).save(any());
        verifyNoInteractions(listener);
    }

    @Test
    void concurrentTerminationInPostgresPreservesPaymentAndRecordsExactlyOneWarning() throws Exception {
        try (var db = PostgresTestDatabase.create(); var termination = db.connect()) {
            var source = db.dataSource();
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("create table process_instances (id bigint primary key, ended boolean)");
            jdbc.execute("insert into process_instances values (17, false)");
            jdbc.execute("create table payment (status text)");
            jdbc.execute("insert into payment values ('INITIAL')");
            termination.setAutoCommit(false);
            termination.createStatement().execute("update process_instances set ended = true where id = 17");

            var instances = mock(ProcessInstanceRepository.class);
            var tasks = mock(ProcessInstanceTaskRepository.class);
            var events = mock(ProcessInstanceHistoryEventRepository.class);
            var loggers = mock(ProcessNodeExecutionLoggerFactory.class);
            var work = mock(ProcessWorkRequestService.class);
            var callback = new FormPaymentTransactionChangeListener(tasks, work, loggers, instances);
            var payments = new PaymentTransactionService(List.of(callback), mock(ProsunaConfig.class), repository,
                    mock(AuditService.class, RETURNS_DEEP_STUBS), definitions, providers, configuration,
                    new DataSourceTransactionManager(source), new SimpleMeterRegistry());
            when(repository.findForUpdateByKey("transaction")).thenAnswer(call -> {
                jdbc.execute("set transaction isolation level repeatable read");
                var status = jdbc.queryForObject("select status from payment for update", String.class);
                return Optional.of(storedTransaction(XBezahldienstStatus.valueOf(status)));
            });
            when(repository.save(any())).thenAnswer(call -> {
                var saved = call.getArgument(0, PaymentTransactionEntity.class);
                jdbc.update("update payment set status = ?", saved.getStatus().name());
                return saved;
            });
            when(tasks.findAll(any(Specification.class))).thenReturn(List.of(
                    new ProcessInstanceTaskEntity().setId(3L).setProcessInstanceId(17L).setStatus(ProcessTaskStatus.AwaitingPayment)));
            when(loggers.create(17L, 3L, null, null)).thenReturn(new ProcessNodeExecutionLogger(17L, 3L, null, null, events));
            when(instances.lockAccessById(17L)).thenAnswer(call -> {
                // Commit after the snapshot is fixed but before the locking statement. PostgreSQL now raises 40001.
                termination.commit();
                return Optional.ofNullable(jdbc.queryForObject("select id from process_instances where id = 17 for update", Long.class));
            });
            when(instances.existsByIdAndStatus(17L, ProcessInstanceStatus.Aborted)).thenAnswer(call ->
                    jdbc.queryForObject("select ended from process_instances where id = 17", Boolean.class));
            var data = mockCallback(true, XBezahldienstStatus.PAYED);
            payments.processCallback(storedTransaction(XBezahldienstStatus.INITIAL), data);
            verify(instances, times(2)).lockAccessById(17L);
            assertEquals("PAYED", jdbc.queryForObject("select status from payment", String.class));
            verify(events).save(argThat(event -> event.getMessage().contains("Erstattung")));
            verifyNoInteractions(work);
            verify(definition).onPaymentResultPush(eq(provider), eq(derivedConfiguration), any(), eq(data));
        }
    }

    @Test
    void deletesTheTransactionAndNotifiesListenersInOneTransaction() throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        doAnswer(call -> {
            recordCompletion();
            return null;
        }).when(listener).onDelete(transaction);
        doAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(repository).delete(transaction);

        service.performDelete(transaction);

        var order = inOrder(listener, repository);
        order.verify(listener).onDelete(transaction);
        order.verify(repository).delete(transaction);
        assertEquals(TransactionSynchronization.STATUS_COMMITTED, completion.get());
    }

    @Test
    void failingDeleteListenerKeepsTheTransaction() throws Exception {
        var transaction = storedTransaction(XBezahldienstStatus.INITIAL);
        doAnswer(call -> {
            recordCompletion();
            throw ResponseException.internalServerError("Fehler");
        }).when(listener).onDelete(transaction);

        var exception = assertThrows(ResponseException.class, () -> service.performDelete(transaction));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        verify(repository, never()).delete(any(PaymentTransactionEntity.class));
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, completion.get());
    }

    /** Hands out copies and rolls back like the database, so a test notices when a stale copy replaces the stored row. */
    private AtomicReference<PaymentTransactionEntity> mockRow(PaymentTransactionEntity transaction) {
        var row = new AtomicReference<>(transaction);
        when(repository.findForUpdateByKey("transaction")).thenAnswer(call -> Optional.of(new PaymentTransactionEntity()
                .setKey(row.get().getKey())
                .setPaymentProviderKey(row.get().getPaymentProviderKey())
                .setPaymentRequest(row.get().getPaymentRequest())
                .setPaymentInformation(row.get().getPaymentInformation())
                .setPaymentError(row.get().getPaymentError())
                .setNotificationPending(row.get().isNotificationPending())));
        when(repository.findAllByNotificationPendingTrue()).thenAnswer(call ->
                row.get().isNotificationPending() ? List.of(row.get()) : List.of());
        when(repository.save(any())).thenAnswer(call -> {
            var previous = row.getAndSet(call.getArgument(0));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) row.set(previous);
                }
            });
            return row.get();
        });
        return row;
    }

    private void recordCompletionWhenSaved() {
        when(repository.save(any())).thenAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            recordCompletion();
            return call.getArgument(0);
        });
    }

    private void recordCompletion() {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                completion.set(status);
            }
        });
    }

    private Map<String, Object> mockCallback(boolean push, XBezahldienstStatus status) throws Exception {
        if (push) {
            Map<String, Object> callbackData = Map.of("transactionId", "provider-transaction");
            when(definition.onPaymentResultPush(eq(provider), eq(derivedConfiguration), any(), eq(callbackData)))
                    .thenAnswer(ignored -> providerResponse(status));
            return callbackData;
        }
        when(definition.onPaymentResultPull(eq(provider), eq(derivedConfiguration), any()))
                .thenAnswer(ignored -> providerResponse(status));
        return null;
    }

    private void assertTimestampWhenSaved(String expectedTimestamp, XBezahldienstStatus expectedStatus) {
        when(repository.save(any())).thenAnswer(invocation -> {
            var transaction = invocation.getArgument(0, PaymentTransactionEntity.class);
            assertEquals(expectedTimestamp, transaction.getPaymentInformation().getTransactionTimestamp());
            assertEquals(expectedStatus, transaction.getStatus());
            assertEquals("provider-transaction", transaction.getPaymentInformation().getTransactionId());
            return transaction;
        });
    }

    private PaymentTransactionEntity storedTransaction(XBezahldienstStatus status) {
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        information.setTransactionTimestamp(CORRECTED_TIMESTAMP);
        return new PaymentTransactionEntity()
                .setKey("transaction")
                .setPaymentProviderKey(provider.getKey())
                .setPaymentRequest(paymentRequest())
                .setPaymentInformation(information);
    }

    private PaymentTransactionEntity preparedTransaction() {
        return storedTransaction(XBezahldienstStatus.INITIAL).setPaymentInformation(null);
    }

    private static XBezahldienstePaymentRequest paymentRequest() {
        var request = new XBezahldienstePaymentRequest();
        request.setRequestTimestamp(REQUEST_TIMESTAMP);
        return request;
    }

    private static XBezahldienstePaymentTransaction providerResponse(XBezahldienstStatus status) {
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        information.setTransactionId("provider-transaction");
        information.setTransactionTimestamp(ORIGINAL_TIMESTAMP);
        var response = new XBezahldienstePaymentTransaction();
        response.setPaymentInformation(information);
        return response;
    }
}
