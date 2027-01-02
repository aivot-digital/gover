package de.aivot.prosuna.backend.payment.services;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.filters.PaymentTransactionFilter;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.PaymentTransactionChangeListener;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Covers what other transactions see and change while a payment provider is being asked. */
@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.test.database.replace=none"})
@ContextConfiguration(classes = PaymentTransactionPostgresTest.Config.class)
@DirtiesContext
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Timeout(60)
class PaymentTransactionPostgresTest {
    @Autowired private PostgresTestDatabase database;
    @Autowired private HikariDataSource pool;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private PaymentTransactionRepository repository;

    private final PaymentProviderDefinition definition = mock(PaymentProviderDefinition.class);
    private final PaymentTransactionChangeListener listener = mock(PaymentTransactionChangeListener.class);
    private final PaymentProviderEntity provider = new PaymentProviderEntity().setKey(UUID.randomUUID())
            .setPaymentProviderDefinitionKey("test").setPaymentProviderDefinitionVersion(1);
    private PaymentTransactionService service;

    @BeforeEach
    void setup() throws Exception {
        new JdbcTemplate(database.dataSource()).update("insert into payment_providers " +
                "(key, payment_provider_definition_key, name, description, config) values (?, 'test', 'Test', '', '{}')", provider.getKey());
        var definitions = mock(PaymentProviderDefinitionsService.class);
        when(definitions.getProviderDefinition("test", 1)).thenReturn(Optional.of(definition));
        var providers = mock(PaymentProviderRepository.class);
        when(providers.findById(provider.getKey())).thenReturn(Optional.of(provider));
        var configuration = mock(PaymentProviderConfigurationService.class);
        when(configuration.deriveConfiguration(any(), any())).thenReturn(DerivedRuntimeElementData.empty());
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenReturn(new XBezahldienstePaymentRequest());
        service = new PaymentTransactionService(List.of(listener), mock(ProsunaConfig.class), repository,
                mock(AuditService.class, RETURNS_DEEP_STUBS), definitions, providers, configuration, transactions,
                new SimpleMeterRegistry());
    }

    @Test
    void resultsAreOnlyAcceptedOnceTheAnswerOfTheProviderIsStored() throws Exception {
        when(definition.onPaymentResultPull(any(), any(), any())).thenAnswer(call -> answer(XBezahldienstStatus.PAYED));
        when(definition.onPaymentResultPush(any(), any(), any(), any())).thenAnswer(call -> answer(XBezahldienstStatus.PAYED));
        var prepared = storedPayment();
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
            var stored = repository.findById(prepared.getKey()).orElseThrow();
            assertNull(stored.getPaymentInformation());
            assertThrows(PaymentException.class, () -> service.processCallback(stored, Map.of("result", "paid")));
            service.poll();
            return answer(XBezahldienstStatus.INITIAL);
        });

        service.initiate(provider, prepared);

        verify(definition, never()).onPaymentResultPull(any(), any(), any());
        verify(definition, never()).onPaymentResultPush(any(), any(), any(), any());
        verifyNoInteractions(listener);
        var pending = repository.findById(prepared.getKey()).orElseThrow();
        assertEquals("provider-id", pending.getPaymentInformation().getTransactionId());
        assertNull(pending.getPaymentError());

        service.poll();

        assertEquals(XBezahldienstStatus.PAYED, repository.findById(prepared.getKey()).orElseThrow().getStatus());
        verify(listener).onChange(any());
    }

    /**
     * Storing a payment checks its reference to the provider. Unlike for process instances, nobody locks these rows for
     * that check, so a change after the snapshot was taken does not matter even under REPEATABLE READ.
     */
    @Test
    void aPaymentIsStoredAlthoughItsProviderChangesMeanwhile() throws Exception {
        var key = new TransactionTemplate(transactions).execute(status -> {
            repository.count();
            new JdbcTemplate(database.dataSource()).update("update payment_providers set description = 'Neu' where key = ?", provider.getKey());
            try {
                return repository.saveAndFlush(storedPayment()).getKey();
            } catch (PaymentException exception) {
                throw new IllegalStateException(exception);
            }
        });

        assertTrue(repository.existsById(key));
    }

    /** Elements that run in the instance transaction keep the payment exactly if that transaction commits. */
    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void theSurroundingTransactionDecidesWhetherThePaymentIsKept(boolean providerFails, boolean rollsBack) throws Exception {
        if (providerFails) {
            when(definition.initiatePayment(any(), any(), any())).thenThrow(new PaymentException("Anbieter nicht erreichbar"));
        } else {
            when(definition.initiatePayment(any(), any(), any())).thenReturn(answer(XBezahldienstStatus.INITIAL));
        }

        var key = new TransactionTemplate(transactions).execute(status -> {
            if (rollsBack) status.setRollbackOnly();
            PaymentTransactionEntity prepared = null;
            try {
                prepared = storedPayment();
                assertEquals("provider-id", service.initiate(provider, prepared).getPaymentInformation().getTransactionId());
            } catch (PaymentException exception) {
                assertTrue(providerFails);
            }
            return prepared.getKey();
        });

        var stored = repository.findById(key);
        assertEquals(rollsBack, stored.isEmpty());
        stored.ifPresent(transaction -> {
            assertEquals(providerFails, transaction.getPaymentInformation() == null);
            assertEquals(providerFails ? "Anbieter nicht erreichbar" : null, transaction.getPaymentError());
        });
    }

    @Test
    void anErrorWaitsForAConcurrentConfirmationAndKeepsIt() throws Exception {
        when(definition.initiatePayment(any(), any(), any())).thenReturn(answer(XBezahldienstStatus.INITIAL));
        var transaction = service.initiate(provider, storedPayment());
        var observer = new JdbcTemplate(database.dataSource());
        try (var confirmation = database.connect()) {
            confirmation.setAutoCommit(false);
            var commit = new CompletableFuture<Void>();
            when(definition.onPaymentResultPull(any(), any(), any())).thenAnswer(call -> {
                confirmation.createStatement().execute("update payment_transactions set payment_information = " +
                        "jsonb_set(payment_information, '{status}', '\"PAYED\"') where key = '" + transaction.getKey() + "'");
                commit.completeAsync(() -> {
                    await().until(() -> observer.queryForObject("select count(*) from pg_stat_activity " +
                            "where datname = current_database() and wait_event_type = 'Lock'", Integer.class) > 0);
                    try {
                        confirmation.commit();
                    } catch (SQLException exception) {
                        throw new IllegalStateException(exception);
                    }
                    return null;
                });
                throw new PaymentException("Abfrage fehlgeschlagen");
            });

            var failure = assertThrows(PaymentException.class, () -> service.processCallback(transaction, null));

            assertEquals("Abfrage fehlgeschlagen", failure.getMessage());
            commit.join();
        }
        var stored = repository.findById(transaction.getKey()).orElseThrow();
        assertEquals(XBezahldienstStatus.PAYED, stored.getStatus());
        assertEquals("Abfrage fehlgeschlagen", stored.getPaymentError());
    }

    /** Staff have to look for such a payment at the provider, but polling its status would only fail. */
    @Test
    void listsAPaymentWithoutAnAnswerAsInitialButDoesNotPollIt() throws Exception {
        var unanswered = storedPayment().getKey();
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> answer(XBezahldienstStatus.INITIAL));
        var initial = service.initiate(provider, storedPayment()).getKey();
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> answer(XBezahldienstStatus.PAYED));
        var paid = service.initiate(provider, storedPayment()).getKey();

        assertEquals(Set.of(unanswered, initial), keysWithStatus(XBezahldienstStatus.INITIAL));
        assertEquals(Set.of(paid), keysWithStatus(XBezahldienstStatus.PAYED));
        assertEquals(Set.of(unanswered, initial, paid), keysWithStatus(null));

        when(definition.onPaymentResultPull(any(), any(), any())).thenAnswer(call -> answer(XBezahldienstStatus.CANCELED));
        service.poll();
        verify(definition).onPaymentResultPull(any(), any(), any());
        assertEquals(Set.of(unanswered), keysWithStatus(XBezahldienstStatus.INITIAL));
        assertEquals(Set.of(initial), keysWithStatus(XBezahldienstStatus.CANCELED));
        assertNull(repository.findById(unanswered).orElseThrow().getPaymentError());
    }

    /** The work of the listener and the end of the pending notification only count together. */
    @Test
    void aFailedNotificationStaysPendingUntilTheListenerHasProcessedIt() throws Exception {
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> answer(XBezahldienstStatus.PAYED));
        doThrow(new IllegalStateException("Fehler")).when(listener).onChange(any());
        var key = storedPayment().getKey();
        assertThrows(PaymentException.class, () -> service.initiate(provider, repository.findById(key).orElseThrow()));
        service.poll();
        assertEquals(XBezahldienstStatus.PAYED, repository.findById(key).orElseThrow().getStatus());
        assertEquals(List.of(key), repository.findAllByNotificationPendingTrue().stream().map(PaymentTransactionEntity::getKey).toList());

        doNothing().when(listener).onChange(any());
        service.poll();
        service.poll();

        assertEquals(List.of(), repository.findAllByNotificationPendingTrue());
        verify(listener, times(3)).onChange(any());
        verify(definition, never()).onPaymentResultPull(any(), any(), any());
        verify(definition).initiatePayment(any(), any(), any());
    }

    private Set<String> keysWithStatus(XBezahldienstStatus status) {
        return repository.findAll(PaymentTransactionFilter.create().setPaymentProviderKey(provider.getKey()).setStatus(status).build())
                .stream().map(PaymentTransactionEntity::getKey).collect(Collectors.toSet());
    }

    private PaymentTransactionEntity storedPayment() throws PaymentException {
        var prepared = service.prepare(provider, new PaymentPayload(), "https://example.test/return");
        service.store(prepared);
        return prepared;
    }

    private static XBezahldienstePaymentTransaction answer(XBezahldienstStatus status) {
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        information.setTransactionId("provider-id");
        var transaction = new XBezahldienstePaymentTransaction();
        transaction.setPaymentInformation(information);
        return transaction;
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    @EnableJpaRepositories(basePackageClasses = PaymentTransactionRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = PaymentTransactionRepository.class))
    static class Config {
        @Bean
        PostgresTestDatabase database() throws SQLException {
            return PostgresTestDatabase.create();
        }

        /** The application's default isolation level and handling of string parameters. */
        @Bean
        HikariDataSource dataSource(PostgresTestDatabase database) {
            database.migrate(null);
            var source = (DriverManagerDataSource) database.dataSource();
            var properties = new Properties();
            properties.setProperty("stringtype", "unspecified");
            source.setConnectionProperties(properties);
            var config = new HikariConfig();
            config.setDataSource(source);
            config.setTransactionIsolation("TRANSACTION_REPEATABLE_READ");
            return new HikariDataSource(config);
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
