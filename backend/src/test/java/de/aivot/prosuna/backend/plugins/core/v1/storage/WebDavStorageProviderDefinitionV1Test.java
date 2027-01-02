package de.aivot.prosuna.backend.plugins.core.v1.storage;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.TestData;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.services.KnownExtensionsService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WebDavStorageProviderDefinitionV1Test {

    @Test
    void toWebDavUriCombinesBaseUrlBasePathAndProviderPath() throws StorageException {
        var config = createConfig();
        config.baseUrl = "https://example.test/remote.php/dav/files/user";
        config.basePath = "/prosuna/documents";

        var documentUri = WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/cases/123/file name.pdf");
        assertEquals(
                "https://example.test/remote.php/dav/files/user/prosuna/documents/cases/123/file%20name.pdf",
                documentUri.toString()
        );

        var folderUri = WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/cases/123/");
        assertEquals(
                "https://example.test/remote.php/dav/files/user/prosuna/documents/cases/123/",
                folderUri.toString()
        );
    }

    @Test
    void toWebDavUriRejectsTraversalInBasePath() {
        var config = createConfig();
        config.basePath = "/prosuna/../documents";

        assertThrows(StorageException.class, () -> WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/file.txt"));
    }

    @Test
    void toWebDavUriRejectsPercentEncodedTraversalInBasePath() {
        var config = createConfig();
        config.basePath = "/prosuna/%2e%2e/documents";

        assertThrows(StorageException.class, () -> WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/file.txt"));
    }

    @Test
    void toWebDavUriRejectsPercentEncodedTraversalInProviderPath() {
        var config = createConfig();

        assertThrows(StorageException.class, () -> WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/%2e%2e/file.txt"));
        assertThrows(StorageException.class, () -> WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/folder%2f..%2ffile.txt"));
        assertThrows(StorageException.class, () -> WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/folder%5c..%5cfile.txt"));
    }

    @Test
    void toWebDavUriRejectsInvalidPercentEscapes() {
        var config = createConfig();

        assertThrows(StorageException.class, () -> WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/folder/%zz/file.txt"));
    }

    @Test
    void toWebDavUriDoesNotTreatPlusAsSpace() throws StorageException {
        var config = createConfig();

        var uri = WebDavStorageProviderDefinitionV1.toWebDavUri(config, "/folder/file+name.txt");

        assertEquals("https://example.test/dav/folder/file+name.txt", uri.toString());
    }

    @Test
    void parseMultiStatusReadsCollectionsAndDocumentSizes() throws StorageException {
        var xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <d:multistatus xmlns:d="DAV:">
                  <d:response>
                    <d:href>/dav/prosuna/</d:href>
                    <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
                  </d:response>
                  <d:response>
                    <d:href>/dav/prosuna/file.txt</d:href>
                    <d:propstat><d:prop>
                      <d:getcontentlength>42</d:getcontentlength>
                      <d:creationdate>2026-01-02T03:04:05Z</d:creationdate>
                      <d:getlastmodified>Fri, 02 Jan 2026 04:05:06 GMT</d:getlastmodified>
                    </d:prop></d:propstat>
                  </d:response>
                </d:multistatus>
                """;

        var resources = WebDavStorageProviderDefinitionV1.parseMultiStatus(xml.getBytes());

        assertEquals(2, resources.size());
        assertEquals("/dav/prosuna/", resources.get(0).href());
        assertTrue(resources.get(0).collection());
        assertEquals(42L, resources.get(1).sizeInBytes());
        assertEquals(Instant.parse("2026-01-02T03:04:05Z"), resources.get(1).created());
        assertEquals(Instant.parse("2026-01-02T04:05:06Z"), resources.get(1).updated());
    }

    @Test
    void retrieveFolderUsesBasePathAsInvisibleRoot() throws StorageException {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents/";

        var client = new FakeWebDavClient();
        client.propfindResponses.put(
                "/dav/prosuna/documents/",
                Optional.of(List.of(
                        new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents", true, 0L),
                        new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents/sub/", true, 0L),
                        new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents/file.txt", false, 12L)
                ))
        );

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        var folder = provider.retrieveFolder(config, "/", false).orElseThrow();

        assertEquals("/", folder.getPathFromRoot());
        assertEquals("Root", folder.getName());
        assertEquals("/sub/", folder.getSubfolders().getFirst().getPathFromRoot());
        assertEquals("/file.txt", folder.getDocuments().getFirst().getPathFromRoot());
        assertEquals(12L, folder.getDocuments().getFirst().getSizeInBytes());
    }

    @Test
    void folderExistsRecognizesEncodedHrefWhenBasePathContainsSpecialCharacters() throws StorageException {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents (old), 2026/";

        var client = new FakeWebDavClient();
        client.propfindResponses.put(
                "/dav/prosuna/documents (old), 2026/",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents%20%28old%29%2C%202026", true, 0L)))
        );

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        assertTrue(provider.folderExists(config, "/"));
    }

    @Test
    void retrieveFolderMapsEncodedChildrenWhenBasePathContainsSpecialCharacters() throws StorageException {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents (old), 2026/";

        var client = new FakeWebDavClient();
        client.propfindResponses.put(
                "/dav/prosuna/documents (old), 2026/",
                Optional.of(List.of(
                        new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents%20%28old%29%2C%202026/", true, 0L),
                        new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents%20%28old%29%2C%202026/sub%20%28draft%29%2C%20A/", true, 0L),
                        new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents%20%28old%29%2C%202026/file%20%28final%29%2C%20A.txt", false, 12L)
                ))
        );

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        var folder = provider.retrieveFolder(config, "/", false).orElseThrow();

        assertEquals("/sub (draft), A/", folder.getSubfolders().getFirst().getPathFromRoot());
        assertEquals("/file (final), A.txt", folder.getDocuments().getFirst().getPathFromRoot());
    }

    @Test
    void storeDocumentRequiresParentAndPutsUnderBasePath() throws StorageException {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents/";

        var client = new FakeWebDavClient();
        client.propfindResponses.put(
                "/dav/prosuna/documents/folder/",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents/folder/", true, 0L)))
        );
        client.propfindResponses.put(
                "/dav/prosuna/documents/folder/file.txt",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents/folder/file.txt", false, 5L)))
        );

        var knownExtensionsService = mock(KnownExtensionsService.class);
        when(knownExtensionsService.determineMimeType(anyString())).thenReturn(Optional.of("text/plain"));

        var provider = createProvider(client, knownExtensionsService);

        var document = provider.storeDocument(
                config,
                "/folder/file.txt",
                new ByteArrayInputStream("hello".getBytes()),
                StorageItemMetadata.empty()
        );

        assertEquals(URI.create("https://example.test/dav/prosuna/documents/folder/file.txt"), client.putUri);
        assertEquals("text/plain", client.putContentType);
        assertEquals("/folder/file.txt", document.getPathFromRoot());
        assertEquals(5L, document.getSizeInBytes());
    }

    @Test
    void testConnectionUsesUniqueTemporaryDocumentForWritableCheck() throws StorageException {
        var config = createConfig();
        var client = new FakeWebDavClient();
        client.propfindResponses.put(
                "/dav/",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/", true, 0L)))
        );

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        provider.testConnection(config, true);

        assertTrue(client.putIfAbsentUsed);
        assertTrue(client.putUri.getPath().startsWith("/dav/permissions-check-temp-"));
        assertFalse(client.putUri.getPath().equals("/dav/permissions-check-temp"));
        assertEquals(client.putUri, client.deletedUris.get(0));
    }

    @Test
    void testConnectionDoesNotDeleteTemporaryDocumentWhenWritableCheckPutFails() {
        var config = createConfig();
        var client = new FakeWebDavClient();
        client.failPut = true;
        client.propfindResponses.put(
                "/dav/",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/", true, 0L)))
        );

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        assertThrows(StorageException.class, () -> provider.testConnection(config, true));

        assertTrue(client.putIfAbsentUsed);
        assertTrue(client.deletedUris.isEmpty());
    }

    @Test
    void retrieveDocumentContentErrorIncludesWebDavPathWithoutUrl() {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents/";

        var client = new FakeWebDavClient();
        client.failGet = true;

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        var exception = assertThrows(StorageException.class, () -> provider.retrieveDocumentContent(config, "/folder/file.txt"));

        assertTrue(exception.getMessage().contains("WebDAV-Pfad:"));
        assertTrue(exception.getMessage().contains("/prosuna/documents/folder/file.txt"));
        assertFalse(exception.getMessage().contains("https://example.test"));
    }

    @Test
    void createFolderErrorIncludesWebDavPathWithoutUrl() {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents/";

        var client = new FakeWebDavClient();
        client.failMkcol = true;
        client.propfindResponses.put(
                "/dav/prosuna/documents/",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents/", true, 0L)))
        );

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        var exception = assertThrows(StorageException.class, () -> provider.createFolder(config, "/folder/"));

        assertTrue(exception.getMessage().contains("WebDAV-Pfad:"));
        assertTrue(exception.getMessage().contains("/prosuna/documents/folder/"));
        assertFalse(exception.getMessage().contains("https://example.test"));
    }

    @Test
    void moveDocumentErrorIncludesSourceAndTargetWebDavPathsWithoutUrl() {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents/";

        var client = new FakeWebDavClient();
        client.failMove = true;
        client.propfindResponses.put(
                "/dav/prosuna/documents/source.txt",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents/source.txt", false, 12L)))
        );
        client.propfindResponses.put(
                "/dav/prosuna/documents/folder/",
                Optional.of(List.of(new WebDavStorageProviderDefinitionV1.WebDavRemoteResource("/dav/prosuna/documents/folder/", true, 0L)))
        );

        var provider = createProvider(client, mock(KnownExtensionsService.class));

        var exception = assertThrows(StorageException.class, () -> provider.moveDocument(config, "/source.txt", "/folder/target.txt"));

        assertTrue(exception.getMessage().contains("WebDAV-Quellpfad:"));
        assertTrue(exception.getMessage().contains("/prosuna/documents/source.txt"));
        assertTrue(exception.getMessage().contains("WebDAV-Zielpfad:"));
        assertTrue(exception.getMessage().contains("/prosuna/documents/folder/target.txt"));
        assertFalse(exception.getMessage().contains("https://example.test"));
    }

    @Test
    void validateConfigurationRejectsOverlappingRoots() {
        var config = createConfig();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/prosuna/documents/";

        var existingProvider = new StorageProviderEntity()
                .setId(7)
                .setName("Existing")
                .setConfiguration(TestData.authored(
                        "base_url", "https://example.test/dav/",
                        "base_path", "/prosuna/"
                ));

        var storageProviderRepository = mock(StorageProviderRepository.class);
        when(storageProviderRepository.findAllByStorageProviderDefinitionKey(anyString()))
                .thenReturn(List.of(existingProvider));

        var provider = createProvider(new FakeWebDavClient(), mock(KnownExtensionsService.class), storageProviderRepository);

        assertThrows(ResponseException.class, () -> provider.validateConfiguration(new StorageProviderEntity().setId(8), config));
    }

    private static WebDavStorageProviderDefinitionV1.Config createConfig() {
        var config = new WebDavStorageProviderDefinitionV1.Config();
        config.baseUrl = "https://example.test/dav/";
        config.basePath = "/";
        config.username = "user";
        config.passwordSecret = "00000000-0000-0000-0000-000000000000";
        return config;
    }

    private static final String CONNECTION_FAILED = "Die Verbindung zum WebDAV-Speicher konnte nicht hergestellt werden.";

    @Test
    void connectionTestExplainsThatNothingAnswersUnderTheBaseUrl() throws Exception {
        var config = createConfig();
        config.baseUrl = "http://127.0.0.1:" + unusedPort() + "/dav/";
        var provider = createProvider(realClient(), mock(KnownExtensionsService.class));

        var exception = assertThrows(StorageException.class, () -> provider.testConnection(config, false));

        assertEquals(CONNECTION_FAILED + " Der Speicher ist unter der angegebenen Basis-URL nicht erreichbar. Prüfen Sie Adresse und Port."
                + " WebDAV-Pfad: „/“.", exception.getMessage());
    }

    @Test
    void connectionTestExplainsThatTheStorageDidNotAnswerInTime() throws Exception {
        // The socket is never accepted, so the connection opens but the storage never answers.
        try (var silentStorage = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var config = createConfig();
            config.baseUrl = "http://127.0.0.1:" + silentStorage.getLocalPort() + "/dav/";
            var provider = createProvider(realClient(), mock(KnownExtensionsService.class));

            var exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(StorageException.class, () -> provider.testConnection(config, false)));

            assertEquals(CONNECTION_FAILED + " Der Speicher hat nicht rechtzeitig geantwortet. WebDAV-Pfad: „/“.", exception.getMessage());
        }
    }

    /** The timeout of the request ends with the start of the answer. Within a transaction, nothing else limits the read. */
    @Test
    void anAnswerThatStallsIsGivenUp() throws Exception {
        var disconnected = new CountDownLatch(1);
        try (var storage = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var connection = storage.accept()) {
                    connection.getOutputStream().write("HTTP/1.1 207 Multi-Status\r\nContent-Length: 500\r\n\r\n<".getBytes(StandardCharsets.US_ASCII));
                    connection.getOutputStream().flush();
                    connection.getInputStream().transferTo(OutputStream.nullOutputStream());
                } catch (IOException ignored) {
                    // Also the end of the connection
                }
                disconnected.countDown();
            });
            var config = createConfig();
            config.baseUrl = "http://127.0.0.1:" + storage.getLocalPort() + "/dav/";
            var client = realClient();
            ReflectionTestUtils.setField(client, "answerLimit", Duration.ofMillis(300));
            var provider = createProvider(client, mock(KnownExtensionsService.class));

            var exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(StorageException.class, () -> provider.retrieveDocument(config, "/akte.txt")));

            assertEquals(CONNECTION_FAILED + " Der Speicher hat nicht rechtzeitig geantwortet. WebDAV-Pfad: „/akte.txt“.", exception.getMessage());
            assertTrue(disconnected.await(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void connectionTestExplainsThatTheEncryptedConnectionFailed() throws Exception {
        // The storage only speaks HTTP, but the base URL asks for HTTPS.
        try (var plainStorage = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var answering = new Thread(() -> {
                try (var connection = plainStorage.accept()) {
                    connection.getOutputStream().write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    connection.getOutputStream().flush();
                } catch (IOException ignored) {
                    // The test ended before the client connected.
                }
            });
            answering.setDaemon(true);
            answering.start();
            var config = createConfig();
            config.baseUrl = "https://127.0.0.1:" + plainStorage.getLocalPort() + "/dav/";
            var provider = createProvider(realClient(), mock(KnownExtensionsService.class));

            var exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(StorageException.class, () -> provider.testConnection(config, false)));

            assertEquals(CONNECTION_FAILED + " Die verschlüsselte Verbindung (HTTPS) konnte nicht aufgebaut werden. "
                    + "Prüfen Sie, ob der Speicher unter der Basis-URL HTTPS anbietet und ob der Prosuna-Server sein Zertifikat akzeptiert."
                    + " WebDAV-Pfad: „/“.", exception.getMessage());
        }
    }

    @Test
    void readingADocumentExplainsWhyTheStorageCouldNotBeReached() throws Exception {
        var config = createConfig();
        config.baseUrl = "http://127.0.0.1:" + unusedPort() + "/dav/";
        var provider = createProvider(realClient(), mock(KnownExtensionsService.class));

        // Reading the content uses a request of its own, which answers with a stream.
        var exception = assertThrows(StorageException.class, () -> provider.retrieveDocumentContent(config, "/ordner/datei.txt"));

        assertEquals(CONNECTION_FAILED + " Der Speicher ist unter der angegebenen Basis-URL nicht erreichbar. Prüfen Sie Adresse und Port."
                + " WebDAV-Pfad: „/ordner/datei.txt“.", exception.getMessage());
    }

    @Test
    void anUnknownServerNameIsExplainedWithTheBaseUrl() {
        var failure = new ConnectException();
        failure.initCause(new UnresolvedAddressException());

        // The HTTP client of Java reports an unknown server name as a refused connection with this cause.
        var exception = WebDavStorageProviderDefinitionV1.WebDavClient.connectionFailed(failure);

        assertEquals(CONNECTION_FAILED + " Der Servername in der Basis-URL wurde nicht gefunden. Prüfen Sie die Schreibweise.", exception.getMessage());
        assertSame(failure, exception.getCause());
    }

    @Test
    void aConnectionThatBrokeOffIsReportedWithoutAGuessedReason() {
        var failure = new IOException("Connection reset");

        var exception = WebDavStorageProviderDefinitionV1.WebDavClient.connectionFailed(failure);

        assertEquals(CONNECTION_FAILED, exception.getMessage());
    }

    /** An upload first asks for the folder. */
    @Test
    void sendsNoFurtherRequestOfAnUploadAfterTheTaskHasEnded() throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var storage = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        storage.createContext("/", exchange -> {
            received.add(exchange.getRequestMethod());
            var folder = """
                    <d:multistatus xmlns:d="DAV:"><d:response><d:href>/</d:href><d:propstat><d:prop>
                    <d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response></d:multistatus>
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(207, folder.length);
            exchange.getResponseBody().write(folder);
            exchange.close();
        });
        storage.start();
        var provider = createProvider(realClient(), mock(KnownExtensionsService.class));
        var config = createConfig();
        config.baseUrl = "http://127.0.0.1:" + storage.getAddress().getPort() + "/";
        config.basePath = "/";
        var checks = new AtomicInteger();

        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (checks.incrementAndGet() > 1) return false;
            request.run();
            return true;
        })) {
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> provider.storeDocument(
                    config, "/akte.txt", new ByteArrayInputStream(new byte[0]), StorageItemMetadata.empty()));
        } finally {
            storage.stop(0);
        }

        assertEquals(2, checks.get());
        assertEquals(List.of("PROPFIND"), received);
    }

    /** The file is at the target, so its details still belong into the result and the storage index. */
    @Test
    void readsWhatAnUploadHasCreatedAlthoughTheTaskHasEndedMeanwhile() throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var storage = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        storage.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            received.add(exchange.getRequestMethod() + " " + path);
            exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
            var answer = """
                    <d:multistatus xmlns:d="DAV:"><d:response><d:href>%s</d:href><d:propstat><d:prop>%s</d:prop></d:propstat></d:response></d:multistatus>
                    """.formatted(path, path.endsWith("/") ? "<d:resourcetype><d:collection/></d:resourcetype>" : "<d:getcontentlength>7</d:getcontentlength>")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(exchange.getRequestMethod().equals("PUT") ? 201 : 207, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        storage.start();
        var provider = createProvider(realClient(), mock(KnownExtensionsService.class));
        var config = createConfig();
        config.baseUrl = "http://127.0.0.1:" + storage.getAddress().getPort() + "/";
        config.basePath = "/";

        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (received.contains("PUT /akte.txt")) return false;
            request.run();
            return true;
        })) {
            assertEquals(7L, provider.storeDocument(config, "/akte.txt", new ByteArrayInputStream(new byte[7]), StorageItemMetadata.empty()).getSizeInBytes());
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> provider.retrieveDocument(config, "/akte.txt"));
        } finally {
            storage.stop(0);
        }

        assertEquals("PROPFIND /akte.txt", received.getLast());
        assertEquals(1, received.stream().filter("PROPFIND /akte.txt"::equals).count());
    }

    private static WebDavStorageProviderDefinitionV1.WebDavClient realClient() {
        return new WebDavStorageProviderDefinitionV1.WebDavClient("user", "password", httpProperties());
    }

    /** A port of this computer on which nothing listens. */
    private static int unusedPort() throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static WebDavStorageProviderDefinitionV1 createProvider(WebDavStorageProviderDefinitionV1.WebDavClient client,
                                                                    KnownExtensionsService knownExtensionsService) {
        return createProvider(client, knownExtensionsService, mock(StorageProviderRepository.class));
    }

    private static WebDavStorageProviderDefinitionV1 createProvider(WebDavStorageProviderDefinitionV1.WebDavClient client,
                                                                    KnownExtensionsService knownExtensionsService,
                                                                    StorageProviderRepository storageProviderRepository) {
        return new WebDavStorageProviderDefinitionV1(
                mock(SecretService.class),
                knownExtensionsService,
                storageProviderRepository,
                httpProperties()
        ) {
            @Override
            WebDavClient getClient(Config config) {
                return client;
            }
        };
    }

    private static HttpServiceProperties httpProperties() {
        var properties = new HttpServiceProperties();
        properties.setConnectionTimeoutSeconds(1);
        properties.setReadTimeoutSeconds(1);
        return properties;
    }

    private static final class FakeWebDavClient extends WebDavStorageProviderDefinitionV1.WebDavClient {
        private final HashMap<String, Optional<List<WebDavStorageProviderDefinitionV1.WebDavRemoteResource>>> propfindResponses = new HashMap<>();
        private final List<URI> deletedUris = new LinkedList<>();
        private URI putUri;
        private String putContentType;
        private boolean putIfAbsentUsed;
        private boolean failMkcol;
        private boolean failPut;
        private boolean failGet;
        private boolean failMove;

        private FakeWebDavClient() {
            super("user", "password", httpProperties());
        }

        @Override
        Optional<List<WebDavStorageProviderDefinitionV1.WebDavRemoteResource>> propfind(URI uri, int depth) {
            return propfindResponses.getOrDefault(uri.getPath(), Optional.empty());
        }

        @Override
        void mkcol(URI uri) throws StorageException {
            if (failMkcol) {
                throw new StorageException("mkcol failed");
            }
        }

        @Override
        void put(URI uri, InputStream data, String contentType) throws StorageException {
            putUri = uri;
            putContentType = contentType;
            if (failPut) {
                throw new StorageException("put failed");
            }
        }

        @Override
        void putIfAbsent(URI uri, InputStream data, String contentType) throws StorageException {
            putIfAbsentUsed = true;
            put(uri, data, contentType);
        }

        @Override
        InputStream get(URI uri) throws StorageException {
            if (failGet) {
                throw new StorageException("get failed");
            }
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        void delete(URI uri) {
            deletedUris.add(uri);
        }

        @Override
        void copy(URI sourceUri, URI targetUri) {
        }

        @Override
        void move(URI sourceUri, URI targetUri) throws StorageException {
            if (failMove) {
                throw new StorageException("move failed");
            }
        }
    }
}
