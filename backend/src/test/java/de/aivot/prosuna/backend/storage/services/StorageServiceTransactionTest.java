package de.aivot.prosuna.backend.storage.services;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Stores files in real transactions, so a test sees which rows remain and when a database connection is held. */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.jpa.repositories.enabled=false",
        "spring.test.database.replace=none",
        "spring.datasource.url=jdbc:h2:mem:storage-service;NON_KEYWORDS=KEY;"
                // Like REPEATABLE READ on PostgreSQL, the default of the application (see application.yml).
                + "INIT=SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL SNAPSHOT",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"})
@ContextConfiguration(classes = StorageServiceTransactionTest.Config.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class StorageServiceTransactionTest {
    @Autowired
    private EntityManager em;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private StorageIndexItemRepository indexItems;
    @Autowired
    private AssetRepository assets;

    private final AVService avService = mock(AVService.class);
    @SuppressWarnings("unchecked")
    private final StorageProviderDefinition<Object> definition = mock(StorageProviderDefinition.class);
    private final List<String> requestsInTransaction = new ArrayList<>();
    private final List<String> requests = new ArrayList<>();
    private TransactionTemplate transaction;
    private StorageService service;

    @BeforeEach
    void setup() throws Exception {
        // Like the transaction of a process instance: its isolation level differs from the default of the service.
        transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.executeWithoutResult(status -> {
            sql("drop table if exists storage_index_items");
            sql("""
                    create table storage_index_items (
                        storage_provider_id int, storage_provider_type int, path_from_root varchar(2048), directory boolean,
                        filename varchar(255), mime_type varchar(255), size_in_bytes bigint, missing boolean,
                        metadata varchar(255), created timestamp(6) with time zone, updated timestamp(6) with time zone,
                        primary key (storage_provider_id, path_from_root)
                    )
                    """);
            sql("drop table if exists assets");
            sql("""
                    create table assets (
                        key uuid primary key, uploader_id varchar(64), is_private boolean, storage_provider_id int,
                        storage_path_from_root varchar(2048)
                    )
                    """);
        });

        var provider = new StorageProviderEntity()
                .setId(1)
                .setName("Test Provider")
                .setStorageProviderDefinitionKey("test")
                .setStorageProviderDefinitionVersion(1)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false)
                .setMaxFileSizeInBytes(0L)
                .setMetadataAttributes(List.of());
        var providers = mock(StorageProviderRepository.class);
        when(providers.findById(1)).thenReturn(Optional.of(provider));
        var definitions = mock(StorageProviderDefinitionService.class);
        when(definitions.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(definition));
        var configurations = mock(StorageProviderConfigurationService.class);
        when(configurations.mapToConfig(provider, definition)).thenReturn(new Object());
        doAnswer(call -> {
            record("scan");
            return null;
        }).when(avService).testFile(any(InputStream.class), anyString());
        when(definition.storeDocument(any(), any(), any(), any())).thenAnswer(call -> {
            record("upload");
            return new StorageDocument("/report.pdf", "report.pdf", 4L, StorageItemMetadata.empty());
        });
        service = new StorageService(
                providers,
                definitions,
                configurations,
                indexItems,
                assets,
                mock(KnownExtensionsService.class),
                avService,
                transactionManager,
                DataSize.ofMegabytes(500)
        );
    }

    @Test
    void scansAndUploadsWithoutATransactionAndThenSavesBothRows() throws Exception {
        store();

        assertEquals(List.of("scan", "upload"), requests);
        assertEquals(List.of(), requestsInTransaction);
        assertEquals(Map.of("index", 1L, "assets", 1L), storedRows());
    }

    @Test
    void savesNoIndexEntryWithoutItsAsset() {
        transaction.executeWithoutResult(status -> sql("alter table assets add constraint reject_all check (storage_provider_id > 1)"));

        assertThrows(RuntimeException.class, this::store);

        assertEquals(Map.of("index", 0L, "assets", 0L), storedRows());
    }

    @Test
    void savesBothRowsInTheTransactionOfTheCaller() {
        transaction.executeWithoutResult(status -> {
            assertStores();
            assertEquals(Map.of("index", 1L, "assets", 1L), countRows());
            status.setRollbackOnly();
        });
        assertEquals(Map.of("index", 0L, "assets", 0L), storedRows());

        transaction.executeWithoutResult(status -> assertStores());
        assertEquals(Map.of("index", 1L, "assets", 1L), storedRows());
    }

    /** The worker catches the error of an element and records the failure of its task in the same transaction. */
    @Test
    void aFailedUploadLeavesTheTransactionOfTheCallerUsable() throws Exception {
        when(definition.storeDocument(any(), any(), any(), any())).thenThrow(new IllegalStateException("connection lost"));

        transaction.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class, this::store);
            sql("insert into storage_index_items (storage_provider_id, path_from_root) values (1, '/failure')");
        });

        assertEquals(Map.of("index", 1L, "assets", 0L), storedRows());
    }

    /** The other upload changes the index entry after this one has read it, but commits only while this one waits for it. */
    @Test
    void parallelUploadsToOnePathReplaceEachOther() throws Exception {
        store();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var waiting = transaction.execute(status -> {
                assertStores();
                em.flush();
                var upload = executor.submit(() -> {
                    store();
                    return null;
                });
                await().pollInSameThread().until(() -> upload.isDone() || (Boolean) em.createNativeQuery(
                        "select exists (select 1 from information_schema.sessions where blocker_id is not null)").getSingleResult());
                assertFalse(upload.isDone());
                return upload;
            });
            waiting.get(10, TimeUnit.SECONDS);
        }

        assertEquals(Map.of("index", 1L, "assets", 1L), storedRows());
    }

    private void record(String request) {
        requests.add(request);
        if (TransactionSynchronizationManager.isActualTransactionActive()) requestsInTransaction.add(request);
    }

    private void store() throws ResponseException {
        service.storeDocument(1, "/report.pdf", new byte[4], StorageItemMetadata.empty());
    }

    private void assertStores() {
        try {
            store();
        } catch (ResponseException exception) {
            throw new AssertionError(exception);
        }
    }

    private Map<String, Long> storedRows() {
        return transaction.execute(status -> countRows());
    }

    private Map<String, Long> countRows() {
        em.flush();
        return Map.of(
                "index", (Long) em.createNativeQuery("select count(*) from storage_index_items").getSingleResult(),
                "assets", (Long) em.createNativeQuery("select count(*) from assets").getSingleResult()
        );
    }

    private void sql(String statement) {
        em.createNativeQuery(statement).executeUpdate();
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    @EnableJpaRepositories(basePackageClasses = {StorageIndexItemRepository.class, AssetRepository.class})
    static class Config {
        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
