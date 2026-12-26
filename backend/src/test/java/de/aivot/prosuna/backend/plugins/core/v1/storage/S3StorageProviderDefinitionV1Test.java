package de.aivot.prosuna.backend.plugins.core.v1.storage;

import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.v1.storage.S3StorageProviderDefinitionV1;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderMetadataAttribute;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.services.KnownExtensionsService;
import io.minio.BucketExistsArgs;
import io.minio.CopyObjectArgs;
import io.minio.Directive;
import io.minio.Http;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.RemoveObjectsArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.messages.DeleteResult;
import io.minio.messages.Item;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class S3StorageProviderDefinitionV1Test {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void metadataFieldNameReportsMissingInput(String key) {
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(mock(MinioClient.class));
        var attribute = new StorageProviderMetadataAttribute().setKey(key);

        var exception = assertThrows(ResponseException.class, () -> provider.validateMetadataAttributes(List.of(attribute)));

        assertEquals("Geben Sie einen Feldnamen für das Metadaten-Attribut an.", exception.getTitle());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "x-amz-meta-case id",
            "x-amz-meta-größe",
            "x-amz-meta-Größe",
            "x-amz-meta-case:id",
            " x-amz-meta-case-id",
    })
    void metadataFieldNameReportsInvalidCharactersBeforePrefixOrCase(String key) {
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(mock(MinioClient.class));
        var attribute = new StorageProviderMetadataAttribute().setKey(key);

        var exception = assertThrows(ResponseException.class, () -> provider.validateMetadataAttributes(List.of(attribute)));

        var expectedMessage = ("Der Feldname „%s“ des Metadaten-Attributs enthält ungültige Zeichen. " +
                "Verwenden Sie einen Feldnamen wie „x-amz-meta-vorgangs-id“.").formatted(key);
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(expectedMessage, exception.getTitle());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Vorgang", "X-Amz-Meta-vorgang", "X-Amz-Meta-"})
    void metadataFieldNameReportsTheRequiredPrefixBeforeCase(String key) {
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(mock(MinioClient.class));
        var attribute = new StorageProviderMetadataAttribute().setKey(key);

        var exception = assertThrows(ResponseException.class, () -> provider.validateMetadataAttributes(List.of(attribute)));

        assertEquals("Der Feldname „%s“ des Metadaten-Attributs muss mit „x-amz-meta-“ beginnen.".formatted(key),
                exception.getTitle());
    }

    @Test
    void metadataFieldNameReportsMissingSuffixAfterPrefix() {
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(mock(MinioClient.class));
        var attribute = new StorageProviderMetadataAttribute().setKey("x-amz-meta-");

        var exception = assertThrows(ResponseException.class, () -> provider.validateMetadataAttributes(List.of(attribute)));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Geben Sie nach „x-amz-meta-“ einen Feldnamen an.", exception.getTitle());
    }

    @Test
    void metadataFieldNameWithUppercaseReportsTheCaseRestriction() {
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(mock(MinioClient.class));
        var attribute = new StorageProviderMetadataAttribute().setKey("x-amz-meta-Case-id2");

        var exception = assertThrows(ResponseException.class, () -> provider.validateMetadataAttributes(List.of(attribute)));

        assertEquals("Der Feldname „x-amz-meta-Case-id2“ des Metadaten-Attributs darf keine Großbuchstaben enthalten.", exception.getTitle());
    }

    @ParameterizedTest
    @ValueSource(strings = {"x-amz-meta-x", "x-amz-meta-case-id2", "x-amz-meta-case_id.2", "x-amz-meta-!#$%&'*+.^_`|~-"})
    void metadataFieldNameAllowsDigitsAndHttpHeaderPunctuation(String key) {
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(mock(MinioClient.class));
        var attribute = new StorageProviderMetadataAttribute().setKey(key);

        assertDoesNotThrow(() -> provider.validateMetadataAttributes(List.of(attribute)));
    }

    @Test
    void clientGivesUpWhenTheStorageDoesNotAnswer() throws Exception {
        // MinIO would otherwise wait 5 minutes per request, e.g. in the scheduled retry of attachment deletions.
        // The socket is never accepted, so the connection opens but the storage never answers.
        try (var silentStorage = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var secretService = mock(SecretService.class);
            var secret = new SecretEntity();
            when(secretService.retrieve(any(UUID.class))).thenReturn(Optional.of(secret));
            when(secretService.decrypt(secret)).thenReturn("secret-key");
            var properties = new HttpServiceProperties();
            properties.setConnectionTimeoutSeconds(1);
            properties.setReadTimeoutSeconds(1);
            var provider = new S3StorageProviderDefinitionV1(secretService, mock(KnownExtensionsService.class),
                    mock(StorageProviderRepository.class), properties);
            var config = createConfig();
            config.endpoint = "http://127.0.0.1:" + silentStorage.getLocalPort();
            config.accessKey = "access-key";
            config.secretKeySecret = UUID.randomUUID().toString();
            var client = provider.getClient(config);

            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(Exception.class,
                    () -> client.bucketExists(BucketExistsArgs.builder().bucket("bucket").build())));
        }
    }

    @Test
    void createFolderUploadsZeroByteMarkerObject() throws Exception {
        var client = mock(MinioClient.class);
        var provider = new TestS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        var folder = provider.createFolder(config, "/new-folder");

        var putObjectArgsCaptor = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(client).putObject(putObjectArgsCaptor.capture());
        var putObjectArgs = putObjectArgsCaptor.getValue();

        assertEquals("new-folder/", putObjectArgs.object());
        assertEquals(0L, putObjectArgs.objectSize());
        assertEquals("/new-folder/", folder.getPathFromRoot());
    }

    @Test
    void retrieveFolderTreatsSlashObjectAsSubfolder() throws Exception {
        var client = mock(MinioClient.class);
        var item = mock(Item.class);
        when(item.objectName()).thenReturn("empty/");

        Iterable<Result<Item>> objects = List.of(new Result<>(item));
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(objects);

        var provider = new ClientOnlyS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        var folder = provider.retrieveFolder(config, "/", false).orElseThrow();

        assertTrue(folder.getDocuments().isEmpty());
        assertEquals(1, folder.getSubfolders().size());
        assertEquals("/empty/", folder.getSubfolders().get(0).getPathFromRoot());
        verify(client).listObjects(any(ListObjectsArgs.class));
    }

    @Test
    void retrieveFolderReturnsFolderForItsSlashMarker() throws Exception {
        var client = mock(MinioClient.class);
        var item = mock(Item.class);
        when(item.objectName()).thenReturn("empty/");

        Iterable<Result<Item>> objects = List.of(new Result<>(item));
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(objects);

        var provider = new ClientOnlyS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        var folder = provider.retrieveFolder(config, "/empty/", false).orElseThrow();

        assertEquals("/empty/", folder.getPathFromRoot());
        assertTrue(folder.getDocuments().isEmpty());
        assertTrue(folder.getSubfolders().isEmpty());
    }

    @Test
    void retrieveFolderReturnsEmptyRootForEmptyBucket() throws Exception {
        var client = mock(MinioClient.class);
        Iterable<Result<Item>> noObjects = List.of();
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(noObjects);

        var provider = new ClientOnlyS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        var root = provider.rootFolder(config, true);

        assertEquals("/", root.getPathFromRoot());
        assertTrue(root.getDocuments().isEmpty());
        assertTrue(root.getSubfolders().isEmpty());
    }

    @Test
    void retrieveFolderReturnsEmptyForMissingSubfolder() throws Exception {
        var client = mock(MinioClient.class);
        Iterable<Result<Item>> noObjects = List.of();
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(noObjects);

        var provider = new ClientOnlyS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        assertTrue(provider.retrieveFolder(config, "/missing/", false).isEmpty());
    }

    @Test
    void copyFolderDoesNotDeleteTargetWhenSourceFolderIsMissing() throws Exception {
        var client = mock(MinioClient.class);
        Iterable<Result<Item>> noObjects = List.of();
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(noObjects);

        var provider = new TestS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        assertThrows(StorageException.class, () -> provider.copyFolder(config, "/missing/", "/target/"));

        assertTrue(provider.deletedFolders.isEmpty());
        verify(client, never()).copyObject(any());
    }

    @Test
    void moveFolderDoesNotDeleteTargetWhenSourceFolderIsMissing() throws Exception {
        var client = mock(MinioClient.class);
        Iterable<Result<Item>> noObjects = List.of();
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(noObjects);

        var provider = new TestS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        assertThrows(StorageException.class, () -> provider.moveFolder(config, "/missing/", "/target/"));

        assertTrue(provider.deletedFolders.isEmpty());
        verify(client, never()).copyObject(any());
    }

    @Test
    void copyFolderDeletesTargetAfterSourceObjectWasFound() throws Exception {
        var client = mock(MinioClient.class);
        var item = mock(Item.class);
        when(item.objectName()).thenReturn("source/file.txt");

        Iterable<Result<Item>> sourceObjects = List.of(new Result<>(item));
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(sourceObjects);

        var provider = new TestS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        var copiedFolder = provider.copyFolder(config, "/source/", "/target/");

        assertEquals("/target/", copiedFolder.getPathFromRoot());
        assertEquals(List.of("/target/"), provider.deletedFolders);
        verify(client).copyObject(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"x-amz-meta-case id", "x-amz-meta-", "X-Amz-Meta-"})
    void storeDocumentRejectsInvalidMetadataBeforeContactingStorage(String key) {
        var client = mock(MinioClient.class);
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(client);
        var metadata = new StorageItemMetadata();
        metadata.put(key, "example");

        var exception = assertThrows(StorageException.class, () -> provider.storeDocument(
                createConfig(), "/document.pdf", new ByteArrayInputStream(new byte[0]), metadata));

        assertTrue(exception.getMessage().contains("„" + key + "“"));
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @ValueSource(strings = {"x-amz-meta-case id", "x-amz-meta-"})
    void updateDocumentMetadataRejectsInvalidMetadataBeforeContactingStorage(String key) {
        var client = mock(MinioClient.class);
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(client);
        var metadata = new StorageItemMetadata();
        metadata.put(key, "example");

        var exception = assertThrows(StorageException.class, () -> provider.updateDocumentMetadata(
                createConfig(), "/document.pdf", metadata));

        assertTrue(exception.getMessage().contains("„" + key + "“"));
        verifyNoInteractions(client);
    }

    @Test
    void updateDocumentMetadataReplacesMetadataAndPreservesContentType() throws Exception {
        var client = mock(MinioClient.class);
        var statObjectResponse = mock(StatObjectResponse.class);
        when(statObjectResponse.contentType()).thenReturn("application/pdf");
        when(statObjectResponse.size()).thenReturn(123L);
        when(statObjectResponse.userMetadata()).thenReturn(new Http.Headers(Map.of("color", "blue")));
        when(client.statObject(any(StatObjectArgs.class))).thenReturn(statObjectResponse);

        var provider = new TestS3StorageProviderDefinitionV1(client);
        var config = createConfig();
        var metadata = new StorageItemMetadata();
        metadata.put("color", "blue");

        StorageDocument updatedDocument = provider.updateDocumentMetadata(config, "/document.pdf", metadata);

        var copyObjectArgsCaptor = ArgumentCaptor.forClass(CopyObjectArgs.class);
        verify(client).copyObject(copyObjectArgsCaptor.capture());
        var copyObjectArgs = copyObjectArgsCaptor.getValue();

        assertEquals(Directive.REPLACE, copyObjectArgs.metadataDirective());
        assertTrue(copyObjectArgs.userMetadata().entries().stream()
                .anyMatch(entry -> "blue".equals(entry.getValue())));
        assertTrue(copyObjectArgs.headers().get("Content-Type").contains("application/pdf"));
        assertEquals("/document.pdf", updatedDocument.getPathFromRoot());
        assertEquals("blue", updatedDocument.getMetadata().get("x-amz-meta-color"));
    }

    @Test
    void retrieveDocumentUsesLastModifiedAsTimestamps() throws Exception {
        var client = mock(MinioClient.class);
        var statObjectResponse = mock(StatObjectResponse.class);
        var lastModified = ZonedDateTime.parse("2026-01-02T03:04:05Z");
        when(statObjectResponse.size()).thenReturn(123L);
        when(statObjectResponse.userMetadata()).thenReturn(new Http.Headers());
        when(statObjectResponse.lastModified()).thenReturn(lastModified);
        when(client.statObject(any(StatObjectArgs.class))).thenReturn(statObjectResponse);

        var provider = new TestS3StorageProviderDefinitionV1(client);
        var config = createConfig();

        var document = provider.retrieveDocument(config, "/document.pdf").orElseThrow();

        assertEquals(lastModified.toInstant(), document.getCreated());
        assertEquals(lastModified.toInstant(), document.getUpdated());
    }

    @Test
    void writableCheckUsesAUniqueObjectAndRemovesIt() throws Exception {
        var client = mock(MinioClient.class);
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);
        var provider = new ClientOnlyS3StorageProviderDefinitionV1(client);

        provider.testConnection(createConfig(), true);
        provider.testConnection(createConfig(), true);

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        var removeArguments = ArgumentCaptor.forClass(RemoveObjectArgs.class);
        verify(client, times(2)).putObject(putArguments.capture());
        verify(client, times(2)).removeObject(removeArguments.capture());

        var firstName = putArguments.getAllValues().get(0).object();
        var secondName = putArguments.getAllValues().get(1).object();
        // A fixed name would overwrite and remove an object of that name that already exists in the bucket.
        assertTrue(firstName.startsWith("permissions-check-temp-"));
        assertNotEquals(firstName, secondName);
        assertEquals(firstName, removeArguments.getAllValues().get(0).object());
        assertEquals(secondName, removeArguments.getAllValues().get(1).object());
    }

    @Test
    void deleteFolderRunsTheLazyRemovalOfTheListedObjects() throws Exception {
        var client = mock(MinioClient.class);
        var item = mock(Item.class);
        when(item.objectName()).thenReturn("folder/file.txt");
        Iterable<Result<Item>> listedObjects = List.of(new Result<>(item));
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(listedObjects);

        // The MinIO client only sends the removal while the returned result is iterated.
        var removalRequested = new AtomicBoolean();
        Iterable<Result<DeleteResult.Error>> removal = () -> {
            removalRequested.set(true);
            return Collections.emptyIterator();
        };
        when(client.removeObjects(any(RemoveObjectsArgs.class))).thenReturn(removal);

        new ClientOnlyS3StorageProviderDefinitionV1(client).deleteFolder(createConfig(), "/folder/");

        assertTrue(removalRequested.get());
    }

    @Test
    void deleteFolderReportsObjectsThatCouldNotBeRemoved() throws Exception {
        var client = mock(MinioClient.class);
        var item = mock(Item.class);
        when(item.objectName()).thenReturn("folder/file.txt");
        Iterable<Result<Item>> listedObjects = List.of(new Result<>(item));
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(listedObjects);

        var error = mock(DeleteResult.Error.class);
        when(error.objectName()).thenReturn("folder/file.txt");
        Iterable<Result<DeleteResult.Error>> removal = List.of(new Result<>(error));
        when(client.removeObjects(any(RemoveObjectsArgs.class))).thenReturn(removal);

        var exception = assertThrows(
                StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).deleteFolder(createConfig(), "/folder/")
        );

        assertTrue(exception.getMessage().contains("folder/file.txt"));
    }

    @Test
    void deleteFolderSkipsTheRemovalForAnEmptyFolder() throws Exception {
        var client = mock(MinioClient.class);
        Iterable<Result<Item>> listedObjects = List.of();
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(listedObjects);

        new ClientOnlyS3StorageProviderDefinitionV1(client).deleteFolder(createConfig(), "/folder/");

        verify(client, never()).removeObjects(any());
    }

    private static S3StorageProviderDefinitionV1.Config createConfig() {
        var config = new S3StorageProviderDefinitionV1.Config();
        config.bucket = "bucket";
        return config;
    }

    private static final class TestS3StorageProviderDefinitionV1 extends S3StorageProviderDefinitionV1 {
        private final MinioClient client;
        private final List<String> deletedFolders = new LinkedList<>();

        private TestS3StorageProviderDefinitionV1(MinioClient client) {
            super(mock(SecretService.class), mock(KnownExtensionsService.class), mock(StorageProviderRepository.class),
                    new HttpServiceProperties());
            this.client = client;
        }

        @Override
        MinioClient getClient(Config config) {
            return client;
        }

        @Override
        public void deleteFolder(Config config, String path) {
            deletedFolders.add(path);
        }

        @Override
        public Optional<StorageFolder> retrieveFolder(Config config, String pathFromRoot, boolean recursive) {
            return Optional.of(new StorageFolder(
                    pathFromRoot,
                    "target",
                    new LinkedList<>(),
                    new LinkedList<>(),
                    recursive
            ));
        }
    }

    private static final class ClientOnlyS3StorageProviderDefinitionV1 extends S3StorageProviderDefinitionV1 {
        private final MinioClient client;

        private ClientOnlyS3StorageProviderDefinitionV1(MinioClient client) {
            super(mock(SecretService.class), mock(KnownExtensionsService.class), mock(StorageProviderRepository.class),
                    new HttpServiceProperties());
            this.client = client;
        }

        @Override
        MinioClient getClient(Config config) {
            return client;
        }
    }
}
