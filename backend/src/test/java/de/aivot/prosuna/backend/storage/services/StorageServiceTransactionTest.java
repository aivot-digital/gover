package de.aivot.prosuna.backend.storage.services;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntity;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.models.StorageProviderMetadataAttribute;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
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
    private final List<String> requestsInTransaction = new CopyOnWriteArrayList<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    // The file that the provider holds. Every upload replaces it.
    private final AtomicReference<StorageDocument> stored = new AtomicReference<>();
    private volatile LongConsumer afterUpload = size -> {};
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
                .setMetadataAttributes(List.of(new StorageProviderMetadataAttribute().setKey("author").setLabel("Author")));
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
        when(definition.getSupportsMetadataAttributes()).thenReturn(true);
        when(definition.resolveDocumentPath(anyString())).thenCallRealMethod();
        when(definition.storeDocument(any(), any(), any(), any())).thenAnswer(call -> {
            record("upload");
            var document = new StorageDocument("/report.pdf", "report.pdf", (long) call.<InputStream>getArgument(2).readAllBytes().length, call.getArgument(3));
            stored.set(document);
            afterUpload.accept(document.getSizeInBytes());
            return document;
        });
        when(definition.retrieveDocument(any(), anyString())).thenAnswer(call -> {
            record("read");
            return Optional.ofNullable(stored.get());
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
        doThrow(new IllegalStateException("connection lost")).when(definition).storeDocument(any(), any(), any(), any());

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

    /** The first upload returns only after another one has replaced its file, so its metadata is outdated by then. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theIndexDescribesTheFileOfTheLastUpload(boolean replacesAFile) throws Exception {
        if (replacesAFile) store();
        requests.clear();
        try (var executor = Executors.newSingleThreadExecutor()) {
            afterUpload = size -> {
                if (size != 7) return;
                try {
                    executor.submit(() -> service.storeDocument(1, "/report.pdf", new byte[21], metadata("Erika"))).get(10, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            };
            var overtaken = service.storeDocument(1, "/report.pdf", new byte[7], metadata("Max"));
            assertEquals(7L, overtaken.getSizeInBytes());
        }

        assertEquals(List.of("scan", "upload", "scan", "upload", "read"), requests);
        assertEquals(List.of(), requestsInTransaction);
        assertEquals(Map.of("index", 1L, "assets", 1L), storedRows());
        var item = indexItems.findAll().getFirst();
        assertEquals(21L, item.getSizeInBytes());
        assertEquals(metadata("Erika"), item.getMetadata());
    }

    /** The file remains at the provider, so its entry must be correct even if nobody waits for the upload anymore. */
    @Test
    void theIndexIsCorrectedAlthoughTheTaskOfTheUploadHasEndedMeanwhile() throws Exception {
        var ended = new AtomicBoolean();
        afterUpload = size -> {
            if (size != 7) return;
            CompletableFuture.runAsync(() -> assertStores(21)).join();
            ended.set(true);
        };
        doAnswer(call -> {
            ExternalRequestGuard.beforeDispatch();
            return Optional.of(stored.get());
        }).when(definition).retrieveDocument(any(), anyString());

        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (ended.get()) return false;
            request.run();
            return true;
        })) {
            service.storeDocument(1, "/report.pdf", new byte[7], StorageItemMetadata.empty());
        }

        assertEquals(21L, indexItems.findAll().getFirst().getSizeInBytes());
    }

    /** Another upload can replace the file again while its current state is read. */
    @Test
    void theIndexIsReadAgainIfTheFileIsReplacedMeanwhile() throws Exception {
        afterUpload = size -> {
            if (size == 7) assertStores(21);
        };
        doAnswer(call -> {
            record("read");
            var document = stored.get();
            if (document.getSizeInBytes() == 21) assertStores(30);
            return Optional.of(document);
        }).when(definition).retrieveDocument(any(), anyString());

        service.storeDocument(1, "/report.pdf", new byte[7], StorageItemMetadata.empty());

        assertEquals(List.of("scan", "upload", "scan", "upload", "read", "scan", "upload", "read"), requests);
        assertEquals(30L, indexItems.findAll().getFirst().getSizeInBytes());
    }

    /** A plugin that changes file names without saying so before the upload must not leave a wrong entry, either. */
    @Test
    void indexesTheFileUnderThePathOfTheProvider() throws Exception {
        when(definition.resolveDocumentPath(anyString())).thenReturn("/requested.pdf");

        store();
        store();

        assertEquals(List.of("/report.pdf"), indexItems.findAll().stream().map(StorageIndexItemEntity::getPathFromRoot).toList());
        assertEquals(List.of("scan", "upload", "read", "scan", "upload", "read"), requests);
    }

    private static StorageItemMetadata metadata(String author) {
        var metadata = StorageItemMetadata.empty();
        metadata.put("author", author);
        return metadata;
    }

    private void record(String request) {
        requests.add(request);
        if (TransactionSynchronizationManager.isActualTransactionActive()) requestsInTransaction.add(request);
    }

    private void store() throws ResponseException {
        service.storeDocument(1, "/report.pdf", new byte[4], StorageItemMetadata.empty());
    }

    private void assertStores() {
        assertStores(4);
    }

    private void assertStores(int size) {
        try {
            service.storeDocument(1, "/report.pdf", new byte[size], StorageItemMetadata.empty());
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
