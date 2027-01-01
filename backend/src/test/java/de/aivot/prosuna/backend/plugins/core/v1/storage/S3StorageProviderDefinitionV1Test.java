package de.aivot.prosuna.backend.plugins.core.v1.storage;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.v1.storage.S3StorageProviderDefinitionV1;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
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
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.Http;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.RemoveObjectsArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import io.minio.errors.MinioException;
import io.minio.messages.DeleteResult;
import io.minio.messages.ErrorResponse;
import io.minio.messages.Item;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import javax.net.ssl.SSLHandshakeException;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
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
            var client = provider.getClient(config, S3Client.newHttpClient());

            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(Exception.class,
                    () -> client.bucketExists(BucketExistsArgs.builder().bucket("bucket").build())));
        }
    }

    @Test
    void connectionTestOfARealClientExplainsThatTheStorageDidNotAnswerInTime() throws Exception {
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

            var exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(StorageException.class, () -> provider.testConnection(config, false)));

            // Depending on which of its time limits ends first, the HTTP client reports this in two ways. Both have to
            // lead to this message.
            assertEquals("Die Verbindung zum S3-kompatiblen Speicher konnte nicht hergestellt werden. Der Speicher hat nicht rechtzeitig geantwortet.",
                    exception.getMessage());
        }
    }

    @Test
    void connectionTestOfARealClientExplainsThatNothingAnswersUnderTheEndpoint() throws Exception {
        int unusedPort;
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            unusedPort = socket.getLocalPort();
        }
        var secretService = mock(SecretService.class);
        var secret = new SecretEntity();
        when(secretService.retrieve(any(UUID.class))).thenReturn(Optional.of(secret));
        when(secretService.decrypt(secret)).thenReturn("secret-key");
        var provider = new S3StorageProviderDefinitionV1(secretService, mock(KnownExtensionsService.class),
                mock(StorageProviderRepository.class), new HttpServiceProperties());
        var config = createConfig();
        config.endpoint = "http://127.0.0.1:" + unusedPort;
        config.accessKey = "access-key";
        config.secretKeySecret = UUID.randomUUID().toString();

        var exception = assertThrows(StorageException.class, () -> provider.testConnection(config, false));

        assertEquals("Die Verbindung zum S3-kompatiblen Speicher konnte nicht hergestellt werden. "
                + "Der Speicher ist unter dem angegebenen Endpoint nicht erreichbar. Prüfen Sie Adresse und Port.", exception.getMessage());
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
        var client = writableCheckClient();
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
    void writableCheckOnlyCreatesItsObjectIfTheNameIsFree() throws Exception {
        var client = writableCheckClient();

        new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true);

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(client).putObject(putArguments.capture());
        // The storage rejects the write instead of replacing an object that already has this name.
        assertEquals("*", ifNoneMatch(putArguments.getValue()));
        assertEquals("bucket", putArguments.getValue().bucket());
    }

    @Test
    void connectionTestWithoutWritableCheckChangesNothing() throws Exception {
        var client = writableCheckClient();

        new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), false);

        verify(client, never()).putObject(any(PutObjectArgs.class));
        verify(client, never()).removeObject(any(RemoveObjectArgs.class));
    }

    @Test
    void writableCheckReportsAMissingWritePermissionAndRemovesNothing() throws Exception {
        var client = writableCheckClient();
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(s3Error("AccessDenied"));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        assertTrue(exception.getMessage().contains("zu schreiben"), exception.getMessage());
        assertFalse(exception.getMessage().contains("löschen"), exception.getMessage());
        verify(client, never()).removeObject(any(RemoveObjectArgs.class));
    }

    @Test
    void writableCheckReportsAMissingDeletePermissionAndNamesTheRemainingObject() throws Exception {
        var client = writableCheckClient();
        doThrow(s3Error("AccessDenied")).when(client).removeObject(any(RemoveObjectArgs.class));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(client).putObject(putArguments.capture());
        // Writing worked, so the message must not blame the write permission.
        assertTrue(exception.getMessage().contains("zu löschen"), exception.getMessage());
        assertFalse(exception.getMessage().contains("zu schreiben"), exception.getMessage());
        // The object stays in the bucket; its name lets an administrator remove it.
        assertTrue(exception.getMessage().contains(putArguments.getValue().object()), exception.getMessage());
    }

    @Test
    void writableCheckNamesAnObjectItCouldNotRemoveForAnotherReason() throws Exception {
        var client = writableCheckClient();
        doThrow(s3Error("InternalError")).when(client).removeObject(any(RemoveObjectArgs.class));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(client).putObject(putArguments.capture());
        assertTrue(exception.getMessage().contains(putArguments.getValue().object()), exception.getMessage());
        // The reason is unknown, so the message must not claim a missing permission.
        assertFalse(exception.getMessage().contains("Recht"), exception.getMessage());
    }

    @Test
    void writableCheckLeavesAnObjectOfTheSameNameUntouched() throws Exception {
        var client = writableCheckClient();
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(s3Error("PreconditionFailed"));
        // The object under the name of the test object belongs to someone else.
        when(client.getObject(any(GetObjectArgs.class))).thenAnswer(invocation -> storedObject("fremder Inhalt"));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        assertTrue(exception.getMessage().contains("existiert bereits"), exception.getMessage());
        verify(client, never()).removeObject(any(RemoveObjectArgs.class));
        verify(client, times(1)).putObject(any(PutObjectArgs.class));
    }

    @Test
    void writableCheckRemovesItsOwnObjectWhenARepeatedRequestFindsIt() throws Exception {
        var client = writableCheckClient();
        // The HTTP client repeats a request whose answer was lost, and the repetition then meets the object that
        // the first attempt created.
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(s3Error("PreconditionFailed"));
        when(client.getObject(any(GetObjectArgs.class))).thenAnswer(invocation -> ownObject(invocation.getArgument(0)));

        new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true);

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        var removeArguments = ArgumentCaptor.forClass(RemoveObjectArgs.class);
        verify(client).putObject(putArguments.capture());
        verify(client).removeObject(removeArguments.capture());
        assertEquals(putArguments.getValue().object(), removeArguments.getValue().object());
    }

    @Test
    void writableCheckWorksWithAStorageThatDoesNotSupportConditionalWrites() throws Exception {
        var client = writableCheckClient();
        when(client.putObject(any(PutObjectArgs.class)))
                .thenThrow(s3Error("NotImplemented"))
                .thenReturn(null);

        new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true);

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        var removeArguments = ArgumentCaptor.forClass(RemoveObjectArgs.class);
        verify(client, times(2)).putObject(putArguments.capture());
        verify(client).removeObject(removeArguments.capture());
        var conditionalWrite = putArguments.getAllValues().get(0);
        var plainWrite = putArguments.getAllValues().get(1);
        assertEquals("*", ifNoneMatch(conditionalWrite));
        assertNull(ifNoneMatch(plainWrite));
        // The second attempt keeps the unique name, which is the remaining protection of existing objects.
        assertEquals(conditionalWrite.object(), plainWrite.object());
        assertEquals(plainWrite.object(), removeArguments.getValue().object());
    }

    @Test
    void writableCheckReportsAMissingWritePermissionOfAStorageWithoutConditionalWrites() throws Exception {
        var client = writableCheckClient();
        when(client.putObject(any(PutObjectArgs.class)))
                .thenThrow(s3Error("NotImplemented"))
                .thenThrow(s3Error("AccessDenied"));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        assertTrue(exception.getMessage().contains("zu schreiben"), exception.getMessage());
        verify(client, never()).removeObject(any(RemoveObjectArgs.class));
    }

    @ParameterizedTest
    @MethodSource("failuresWithoutAnAnswerOfTheStorage")
    void writableCheckRemovesItsObjectWhenTheOutcomeOfTheWriteIsUnknown(Exception failure) throws Exception {
        var client = writableCheckClient();
        // The connection broke after the storage had stored the object.
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(failure);
        when(client.getObject(any(GetObjectArgs.class))).thenAnswer(invocation -> ownObject(invocation.getArgument(0)));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        assertSame(rootCause(failure), rootCause(exception));

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        var removeArguments = ArgumentCaptor.forClass(RemoveObjectArgs.class);
        verify(client).putObject(putArguments.capture());
        verify(client).removeObject(removeArguments.capture());
        assertEquals(putArguments.getValue().object(), removeArguments.getValue().object());
    }

    @ParameterizedTest
    @MethodSource("failuresWithoutAnAnswerOfTheStorage")
    void writableCheckRemovesNothingWhenTheWriteNeverReachedTheStorage(Exception failure) throws Exception {
        var client = writableCheckClient();
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(failure);
        when(client.getObject(any(GetObjectArgs.class))).thenThrow(s3Error("NoSuchKey"));

        assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        verify(client, never()).removeObject(any(RemoveObjectArgs.class));
    }

    @ParameterizedTest
    @MethodSource("failuresWithoutAnAnswerOfTheStorage")
    void writableCheckRemovesNothingWhenItCannotTellWhetherTheObjectIsItsOwn(Exception failure) throws Exception {
        var client = writableCheckClient();
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(failure);
        // The storage stays unreachable, so the check has no proof that an object of this name is its own.
        when(client.getObject(any(GetObjectArgs.class))).thenThrow(failure);

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        assertSame(rootCause(failure), rootCause(exception));
        verify(client, never()).removeObject(any(RemoveObjectArgs.class));
    }

    @ParameterizedTest
    @MethodSource("failuresWithoutAnAnswerOfTheStorage")
    void writableCheckNamesItsObjectWhenTheAnswerToTheRemovalIsLost(Exception failure) throws Exception {
        var client = writableCheckClient();
        doThrow(failure).when(client).removeObject(any(RemoveObjectArgs.class));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        var putArguments = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(client).putObject(putArguments.capture());
        assertTrue(exception.getMessage().contains(putArguments.getValue().object()), exception.getMessage());
        assertFalse(exception.getMessage().contains("Recht"), exception.getMessage());
    }

    @ParameterizedTest
    @MethodSource("failuresWithoutAnAnswerOfTheStorage")
    void writableCheckReportsTheWriteFailureWhenTheCleanupFailsAsWell(Exception writeFailure) throws Exception {
        var client = writableCheckClient();
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(writeFailure);
        when(client.getObject(any(GetObjectArgs.class))).thenAnswer(invocation -> ownObject(invocation.getArgument(0)));
        doThrow(new IllegalStateException(new IOException("Connection reset"))).when(client).removeObject(any(RemoveObjectArgs.class));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), true));

        assertSame(rootCause(writeFailure), rootCause(exception));
    }


    private static final String CONNECTION_FAILED = "Die Verbindung zum S3-kompatiblen Speicher konnte nicht hergestellt werden.";

    @ParameterizedTest(name = "{0}")
    @MethodSource("failedConnections")
    void connectionTestExplainsWhyTheStorageCouldNotBeReached(String description, IOException failure, String expectedMessage) throws Exception {
        var client = mock(MinioClient.class);
        // The library reports a connection that failed as an unchecked exception.
        when(client.bucketExists(any(BucketExistsArgs.class))).thenThrow(new IllegalStateException(failure));

        var exception = assertThrows(StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).testConnection(createConfig(), false));

        assertEquals(expectedMessage, exception.getMessage());
        assertSame(failure, rootCause(exception));
    }

    private static Stream<Arguments> failedConnections() {
        return Stream.of(
                arguments("refused connection", new ConnectException("Connection refused"),
                        CONNECTION_FAILED + " Der Speicher ist unter dem angegebenen Endpoint nicht erreichbar. Prüfen Sie Adresse und Port."),
                arguments("no answer in time", new SocketTimeoutException("Read timed out"),
                        CONNECTION_FAILED + " Der Speicher hat nicht rechtzeitig geantwortet."),
                arguments("unknown server name", new UnknownHostException("storage.invalid"),
                        CONNECTION_FAILED + " Der Servername im Endpoint wurde nicht gefunden. Prüfen Sie die Schreibweise."),
                arguments("failed encryption", new SSLHandshakeException("PKIX path building failed"),
                        CONNECTION_FAILED + " Die verschlüsselte Verbindung (HTTPS) konnte nicht aufgebaut werden. "
                                + "Prüfen Sie, ob der Endpoint HTTPS anbietet und ob der Prosuna-Server sein Zertifikat akzeptiert."),
                // The reason is unknown, so the message does not guess one.
                arguments("connection that broke off", new EOFException("unexpected end of stream"), CONNECTION_FAILED)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void everyOperationReportsAFailedConnectionInsteadOfAnInternalError(String name, Operation operation) {
        var client = mock(MinioClient.class, invocation -> {
            throw new IllegalStateException(new ConnectException("Connection refused"));
        });

        var exception = assertThrows(StorageException.class,
                () -> operation.run(new ClientOnlyS3StorageProviderDefinitionV1(client), createConfig()));

        assertEquals(CONNECTION_FAILED + " Der Speicher ist unter dem angegebenen Endpoint nicht erreichbar. Prüfen Sie Adresse und Port.",
                exception.getMessage());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void everyOperationReportsAFailedConnectionThatBreaksWhileAListingIsRead(String name, Operation operation) throws Exception {
        // The library loads listings while they are read and then reports the failed connection from the iterator.
        Iterable<Result<Item>> listing = () -> new Iterator<>() {
            @Override
            public boolean hasNext() {
                throw new IllegalStateException(new ConnectException("Connection refused"));
            }

            @Override
            public Result<Item> next() {
                throw new NoSuchElementException();
            }
        };
        var client = mock(MinioClient.class, invocation -> {
            if (Iterable.class.equals(invocation.getMethod().getReturnType())) {
                return listing;
            }
            throw new IllegalStateException(new ConnectException("Connection refused"));
        });

        var exception = assertThrows(StorageException.class,
                () -> operation.run(new ClientOnlyS3StorageProviderDefinitionV1(client), createConfig()));

        assertTrue(exception.getMessage().startsWith(CONNECTION_FAILED), exception.getMessage());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void everyOperationReportsAnInvalidBucketNameBeforeContactingTheStorage(String name, Operation operation) {
        var client = mock(MinioClient.class);
        var config = createConfig();
        config.bucket = "Mein_Bucket";

        var exception = assertThrows(StorageException.class,
                () -> operation.run(new ClientOnlyS3StorageProviderDefinitionV1(client), config));

        assertEquals(INVALID_BUCKET_NAME.formatted("Mein_Bucket") + BUCKET_NAME_RULES, exception.getMessage());
        verifyNoInteractions(client);
    }

    private static Stream<Arguments> operations() {
        return Stream.of(
                arguments("testConnection", (Operation) (provider, config) -> provider.testConnection(config, false)),
                arguments("testConnection with the writable check", (Operation) (provider, config) -> provider.testConnection(config, true)),
                arguments("retrieveFolder", (Operation) (provider, config) -> provider.retrieveFolder(config, "/ordner/", false)),
                arguments("retrieveFolder with subfolders", (Operation) (provider, config) -> provider.retrieveFolder(config, "/", true)),
                arguments("createFolder", (Operation) (provider, config) -> provider.createFolder(config, "/ordner/")),
                arguments("copyFolder", (Operation) (provider, config) -> provider.copyFolder(config, "/quelle/", "/ziel/")),
                arguments("moveFolder", (Operation) (provider, config) -> provider.moveFolder(config, "/quelle/", "/ziel/")),
                arguments("deleteFolder", (Operation) (provider, config) -> provider.deleteFolder(config, "/ordner/")),
                arguments("storeDocument", (Operation) (provider, config) -> provider.storeDocument(
                        config, "/datei.txt", new ByteArrayInputStream(new byte[0]), StorageItemMetadata.empty())),
                arguments("updateDocumentMetadata", (Operation) (provider, config) -> provider.updateDocumentMetadata(
                        config, "/datei.txt", StorageItemMetadata.empty())),
                arguments("retrieveDocument", (Operation) (provider, config) -> provider.retrieveDocument(config, "/datei.txt")),
                arguments("retrieveDocumentContent", (Operation) (provider, config) -> provider.retrieveDocumentContent(config, "/datei.txt")),
                arguments("documentExists", (Operation) (provider, config) -> provider.documentExists(config, "/datei.txt")),
                arguments("copyDocument", (Operation) (provider, config) -> provider.copyDocument(config, "/datei.txt", "/kopie.txt")),
                arguments("moveDocument", (Operation) (provider, config) -> provider.moveDocument(config, "/datei.txt", "/ziel.txt")),
                arguments("deleteDocument", (Operation) (provider, config) -> provider.deleteDocument(config, "/datei.txt"))
        );
    }

    @FunctionalInterface
    private interface Operation {
        void run(S3StorageProviderDefinitionV1 provider, S3StorageProviderDefinitionV1.Config config) throws Exception;
    }

    @Test
    void anAnswerOfTheStorageKeepsTheMessageOfItsOperation() throws Exception {
        var client = mock(MinioClient.class);
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(s3Error("InternalError"));

        var exception = assertThrows(StorageException.class, () -> new ClientOnlyS3StorageProviderDefinitionV1(client)
                .storeDocument(createConfig(), "/datei.txt", new ByteArrayInputStream(new byte[0]), StorageItemMetadata.empty()));

        assertEquals("Die Datei konnte nicht im S3-kompatiblen Speicher gespeichert werden.", exception.getMessage());
    }

    /** The file is at the target, so its details still belong into the result and the storage index. */
    @Test
    void readsWhatAnUploadHasCreatedAlthoughTheTaskHasEndedMeanwhile() throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var storage = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        storage.createContext("/", exchange -> {
            exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
            received.add(exchange.getRequestMethod());
            exchange.getResponseHeaders().add("ETag", "\"1\"");
            exchange.getResponseHeaders().add("Last-Modified", "Fri, 01 Jan 2027 10:00:00 GMT");
            if (exchange.getRequestMethod().equals("HEAD")) exchange.getResponseHeaders().add("Content-Length", "7");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        storage.start();
        var provider = new S3StorageProviderDefinitionV1(mock(SecretService.class), mock(KnownExtensionsService.class),
                mock(StorageProviderRepository.class), new HttpServiceProperties()) {
            @Override
            MinioClient getClient(Config config, OkHttpClient httpClient) {
                return MinioClient.builder().endpoint("http://127.0.0.1:" + storage.getAddress().getPort())
                        .credentials("access-key", "secret-key").region("us-east-1").httpClient(httpClient).build();
            }
        };

        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (received.contains("PUT")) return false;
            request.run();
            return true;
        })) {
            assertEquals(7L, provider.storeDocument(createConfig(), "/datei.txt", new ByteArrayInputStream(new byte[7]), StorageItemMetadata.empty()).getSizeInBytes());
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> provider.retrieveDocument(createConfig(), "/datei.txt"));
        } finally {
            storage.stop(0);
        }

        assertEquals(List.of("PUT", "HEAD"), received);
    }

    private static final String INVALID_BUCKET_NAME = "Der Bucket-Name „%s“ ist kein gültiger S3-Bucket-Name. ";
    private static final String BUCKET_NAME_RULES = "Er muss 3 bis 63 Zeichen lang sein, darf nur Kleinbuchstaben, Ziffern, Punkte und Bindestriche "
            + "enthalten und muss mit einem Buchstaben oder einer Ziffer beginnen und enden.";
    private static final String BUCKET_NAME_SEPARATORS = "Zwei Punkte hintereinander und ein Punkt direkt neben einem Bindestrich sind nicht erlaubt.";
    private static final String BUCKET_NAME_IP_ADDRESS = "Er darf nicht wie eine IP-Adresse aufgebaut sein.";

    @ParameterizedTest
    @ValueSource(strings = {"ab", "Mein-Bucket", "mein_bucket", "mein bucket", "-bucket", "bucket-", "bucket.", "bücket",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void configurationRejectsABucketNameOfTheWrongLengthOrWithOtherCharacters(String bucket) {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration("https://s3.example.org", bucket));

        assertInvalidField(exception, "bucket", INVALID_BUCKET_NAME.formatted(bucket) + BUCKET_NAME_RULES);
    }

    @ParameterizedTest
    @ValueSource(strings = {"mein..bucket", "mein.-bucket", "mein-.bucket"})
    void configurationRejectsABucketNameWithAdjacentSeparators(String bucket) {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration("https://s3.example.org", bucket));

        assertInvalidField(exception, "bucket", INVALID_BUCKET_NAME.formatted(bucket) + BUCKET_NAME_SEPARATORS);
    }

    @Test
    void configurationRejectsABucketNameThatLooksLikeAnIpAddress() {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration("https://s3.example.org", "192.168.1.1"));

        assertInvalidField(exception, "bucket", INVALID_BUCKET_NAME.formatted("192.168.1.1") + BUCKET_NAME_IP_ADDRESS);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void configurationAsksForAMissingBucketName(String bucket) {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration("https://s3.example.org", bucket));

        assertInvalidField(exception, "bucket", "Geben Sie einen Bucket-Namen an.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "mein-bucket", "mein.bucket", "bucket-2026", "0bucket9",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void configurationAcceptsAValidBucketName(String bucket) {
        assertDoesNotThrow(() -> validateConfiguration("https://s3.example.org", bucket));
    }

    private static final String INVALID_ENDPOINT = "Der Endpoint „%s“ ist keine gültige Adresse. "
            + "Geben Sie die Adresse des Speichers mit http:// oder https:// an, zum Beispiel https://s3.example.org.";
    private static final String ENDPOINT_WITH_PATH = "Der Endpoint „%s“ darf keinen Pfad enthalten. "
            + "Geben Sie nur die Adresse des Speichers an, zum Beispiel https://s3.example.org.";

    @ParameterizedTest
    @ValueSource(strings = {"localhost:9000", "ftp://localhost", "http://local host:9000", "https://"})
    void configurationRejectsAnEndpointThatIsNoAddress(String endpoint) {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration(endpoint, "bucket"));

        assertInvalidField(exception, "endpoint", INVALID_ENDPOINT.formatted(endpoint));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://s3.example.org/daten", "http://localhost:9000/bucket/ordner"})
    void configurationRejectsAnEndpointWithAPath(String endpoint) {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration(endpoint, "bucket"));

        assertInvalidField(exception, "endpoint", ENDPOINT_WITH_PATH.formatted(endpoint));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void configurationAsksForAMissingEndpoint(String endpoint) {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration(endpoint, "bucket"));

        assertInvalidField(exception, "endpoint", "Geben Sie einen Endpoint an.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:9000", "http://localhost:9000/", "https://s3.example.org", "https://s3.eu-central-1.amazonaws.com", "http://192.168.1.10:9000"})
    void configurationAcceptsAValidEndpoint(String endpoint) {
        assertDoesNotThrow(() -> validateConfiguration(endpoint, "bucket"));
    }

    @Test
    void configurationReportsAnInvalidEndpointAndBucketNameTogether() {
        var exception = assertThrows(ResponseException.class, () -> validateConfiguration("localhost:9000", "Mein_Bucket"));

        var errors = fieldErrors(exception);
        assertEquals(INVALID_ENDPOINT.formatted("localhost:9000"), errors.get("endpoint"));
        assertEquals(INVALID_BUCKET_NAME.formatted("Mein_Bucket") + BUCKET_NAME_RULES, errors.get("bucket"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost:9000", "https://s3.example.org/daten"})
    void clientReportsAnInvalidEndpointOfAStoredProvider(String endpoint) {
        // A provider that was saved before the endpoint was validated can still carry such an endpoint.
        var secretService = mock(SecretService.class);
        var provider = new S3StorageProviderDefinitionV1(secretService, mock(KnownExtensionsService.class),
                mock(StorageProviderRepository.class), new HttpServiceProperties());
        var config = createConfig();
        config.endpoint = endpoint;
        config.accessKey = "access-key";
        config.secretKeySecret = UUID.randomUUID().toString();

        var exception = assertThrows(StorageException.class, () -> provider.testConnection(config, false));

        assertTrue(exception.getMessage().startsWith("Der Endpoint „" + endpoint + "“ "), exception.getMessage());
        verifyNoInteractions(secretService);
    }

    private static void validateConfiguration(String endpoint, String bucket) throws ResponseException {
        var provider = new S3StorageProviderDefinitionV1(mock(SecretService.class), mock(KnownExtensionsService.class),
                mock(StorageProviderRepository.class), new HttpServiceProperties());
        var config = createConfig();
        config.endpoint = endpoint;
        config.bucket = bucket;

        provider.validateConfiguration(new StorageProviderEntity().setId(1), config);
    }

    private static void assertInvalidField(ResponseException exception, String field, String message) {
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(message, exception.getMessage());
        // The message appears at the field of the configuration form.
        assertEquals(Map.of(field, message), fieldErrors(exception));
    }

    private static Map<String, String> fieldErrors(ResponseException exception) {
        var details = assertInstanceOf(DerivedRuntimeElementData.class, exception.getDetails());
        return details.getElementStates().entrySet().stream()
                .filter(entry -> entry.getValue().getError() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getError()));
    }

    private static Throwable rootCause(Throwable failure) {
        var cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    /**
     * How a request ends that the storage did not answer. The S3 client reports a failed or interrupted connection
     * as an unchecked exception and an answer it cannot read as its own exception.
     */
    private static Stream<Exception> failuresWithoutAnAnswerOfTheStorage() {
        return Stream.of(
                new IllegalStateException(new IOException("unexpected end of stream")),
                new MinioException("Invalid response")
        );
    }

    /** A client for a bucket that exists and accepts every request unless a test says otherwise. */
    private static MinioClient writableCheckClient() throws Exception {
        var client = mock(MinioClient.class);
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);
        return client;
    }

    private static ErrorResponseException s3Error(String code) {
        var error = new ErrorResponse(code, "Message of the storage", "bucket", "object", "/bucket/object", "request", "host");
        // The exception describes itself with the HTTP exchange, so it needs one to be printed in a test report.
        var response = new okhttp3.Response.Builder()
                .request(new okhttp3.Request.Builder().url("http://localhost/bucket/object").build())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(400)
                .message(code)
                .build();
        return new ErrorResponseException(error, response, null);
    }

    private static String ifNoneMatch(PutObjectArgs arguments) {
        return arguments.headers() == null ? null : arguments.headers().getFirst("If-None-Match");
    }

    /** The object as the writable check stores it: its content repeats its unique name. */
    private static GetObjectResponse ownObject(GetObjectArgs arguments) {
        return storedObject(arguments.object());
    }

    private static GetObjectResponse storedObject(String content) {
        return new GetObjectResponse(new okhttp3.Headers.Builder().build(), "bucket", "us-east-1", "object",
                new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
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

    @ParameterizedTest
    @ValueSource(strings = {"/", ""})
    void deleteFolderRefusesTheRootWithoutTouchingTheBucket(String rootPath) {
        var client = mock(MinioClient.class);

        var exception = assertThrows(
                StorageException.class,
                () -> new ClientOnlyS3StorageProviderDefinitionV1(client).deleteFolder(createConfig(), rootPath)
        );

        assertEquals("Das Stammverzeichnis des S3-kompatiblen Speichers kann nicht gelöscht werden.", exception.getMessage());
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/folder/", "/folder", "folder"})
    void deleteFolderListsOnlyTheObjectsBelowTheFolder(String folderPath) throws Exception {
        var client = mock(MinioClient.class);
        Iterable<Result<Item>> listedObjects = List.of();
        when(client.listObjects(any(ListObjectsArgs.class))).thenReturn(listedObjects);

        new ClientOnlyS3StorageProviderDefinitionV1(client).deleteFolder(createConfig(), folderPath);

        var listing = ArgumentCaptor.forClass(ListObjectsArgs.class);
        verify(client).listObjects(listing.capture());
        assertEquals("folder/", listing.getValue().prefix());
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
        MinioClient getClient(Config config, OkHttpClient httpClient) {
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
        MinioClient getClient(Config config, OkHttpClient httpClient) {
            return client;
        }
    }
}
