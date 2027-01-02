package de.aivot.prosuna.backend.storage.services;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.repositories.SystemConfigRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.v1.storage.WebDavStorageProviderDefinitionV1;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntity;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.models.StorageProviderMetadataAttribute;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
    private final AtomicReference<StorageProviderEntity> provider = new AtomicReference<>();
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

        provider.set(provider(1L));
        var providers = mock(StorageProviderRepository.class);
        when(providers.findById(1)).thenAnswer(call -> Optional.ofNullable(provider.get()));
        when(providers.findLockVersionForShare(1)).thenAnswer(call -> Optional.ofNullable(provider.get()).map(StorageProviderEntity::getLockVersion));
        var definitions = mock(StorageProviderDefinitionService.class);
        when(definitions.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(definition));
        var configurations = mock(StorageProviderConfigurationService.class);
        when(configurations.mapToConfig(any(), eq(definition))).thenAnswer(call -> "version " + call.<StorageProviderEntity>getArgument(0).getLockVersion());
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
        service = withTransactionAdvice(new StorageService(
                providers,
                definitions,
                configurations,
                indexItems,
                assets,
                mock(KnownExtensionsService.class),
                avService,
                transactionManager,
                DataSize.ofMegabytes(500)
        ));
    }

    /** Applies the annotations of the service like Spring does. */
    private StorageService withTransactionAdvice(StorageService target) {
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (StorageService) proxy.getProxy();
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
            ExternalRequestGuard.dispatch(() -> null);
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
            if (document.getSizeInBytes() == 21) CompletableFuture.runAsync(() -> assertStores(30)).join();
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

    /** The synchronization for the new configuration can be finished before the entry of this upload is saved. */
    @ParameterizedTest
    @CsvSource({"true, true, true", "true, true, false", "true, false, true", "true, false, false", "false, true, true", "false, true, false"})
    void theIndexDescribesTheCurrentPlaceIfTheProviderChangesDuringAnUpload(boolean otherPlace, boolean fileExists, boolean indexedBefore) throws Exception {
        if (indexedBefore) store();
        requests.clear();
        when(definition.shouldResync("version 1", "version 2")).thenReturn(otherPlace);
        afterUpload = size -> {
            provider.set(provider(2L));
            if (otherPlace) stored.set(fileExists ? new StorageDocument("/report.pdf", "report.pdf", 30L, metadata("Erika")) : null);
        };

        if (otherPlace) {
            assertThrows(StorageService.StorageProviderChangedException.class, () -> service.storeDocument(1, "/report.pdf", new byte[7], StorageItemMetadata.empty()));
        } else {
            service.storeDocument(1, "/report.pdf", new byte[7], StorageItemMetadata.empty());
        }

        assertEquals(List.of("scan", "upload", "read"), requests);
        assertEquals(List.of(), requestsInTransaction);
        verify(definition).retrieveDocument("version 2", "/report.pdf");
        var items = indexItems.findAll();
        assertEquals(fileExists || indexedBefore ? 1 : 0, items.size());
        if (items.isEmpty()) return;
        assertEquals(!fileExists, items.getFirst().getMissing());
        if (fileExists) assertEquals(otherPlace ? 30L : 7L, items.getFirst().getSizeInBytes());
        assertEquals(1L, storedRows().get("assets"));
    }

    @Test
    void noFolderIsIndexedIfTheProviderPointsToAnotherPlaceMeanwhile() throws Exception {
        when(definition.shouldResync("version 1", "version 2")).thenReturn(true);
        when(definition.createFolder(any(), anyString())).thenAnswer(call -> {
            provider.set(provider(2L));
            return new StorageFolder("/a/b/", "b", List.of(), List.of(), false);
        });

        assertThrows(StorageService.StorageProviderChangedException.class, () -> service.createFolder(1, "/a/b/"));
        assertEquals(0L, storedRows().get("index"));

        service.createFolder(1, "/a/b/");
        service.createFolder(1, "/a/b/");
        assertEquals(List.of("/", "/a/", "/a/b/"), indexItems.findAll().stream().map(StorageIndexItemEntity::getPathFromRoot).sorted().toList());
    }

    /** Without a saved attachment, nothing else would ever find the file again. */
    @ParameterizedTest
    @ValueSource(strings = {"moved during the upload", "moved after the upload", "deleted during the upload", "given up", "not moved"})
    void theFileOfAnAttachmentThatIsNotSavedIsDeletedWhereItWasStored(String situation) throws Exception {
        when(definition.shouldResync("version 1", "version 2")).thenReturn(true);
        when(definition.retrieveDocument(eq("version 2"), anyString())).thenReturn(Optional.empty());
        when(definition.createFolder(any(), anyString())).thenAnswer(call -> new StorageFolder(call.getArgument(1), "", List.of(), List.of(), false));
        var configuration = mock(SystemConfigRepository.class);
        when(configuration.findById(any())).thenReturn(Optional.of(new SystemConfigEntity().setValue("1")));
        var instances = mock(ProcessInstanceRepository.class);
        when(instances.findById(42L)).thenReturn(Optional.of(new ProcessInstanceEntity().setId(42L).setProcessId(7)));
        var rows = mock(ProcessInstanceAttachmentRepository.class);
        when(rows.save(any())).thenAnswer(call -> {
            if (situation.equals("moved after the upload")) provider.set(provider(2L));
            throw new IllegalStateException("The attachment cannot be saved");
        });
        afterUpload = size -> {
            switch (situation) {
                case "moved during the upload" -> provider.set(provider(2L));
                case "deleted during the upload" -> provider.set(null);
                case "given up" -> {
                    provider.set(provider(2L));
                    assertThrows(InterruptedException.class, () -> new CountDownLatch(1).await());
                    throw new IllegalStateException("interrupted");
                }
                default -> {}
            }
        };
        if (situation.equals("given up")) ReflectionTestUtils.setField(service, "storeLimit", Duration.ofMillis(300));
        var attachments = new ProcessInstanceAttachmentService(rows, service, configuration, instances, null, null, null, DataSize.ofMegabytes(1));
        var attachment = ProcessInstanceAttachmentEntity.of("Bescheid.pdf", 1, 42L, null, new byte[4]);

        assertThrows(Exception.class, () -> attachments.create(attachment));

        // The provider names the path only with its answer.
        var path = situation.equals("given up") ? "/proc-7/42/attachments/" + attachment.getKey() + ".pdf" : "/report.pdf";
        verify(definition).deleteDocument("version 1", path);
        verify(definition, times(1)).deleteDocument(any(), anyString());
        // The index describes the new place if there is one, and its synchronization marks the file as missing.
        assertEquals(situation.equals("moved after the upload"), indexItems.findAll().stream().anyMatch(item -> !item.getDirectory()));
    }

    /** The timeout of the HTTP client ends with the start of the answer, so the rest of it could be waited for forever. */
    @Test
    void readingTheCurrentStateOfAFileSharesTheLimitOfItsUpload() throws Exception {
        var reads = new AtomicInteger();
        var disconnected = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
            var path = exchange.getRequestURI().getPath();
            var answer = webDavAnswer(path);
            if (path.equals("/report.pdf") && exchange.getRequestMethod().equals("PROPFIND") && reads.incrementAndGet() == 2) {
                exchange.sendResponseHeaders(207, 0);
                try {
                    while (true) {
                        exchange.getResponseBody().write(' ');
                        exchange.getResponseBody().flush();
                        Thread.sleep(50);
                    }
                } catch (IOException | InterruptedException exception) {
                    disconnected.countDown();
                    return;
                }
            }
            exchange.sendResponseHeaders(exchange.getRequestMethod().equals("PUT") ? 201 : 207, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        useWebDav(server);
        afterUpload = size -> provider.set(provider(2L));
        ReflectionTestUtils.setField(service, "storeLimit", Duration.ofSeconds(2));

        try {
            var failure = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(StorageService.StoringAbortedException.class, this::store));

            assertEquals("Das Speichern der Datei „/report.pdf“ wurde nach 0 Minuten abgebrochen.", failure.getTitle());
            assertTrue(disconnected.await(5, TimeUnit.SECONDS));
        } finally {
            server.stop(0);
        }
        assertEquals(Map.of("index", 0L, "assets", 0L), storedRows());
    }

    private static StorageProviderEntity provider(Long lockVersion) {
        return new StorageProviderEntity()
                .setId(1)
                .setName("Test Provider")
                .setStorageProviderDefinitionKey("test")
                .setStorageProviderDefinitionVersion(1)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false)
                .setMaxFileSizeInBytes(0L)
                .setMetadataAttributes(List.of(new StorageProviderMetadataAttribute().setKey("author").setLabel("Author")))
                .setLockVersion(lockVersion);
    }

    private static StorageItemMetadata metadata(String author) {
        var metadata = StorageItemMetadata.empty();
        metadata.put("author", author);
        return metadata;
    }

    /** Every request of an element is checked, and a transaction around the upload would prevent that. */
    @Test
    void anElementStoresAFileOnAWebDavStorage() throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            received.add(exchange.getRequestMethod() + " " + path);
            exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
            var answer = webDavAnswer(path);
            exchange.sendResponseHeaders(exchange.getRequestMethod().equals("PUT") ? 201 : 207, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        useWebDav(server);

        try (var ignored = ExternalRequestGuard.startWith(request -> {
            request.run();
            return true;
        })) {
            store();
        } finally {
            server.stop(0);
        }

        assertEquals(List.of("PROPFIND /", "PUT /report.pdf", "PROPFIND /report.pdf"), received);
        assertEquals(Map.of("index", 1L, "assets", 1L), storedRows());
    }

    private static byte[] webDavAnswer(String path) {
        return """
                <d:multistatus xmlns:d="DAV:"><d:response><d:href>%s</d:href><d:propstat><d:prop>%s</d:prop></d:propstat></d:response></d:multistatus>
                """.formatted(path, path.endsWith("/") ? "<d:resourcetype><d:collection/></d:resourcetype>" : "<d:getcontentlength>4</d:getcontentlength>")
                .getBytes(StandardCharsets.UTF_8);
    }

    /** Lets the provider store and read its files on a WebDAV server. */
    private void useWebDav(HttpServer server) throws Exception {
        var secret = new SecretEntity();
        var secrets = mock(SecretService.class);
        when(secrets.retrieve(any(UUID.class))).thenReturn(Optional.of(secret));
        when(secrets.decrypt(secret)).thenReturn("password");
        var connection = new HttpServiceProperties();
        connection.setConnectionTimeoutSeconds(1);
        connection.setReadTimeoutSeconds(5);
        var webDav = new WebDavStorageProviderDefinitionV1(secrets, mock(KnownExtensionsService.class), mock(StorageProviderRepository.class), connection);
        var config = new WebDavStorageProviderDefinitionV1.Config();
        config.baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        config.basePath = "/";
        config.username = "user";
        config.passwordSecret = UUID.randomUUID().toString();
        doAnswer(call -> {
            var document = webDav.storeDocument(config, call.getArgument(1), call.getArgument(2), call.getArgument(3));
            afterUpload.accept(document.getSizeInBytes());
            return document;
        }).when(definition).storeDocument(any(), any(), any(), any());
        doAnswer(call -> webDav.retrieveDocument(config, call.getArgument(1))).when(definition).retrieveDocument(any(), anyString());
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
