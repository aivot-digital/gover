package de.aivot.prosuna.backend.storage.services;

import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.storage.enums.StorageProviderStatus;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.InputStream;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An upload locks its index entry and the provider. Only PostgreSQL shows whether others lock both in another order. */
@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false", "spring.test.database.replace=none"})
@ContextConfiguration(classes = StorageIndexLockPostgresTest.Config.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
@Timeout(60)
class StorageIndexLockPostgresTest {
    private static final int PROVIDER_ID = -1;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private StorageProviderRepository storedProviders;
    @Autowired
    private StorageIndexItemRepository indexItems;
    @Autowired
    private AssetRepository assets;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    // The file that the provider holds.
    private final AtomicReference<StorageDocument> stored = new AtomicReference<>(document(7));
    private StorageProviderRepository providers;
    private StorageService uploads;
    private StorageSyncService synchronizations;

    @BeforeEach
    void setup() throws Exception {
        jdbc.update("delete from storage_providers where id = ?", PROVIDER_ID);
        jdbc.update("""
                insert into storage_providers (id, storage_provider_definition_key, storage_provider_definition_version, name, description, type, status)
                values (?, 'test', 1, 'Test', '', 0, ?)
                """, PROVIDER_ID, StorageProviderStatus.SyncPending.ordinal());
        jdbc.update("""
                insert into storage_index_items (storage_provider_id, storage_provider_type, path_from_root, directory, filename, size_in_bytes, metadata)
                values (?, 0, '/a.pdf', false, 'a.pdf', 3, '{}')
                """, PROVIDER_ID);

        providers = mock(StorageProviderRepository.class, AdditionalAnswers.delegatesTo(storedProviders));
        @SuppressWarnings("unchecked")
        StorageProviderDefinition<Object> definition = mock(StorageProviderDefinition.class);
        when(definition.resolveDocumentPath(anyString())).thenCallRealMethod();
        when(definition.storeDocument(any(), any(), any(), any())).thenAnswer(call -> {
            stored.set(document(call.<InputStream>getArgument(2).readAllBytes().length));
            return stored.get();
        });
        when(definition.retrieveDocument(any(), anyString())).thenAnswer(call -> Optional.of(stored.get()));
        when(definition.rootFolder(any(), anyBoolean())).thenAnswer(call ->
                new StorageFolder("/", "/", List.of(), List.of(stored.get()), true));
        var definitions = mock(StorageProviderDefinitionService.class);
        when(definitions.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(definition));
        var configurations = mock(StorageProviderConfigurationService.class);
        when(configurations.mapToConfig(any(), any())).thenReturn(new Object());
        var extensions = mock(KnownExtensionsService.class);
        uploads = new StorageService(providers, definitions, configurations, indexItems, assets, extensions, mock(AVService.class),
                transactionManager, DataSize.ofMegabytes(500));
        synchronizations = new StorageSyncService(extensions, providers, definitions, configurations, indexItems, assets,
                transactionManager, new SimpleMeterRegistry());
    }

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    /** The synchronization has changed the same entry and is about to commit. */
    @Test
    void anUploadAndASynchronizationWaitForEachOtherInTheSameOrder() throws Exception {
        var upload = new AtomicReference<Future<?>>();
        doAnswer(call -> {
            var provider = storedProviders.findByIdForUpdate(call.getArgument(0));
            upload.set(executor.submit(() -> uploads.storeDocument(PROVIDER_ID, "/a.pdf", new byte[21], StorageItemMetadata.empty())));
            awaitLock(upload.get());
            return provider;
        }).when(providers).findByIdForUpdate(any());

        assertFalse(synchronizations.syncRequestedStorageProvider(PROVIDER_ID, Instant.EPOCH));
        upload.get().get();

        // The upload waited for the index entry. If it had waited for the provider, PostgreSQL would have ended one of the two.
        verify(providers, times(1)).findLockVersionForShare(PROVIDER_ID);
        assertEquals(StorageProviderStatus.Synced, storedProviders.findById(PROVIDER_ID).orElseThrow().getStatus());
        assertEquals(Map.of("size_in_bytes", 21L, "missing", false),
                jdbc.queryForMap("select size_in_bytes, missing from storage_index_items where path_from_root = '/a.pdf'"));
    }

    /** A deletion locks the provider before the database removes its entries, so PostgreSQL has to end one of the two. */
    @Test
    void anUploadReportsThatItsProviderWasDeletedMeanwhile() throws Exception {
        var deletion = new AtomicReference<Future<?>>();
        doAnswer(call -> {
            if (deletion.get() == null) {
                deletion.set(executor.submit(() -> jdbc.update("delete from storage_providers where id = ?", PROVIDER_ID)));
                awaitLock(deletion.get());
                // Each transaction looks for a deadlock once, after waiting for a second. From then on, only the upload can find it.
                Thread.sleep(1500);
            }
            return storedProviders.findLockVersionForShare(call.getArgument(0));
        }).when(providers).findLockVersionForShare(any());

        var upload = executor.submit(() -> uploads.storeDocument(PROVIDER_ID, "/a.pdf", new byte[21], StorageItemMetadata.empty()));

        var failure = assertInstanceOf(ResponseException.class, assertThrows(ExecutionException.class, upload::get).getCause());
        assertEquals("Der Speicheranbieter mit der ID -1 konnte nicht gefunden werden.", failure.getTitle());
        assertEquals(1, deletion.get().get());
    }

    /** Waits until another transaction blocks the call. */
    private void awaitLock(Future<?> call) {
        await().pollInSameThread().until(() -> call.isDone() || Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from pg_stat_activity where datname = current_database() and wait_event_type = 'Lock')", Boolean.class)));
        assertFalse(call.isDone());
    }

    private static StorageDocument document(long size) {
        return new StorageDocument("/a.pdf", "a.pdf", size, StorageItemMetadata.empty());
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    @EnableJpaRepositories(basePackageClasses = {StorageIndexItemRepository.class, AssetRepository.class})
    static class Config {
        @Bean
        PostgresTestDatabase database() throws SQLException {
            return PostgresTestDatabase.create();
        }

        @Bean
        DataSource dataSource(PostgresTestDatabase database) {
            database.migrate(null);
            var source = (DriverManagerDataSource) database.dataSource();
            var properties = new Properties();
            // Like the connection URL in application.yml.
            properties.setProperty("stringtype", "unspecified");
            source.setConnectionProperties(properties);
            return source;
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
