package de.aivot.prosuna.backend.storage.services;

import de.aivot.prosuna.backend.TestData;
import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.GuardedHttpClient;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ClamConfig;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.plugins.core.v1.storage.LocalDiskStorageProviderDefinitionPropertiesV1;
import de.aivot.prosuna.backend.plugins.core.v1.storage.LocalDiskStorageProviderDefinitionV1;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntity;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StorageServiceTest {
    @Mock
    private StorageProviderRepository storageProviderRepository;

    @Mock
    private StorageProviderDefinitionService storageProviderDefinitionService;

    @Mock
    private StorageProviderConfigurationService storageProviderConfigurationService;

    @Mock
    private StorageIndexItemRepository storageIndexItemRepository;

    @Mock
    private AssetRepository assetRepository;

    @Mock
    private KnownExtensionsService knownExtensionsService;

    @Mock
    private AVService avService;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private StorageProviderDefinition<Object> storageProviderDefinition;

    @InjectMocks
    private StorageService storageService;

    @BeforeEach
    void setUp() throws Exception {
        MockitoAnnotations.openMocks(this);
        when(storageProviderDefinition.resolveDocumentPath(any())).thenCallRealMethod();
        when(storageIndexItemRepository.insertIfAbsent(any())).thenReturn(1);
    }

    @Test
    void localDiskFailurePreservesSafeReasonInApiAndTechnicalEvent(@TempDir Path root) throws Exception {
        var provider = createWritableProvider();
        var localDisk = new LocalDiskStorageProviderDefinitionV1(new LocalDiskStorageProviderDefinitionPropertiesV1(), storageProviderRepository);
        var config = new LocalDiskStorageProviderDefinitionV1.Config();
        config.root = root.toString();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(localDisk));
        when(storageProviderConfigurationService.mapToConfig(provider, localDisk)).thenReturn(config);

        var error = assertThrows(ResponseException.class, () -> storageService.getDocumentContent(1, "/report%25.txt"));

        var reason = "Fehler beim Lesen der Datei „/report%.txt“. Die Datei oder das Verzeichnis wurde nicht gefunden.";
        assertEquals(reason, error.getTitle());
        assertEquals(reason, error.getDetails());
        var history = mock(ProcessInstanceHistoryEventRepository.class);
        var failure = new ProcessNodeExecutionExceptionUnknown(error, "Die Anlage konnte nicht geladen werden.");
        new ProcessNodeExecutionLogger(42L, 9L, null, null, history).logException(failure);
        verify(history).save(argThat(event -> event.getTechnical() && reason.equals(event.getDetails().get("causeMessage"))));
    }

    /** The request timeout of the HTTP client of the JDK ends with the start of the answer. */
    @Test
    void aFileThatStallsIsGivenUp() throws Exception {
        var provider = createWritableProvider();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(new Object());
        ReflectionTestUtils.setField(storageService, "readLimit", Duration.ofMillis(300));
        var released = new CountDownLatch(1);
        var disconnected = new CountDownLatch(1);
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             var client = HttpClient.newHttpClient()) {
            Thread.ofVirtual().start(() -> {
                try (var connection = server.accept()) {
                    connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\na".getBytes(StandardCharsets.US_ASCII));
                    connection.getOutputStream().flush();
                    // The remaining bytes of the request, then the end of the connection.
                    connection.getInputStream().transferTo(OutputStream.nullOutputStream());
                    disconnected.countDown();
                    released.await();
                } catch (IOException | InterruptedException exception) {
                    disconnected.countDown();
                }
            });
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + server.getLocalPort())).timeout(Duration.ofMillis(200)).build();
            when(storageProviderDefinition.retrieveDocumentContent(any(), eq("/report.txt")))
                    .thenAnswer(call -> client.send(request, HttpResponse.BodyHandlers.ofInputStream()).body());

            var failure = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(IOException.class, () -> storageService.readDocument(1, "/report.txt")));

            assertEquals("Das Lesen der Datei wurde nach 0 Minuten abgebrochen.", failure.getMessage());
            assertTrue(disconnected.await(5, TimeUnit.SECONDS));
            released.countDown();
        }
    }

    /** Operators can disable the timeouts of the HTTP client, so opening a file can wait forever as well. */
    @Test
    void aFileThatIsNeverOpenedIsGivenUp() throws Exception {
        var provider = createWritableProvider();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(new Object());
        ReflectionTestUtils.setField(storageService, "readLimit", Duration.ofMillis(300));
        var interrupted = new CountDownLatch(1);
        when(storageProviderDefinition.retrieveDocumentContent(any(), eq("/report.txt"))).thenAnswer(call -> {
            try {
                return new CompletableFuture<InputStream>().get();
            } catch (InterruptedException exception) {
                interrupted.countDown();
                throw new StorageException(exception, "interrupted");
            }
        });

        var failure = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThrows(IOException.class, () -> storageService.readDocument(1, "/report.txt")));

        assertEquals("Das Lesen der Datei wurde nach 0 Minuten abgebrochen.", failure.getMessage());
        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
    }

    /** The file is opened on a thread of its own, whose requests must be checked like those of the element. */
    @Test
    void aFileIsNotReadAfterTheTaskHasEnded() throws Exception {
        var provider = createWritableProvider();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(new Object());
        when(storageProviderDefinition.retrieveDocumentContent(any(), anyString()))
                .thenAnswer(call -> ExternalRequestGuard.dispatch(() -> new ByteArrayInputStream(new byte[1])));

        try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> storageService.readDocument(1, "/report.txt"));
            assertThrows(ExternalRequestGuard.RefusedException.class, ExternalRequestGuard::requireNoneRefused);
        }
    }

    @Test
    void aFileIsReadUpToTheGivenSize() throws Exception {
        var provider = createWritableProvider();
        var failure = new IOException("unavailable");
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(new Object());
        when(storageProviderDefinition.retrieveDocumentContent(any(), eq("/report.txt"))).thenAnswer(call -> new ByteArrayInputStream(new byte[]{1, 2, 3}));
        when(storageProviderDefinition.retrieveDocumentContent(any(), eq("/broken.txt"))).thenReturn(new InputStream() {
            @Override
            public int read() throws IOException {
                throw failure;
            }
        });

        assertArrayEquals(new byte[]{1, 2, 3}, storageService.readDocument(1, "/report.txt"));
        assertArrayEquals(new byte[]{1, 2}, storageService.readDocument(1, "/report.txt", 2));
        assertSame(failure, assertThrows(IOException.class, () -> storageService.readDocument(1, "/broken.txt")));
    }

    /** An element that runs without a transaction stores its files after its task may have ended. */
    @Test
    void storesNothingAfterTheTaskHasEnded(@TempDir Path root) throws Exception {
        var provider = createWritableProvider();
        var localDisk = new LocalDiskStorageProviderDefinitionV1(new LocalDiskStorageProviderDefinitionPropertiesV1(), storageProviderRepository);
        var config = new LocalDiskStorageProviderDefinitionV1.Config();
        config.root = root.toString();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(localDisk));
        when(storageProviderConfigurationService.mapToConfig(provider, localDisk)).thenReturn(config);
        Files.createDirectory(root.resolve("folder"));
        var ended = new AtomicBoolean();
        var scanned = new CopyOnWriteArrayList<Integer>();
        try (var scanner = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                while (!scanner.isClosed()) {
                    try (var connection = scanner.accept()) {
                        var received = connection.getInputStream().readNBytes("zINSTREAM\0".length() + 4 + 4 + 4).length;
                        ended.set(true);
                        scanned.add(received);
                        connection.getOutputStream().write("stream: OK\0".getBytes(StandardCharsets.US_ASCII));
                    } catch (IOException ignored) {
                        // The client has closed the connection.
                    }
                }
            });
            useScanner(scanner);
            try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
                assertThrows(ExternalRequestGuard.RefusedException.class, () -> storageService.createFolder(1, "/new/"));
                assertThrows(ExternalRequestGuard.RefusedException.class, this::storeReport);
            }
            await().untilAsserted(() -> assertEquals(List.of(0), scanned));

            // The task ends during the scan, so the file must not be stored anymore.
            ended.set(false);
            try (var ignored = ExternalRequestGuard.startWith(request -> {
                if (ended.get()) return false;
                request.run();
                return true;
            })) {
                assertThrows(ExternalRequestGuard.RefusedException.class, this::storeReport);
            }
            assertEquals(2, scanned.size());
            assertTrue(scanned.getLast() > 0);
        }
        try (var files = Files.walk(root)) {
            assertEquals(List.of(root, root.resolve("folder")), files.sorted().toList());
        }
        verify(storageIndexItemRepository, never()).insertIfAbsent(any());
        verifyNoInteractions(assetRepository);
    }

    /** A virus scanner or a storage that accepts the connection but reads nothing would otherwise block an execution forever. */
    @ParameterizedTest
    @CsvSource({"scan, false", "scan, true", "upload, false"})
    void aFileThatNobodyReadsIsGivenUp(String stalled, boolean insideTransaction) throws Exception {
        var content = new byte[16 * 1024 * 1024];
        var provider = createWritableProvider();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(new Object());
        var givenUp = new CountDownLatch(1);
        var disconnected = new CountDownLatch(1);
        try (var peer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             var client = new GuardedHttpClient(() -> HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build(), false);
             var ignoredScope = insideTransaction ? null : ExternalRequestGuard.startWith(request -> {
                 request.run();
                 return true;
             })) {
            Thread.ofVirtual().start(() -> {
                try (var connection = peer.accept()) {
                    givenUp.await();
                    connection.getInputStream().transferTo(OutputStream.nullOutputStream());
                } catch (IOException | InterruptedException ignored) {
                    // Also the end of the connection
                }
                disconnected.countDown();
            });
            if (stalled.equals("scan")) {
                useScanner(peer);
            } else {
                when(storageProviderDefinition.storeDocument(any(), any(), any(), any())).thenAnswer(call -> client.send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + peer.getLocalPort()))
                                .PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build(),
                        HttpResponse.BodyHandlers.discarding()));
            }
            ReflectionTestUtils.setField(storageService, "storeLimit", Duration.ofMillis(500));
            TransactionSynchronizationManager.setActualTransactionActive(insideTransaction);

            var failure = assertThrows(StorageService.StoringAbortedException.class,
                    () -> storageService.storeDocument(1, "/folder/report.txt", content, StorageItemMetadata.empty()));

            assertEquals("Das Speichern der Datei „/folder/report.txt“ wurde nach 0 Minuten abgebrochen.", failure.getTitle());
            givenUp.countDown();
            assertTrue(disconnected.await(10, TimeUnit.SECONDS));
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        if (stalled.equals("scan")) verify(storageProviderDefinition, never()).storeDocument(any(), any(), any(), any());
        verify(storageIndexItemRepository, never()).insertIfAbsent(any());
    }

    private void useScanner(ServerSocket server) {
        var scanner = new ClamConfig();
        scanner.setHost("localhost");
        scanner.setPort(String.valueOf(server.getLocalPort()));
        scanner.setTimeout(60_000);
        ReflectionTestUtils.setField(storageService, "avService", new AVService(new ProsunaConfig(), scanner, new SimpleMeterRegistry()));
    }

    private void storeReport() throws ResponseException {
        storageService.storeDocument(1, "/folder/report.txt", new byte[4], StorageItemMetadata.empty());
    }

    @Test
    void storeDocumentRejectsPercentEncodedTraversalBeforeProviderLookup() {
        var exception = assertThrows(
                ResponseException.class,
                () -> storageService.storeDocument(
                        1,
                        "/folder/%2e%2e/file.txt",
                        new ByteArrayInputStream(new byte[0]),
                        StorageItemMetadata.empty()
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verifyNoInteractions(
                storageProviderRepository,
                storageProviderDefinitionService,
                storageProviderConfigurationService,
                storageProviderDefinition,
                storageIndexItemRepository,
                assetRepository,
                avService
        );
    }

    @Test
    void storeDocumentNormalizesSafePercentEscapesBeforeProviderCall() throws Exception {
        var provider = createWritableProvider();
        var config = new Object();
        var storedDocument = new StorageDocument(
                "/folder/file name+.txt",
                "file name+.txt",
                4L,
                StorageItemMetadata.empty()
        );

        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(config);
        when(storageProviderDefinition.getSupportsMetadataAttributes()).thenReturn(false);
        when(storageProviderDefinition.storeDocument(
                eq(config),
                eq("/folder/file name+.txt"),
                any(InputStream.class),
                eq(StorageItemMetadata.empty())
        )).thenReturn(storedDocument);
        when(knownExtensionsService.determineMimeType("file name+.txt")).thenReturn(Optional.of("text/plain"));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(1, "/folder/file name+.txt"))
                .thenReturn(Optional.empty());

        storageService.storeDocument(
                1,
                "folder/file%20name+.txt",
                new ByteArrayInputStream("data".getBytes()),
                StorageItemMetadata.empty()
        );

        verify(avService).testFile(any(InputStream.class), eq("/folder/file name+.txt"));
        verify(storageProviderDefinition).storeDocument(
                eq(config),
                eq("/folder/file name+.txt"),
                any(InputStream.class),
                eq(StorageItemMetadata.empty())
        );
    }

    @Test
    void storeDocument_CreatesPrivateAssetForAssetProvider() throws Exception {
        var provider = createWritableProvider();
        var config = new Object();
        var storedDocument = new StorageDocument(
                "/folder/new.pdf",
                "new.pdf",
                4L,
                StorageItemMetadata.empty()
        );

        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(config);
        when(storageProviderDefinition.getSupportsMetadataAttributes()).thenReturn(false);
        when(storageProviderDefinition.storeDocument(
                eq(config),
                eq("/folder/new.pdf"),
                any(InputStream.class),
                eq(StorageItemMetadata.empty())
        )).thenReturn(storedDocument);
        when(knownExtensionsService.determineMimeType("new.pdf")).thenReturn(Optional.of("application/pdf"));
        when(assetRepository.findByStorageProviderIdAndStoragePathFromRoot(1, "/folder/new.pdf"))
                .thenReturn(Optional.empty());

        storageService.storeDocument(
                1,
                "/folder/new.pdf",
                new ByteArrayInputStream("data".getBytes()),
                StorageItemMetadata.empty()
        );

        var assetCaptor = ArgumentCaptor.forClass(AssetEntity.class);
        verify(assetRepository).save(assetCaptor.capture());

        var savedAsset = assetCaptor.getValue();
        assertEquals(1, savedAsset.getStorageProviderId());
        assertEquals("/folder/new.pdf", savedAsset.getStoragePathFromRoot());
        assertEquals(true, savedAsset.getPrivate());
        assertNull(savedAsset.getUploaderId());
    }

    @Test
    void moveDocument_UpdatesMimeTypeBasedOnTargetExtension() throws Exception {
        var provider = createWritableProvider();

        var config = new Object();
        var movedDocument = new StorageDocument(
                "/folder/test.md",
                "test.md",
                42L,
                StorageItemMetadata.empty()
        );

        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(config);
        when(storageProviderDefinition.moveDocument(config, "/folder/test.txt", "/folder/test.md")).thenReturn(movedDocument);
        when(knownExtensionsService.determineMimeType("test.md")).thenReturn(Optional.of("text/markdown"));

        storageService.moveDocument(1, "/folder/test.txt", "/folder/test.md");

        verify(storageIndexItemRepository).moveDocumentPath(1, "/folder/test.txt", "/folder/test.md");

        var indexItemCaptor = ArgumentCaptor.forClass(StorageIndexItemEntity.class);
        verify(storageIndexItemRepository).save(indexItemCaptor.capture());

        var savedIndexItem = indexItemCaptor.getValue();
        assertEquals("/folder/test.md", savedIndexItem.getPathFromRoot());
        assertEquals("test.md", savedIndexItem.getFilename());
        assertEquals("text/markdown", savedIndexItem.getMimeType());

        verify(knownExtensionsService).determineMimeType("test.md");
    }

    @Test
    void storeDocumentRejectsFilesAboveTheProviderLimitWithoutNamingTheProvider() {
        var provider = createWritableProvider().setMaxFileSizeInBytes(1_572_864L);
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        var service = new StorageService(
                storageProviderRepository,
                storageProviderDefinitionService,
                storageProviderConfigurationService,
                storageIndexItemRepository,
                assetRepository,
                knownExtensionsService,
                avService,
                transactionManager,
                DataSize.ofMegabytes(500)
        );

        var exception = assertThrows(ResponseException.class, () -> service.storeDocument(
                1,
                "/folder/large.pdf",
                new ByteArrayInputStream(new byte[1_572_865]),
                StorageItemMetadata.empty()
        ));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(
                "Eine Datei ist zu groß. Jede Datei darf höchstens 1,5 MB groß sein, alle Dateien zusammen höchstens 500 MB.",
                exception.getTitle()
        );
        verifyNoInteractions(avService, storageIndexItemRepository, assetRepository);
    }

    @Test
    void requireWithinMaxFileSizeRejectsFilesAboveTheProviderLimitLikeStoringThem() {
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(createWritableProvider().setMaxFileSizeInBytes(1_572_864L)));
        var service = createServiceWithTotalUploadLimit();

        var exception = assertThrows(ResponseException.class, () -> service.requireWithinMaxFileSize(1, 1_572_865L));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(
                "Eine Datei ist zu groß. Jede Datei darf höchstens 1,5 MB groß sein, alle Dateien zusammen höchstens 500 MB.",
                exception.getTitle()
        );
    }

    @Test
    void requireWithinMaxFileSizeAcceptsFilesUpToTheProviderLimit() {
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(createWritableProvider().setMaxFileSizeInBytes(1_572_864L)));

        assertDoesNotThrow(() -> createServiceWithTotalUploadLimit().requireWithinMaxFileSize(1, 1_572_864L));
    }

    @Test
    void requireWithinMaxFileSizeAcceptsAnySizeWithoutAProviderLimit() {
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(createWritableProvider()));

        assertDoesNotThrow(() -> createServiceWithTotalUploadLimit().requireWithinMaxFileSize(1, Long.MAX_VALUE));
    }

    @Test
    void requireWithinMaxFileSizeLeavesAnUnknownProviderToStoring() {
        when(storageProviderRepository.findById(1)).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> createServiceWithTotalUploadLimit().requireWithinMaxFileSize(1, Long.MAX_VALUE));
    }

    private StorageService createServiceWithTotalUploadLimit() {
        return new StorageService(
                storageProviderRepository,
                storageProviderDefinitionService,
                storageProviderConfigurationService,
                storageIndexItemRepository,
                assetRepository,
                knownExtensionsService,
                avService,
                transactionManager,
                DataSize.ofMegabytes(500)
        );
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "50  | 500 | Jede Datei darf höchstens 50 MB groß sein, alle Dateien zusammen höchstens 500 MB.",
            "50  | -1  | Jede Datei darf höchstens 50 MB groß sein.",
            "-1  | 500 | Alle Dateien zusammen dürfen höchstens 500 MB groß sein.",
            "0   | -1  | ''",
    })
    void describeUploadLimitsOmitsUnlimitedLimits(double maxFileSize, double maxTotalSize, String expected) {
        assertEquals(expected, StorageService.describeUploadLimits(maxFileSize, maxTotalSize));
    }

    @Test
    void toMegabytesShowsTheConfiguredSpringValue() {
        assertEquals(100, StorageService.toMegabytes(DataSize.parse("100MB")));
    }

    private static StorageProviderEntity createWritableProvider() {
        return new StorageProviderEntity()
                .setId(1)
                .setName("Test Provider")
                .setDescription("Test Provider")
                .setStorageProviderDefinitionKey("test")
                .setStorageProviderDefinitionVersion(1)
                .setType(StorageProviderType.Assets)
                .setReadOnlyStorage(false)
                .setTestProvider(false)
                .setSystemProvider(false)
                .setMaxFileSizeInBytes(0L)
                .setMetadataAttributes(List.of())
                .setConfiguration(TestData.authored());
    }

    @ParameterizedTest
    @CsvSource({"/", "''", "//", "\\"})
    void deleteFolderRefusesTheRootBeforeProviderAndIndexAreTouched(String rootPath) throws Exception {
        var provider = createWritableProvider();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(new Object());

        var exception = assertThrows(ResponseException.class, () -> storageService.deleteFolder(1, rootPath));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(
                "Das Stammverzeichnis des Speicheranbieters „Test Provider“ (ID 1) kann nicht gelöscht werden. Löschen Sie die enthaltenen Ordner und Dateien einzeln.",
                exception.getTitle()
        );
        verify(storageProviderDefinition, never()).deleteFolder(any(), any());
        verifyNoInteractions(storageIndexItemRepository);
    }

    @Test
    void deleteFolderRemovesAFolderBelowTheRootFromProviderAndIndex() throws Exception {
        var provider = createWritableProvider();
        var config = new Object();
        when(storageProviderRepository.findById(1)).thenReturn(Optional.of(provider));
        when(storageProviderDefinitionService.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderConfigurationService.mapToConfig(provider, storageProviderDefinition)).thenReturn(config);

        storageService.deleteFolder(1, "/folder/");

        verify(storageProviderDefinition).deleteFolder(config, "/folder/");
        verify(storageIndexItemRepository).deleteFolderTree(1, "/folder/");
    }

    @Test
    void searchIndexItems_BlankSearch_ReturnsEmptyPageWithoutQueryingRepository() {
        var result = storageService.searchIndexItems(3, "   ", false, PageRequest.of(1, 5));

        assertEquals(0, result.getTotalElements());
        assertEquals(1, result.getNumber());
        assertEquals(5, result.getSize());

        verifyNoInteractions(storageIndexItemRepository);
    }

    @Test
    void searchIndexItems_WithoutExplicitSort_UsesDefaultOrdering() {
        when(storageIndexItemRepository.findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), org.mockito.ArgumentMatchers.<Pageable>any()))
                .thenReturn(Page.empty());

        storageService.searchIndexItems(3, "readme", false, PageRequest.of(2, 25));

        var pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(storageIndexItemRepository).findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), pageableCaptor.capture());

        var effectivePageable = pageableCaptor.getValue();
        assertEquals(2, effectivePageable.getPageNumber());
        assertEquals(25, effectivePageable.getPageSize());
        assertEquals(Sort.Direction.DESC, effectivePageable.getSort().getOrderFor("directory").getDirection());
        assertEquals(Sort.Direction.ASC, effectivePageable.getSort().getOrderFor("filename").getDirection());
        assertEquals(Sort.Direction.ASC, effectivePageable.getSort().getOrderFor("pathFromRoot").getDirection());
    }

    @Test
    void searchIndexItems_FiltersDisallowedSortProperties() {
        when(storageIndexItemRepository.findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), org.mockito.ArgumentMatchers.<Pageable>any()))
                .thenReturn(Page.empty());

        storageService.searchIndexItems(
                3,
                "readme",
                false,
                PageRequest.of(
                        0,
                        10,
                        Sort.by(
                                Sort.Order.desc("storageProviderId"),
                                Sort.Order.asc("filename"),
                                Sort.Order.desc("updated")
                        )
                )
        );

        var pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(storageIndexItemRepository).findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), pageableCaptor.capture());

        var effectivePageable = pageableCaptor.getValue();
        assertNull(effectivePageable.getSort().getOrderFor("storageProviderId"));
        assertEquals(Sort.Direction.ASC, effectivePageable.getSort().getOrderFor("filename").getDirection());
        assertEquals(Sort.Direction.DESC, effectivePageable.getSort().getOrderFor("updated").getDirection());
    }

    @Test
    void searchIndexItems_WithExplicitSort_AppendsThePathAsTieBreaker() {
        when(storageIndexItemRepository.findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), org.mockito.ArgumentMatchers.<Pageable>any()))
                .thenReturn(Page.empty());

        storageService.searchIndexItems(3, "readme", false, PageRequest.of(1, 12, Sort.by(Sort.Order.desc("mimeType"))));

        var pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(storageIndexItemRepository).findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), pageableCaptor.capture());

        // Many files share a type. Without a unique last criterion a file could appear on two pages or on none.
        assertEquals(
                Sort.by(Sort.Order.desc("mimeType"), Sort.Order.asc("pathFromRoot")),
                pageableCaptor.getValue().getSort()
        );
    }

    @Test
    void searchIndexItems_SortedByPath_KeepsTheRequestedDirection() {
        when(storageIndexItemRepository.findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), org.mockito.ArgumentMatchers.<Pageable>any()))
                .thenReturn(Page.empty());

        storageService.searchIndexItems(3, "readme", false, PageRequest.of(0, 12, Sort.by(Sort.Order.desc("pathFromRoot"))));

        var pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(storageIndexItemRepository).findAll(org.mockito.ArgumentMatchers.<Specification<StorageIndexItemEntity>>any(), pageableCaptor.capture());

        assertEquals(Sort.by(Sort.Order.desc("pathFromRoot")), pageableCaptor.getValue().getSort());
    }
}
