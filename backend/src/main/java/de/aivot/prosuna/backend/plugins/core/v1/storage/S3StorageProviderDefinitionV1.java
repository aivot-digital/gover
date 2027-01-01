package de.aivot.prosuna.backend.plugins.core.v1.storage;

import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageConnectionFailure;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.filters.StorageProviderFilter;
import de.aivot.prosuna.backend.storage.models.*;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.services.KnownExtensionsService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.StringUtils;
import io.minio.*;
import io.minio.errors.*;
import io.minio.messages.DeleteRequest;
import io.minio.messages.Item;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import okhttp3.OkHttpClient;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
public class S3StorageProviderDefinitionV1 implements StorageProviderDefinition<S3StorageProviderDefinitionV1.Config> {
    private static final String ACCESS_DENIED_ERROR_CODE = "AccessDenied";
    private static final String PRECONDITION_FAILED_ERROR_CODE = "PreconditionFailed";
    // S3 answers a request header it does not support with this code.
    private static final String NOT_IMPLEMENTED_ERROR_CODE = "NotImplemented";
    private static final int MAX_OBJECT_KEY_BYTES = 1024;
    private static final String WRITABLE_CHECK_OBJECT_PREFIX = "permissions-check-temp-";
    private static final String WRITABLE_CHECK_FAILED_MESSAGE = "Fehler beim Überprüfen der Schreibberechtigung im S3-kompatiblen Speicher.";
    private static final String CONNECTION_FAILED_MESSAGE = "Die Verbindung zum S3-kompatiblen Speicher konnte nicht hergestellt werden.";

    // The general rule for bucket names: 3 to 63 characters, lowercase letters, digits, dots and hyphens, starting and
    // ending with a letter or a digit. It only selects the explanation; the S3 client decides whether a name is valid.
    private static final Pattern BUCKET_NAME_LENGTH_AND_CHARACTERS = Pattern.compile("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");
    private static final Pattern IP_ADDRESS_SHAPE = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private final SecretService secretService;
    private final KnownExtensionsService knownExtensionsService;
    private final StorageProviderRepository storageProviderRepository;
    private final HttpServiceProperties httpServiceProperties;

    // TODO: Maybe cache MinioClients for better performance

    public S3StorageProviderDefinitionV1(SecretService secretService,
                                         KnownExtensionsService knownExtensionsService,
                                         StorageProviderRepository storageProviderRepository,
                                         HttpServiceProperties httpServiceProperties) {
        this.secretService = secretService;
        this.knownExtensionsService = knownExtensionsService;
        this.storageProviderRepository = storageProviderRepository;
        this.httpServiceProperties = httpServiceProperties;
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "s3_storage";
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getName() {
        return "S3-Speicheranbieter";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Speichert Dateien auf einem S3-kompatiblen Objektspeicher.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Bindet einen Amazon-S3-kompatiblen Objektspeicher als Prosuna-Speicheranbieter ein.

                Über Endpoint, Bucket und Zugangsdaten kann sowohl Amazon S3 als auch ein kompatibler Dienst angebunden werden. Der Anbieter unterstützt die Verwaltung von Dateien und Ordnerstrukturen sowie das Speichern von Metadatenattributen an den abgelegten Objekten.
                """;
    }

    @Nonnull
    @Override
    public Boolean getSupportsMetadataAttributes() {
        return true;
    }

    @Override
    public void validateConfiguration(@Nonnull StorageProviderEntity provider, Config config) throws ResponseException {
        // The S3 client rejects such an endpoint or bucket name on every request, so the provider could never be used.
        var invalidEndpoint = describeInvalidEndpoint(config.endpoint);
        var invalidBucketName = describeInvalidBucketName(config.bucket);
        if (invalidEndpoint != null || invalidBucketName != null) {
            var derivedRuntimeData = new DerivedRuntimeElementData();
            if (invalidEndpoint != null) {
                derivedRuntimeData.putError("endpoint", invalidEndpoint);
            }
            if (invalidBucketName != null) {
                derivedRuntimeData.putError("bucket", invalidBucketName);
            }
            throw ResponseException.badRequest(invalidEndpoint != null ? invalidEndpoint : invalidBucketName, derivedRuntimeData);
        }

        // Check if another storage provider with this endpoint and bucket exists
        var filter = StorageProviderFilter
                .create()
                .setIdIsNot(provider.getId())
                .setStorageProviderDefinitionKey(getKey())
                .addAdditionalProperty("endpoint", config.endpoint)
                .addAdditionalProperty("bucket", config.bucket)
                .build();

        if (storageProviderRepository.exists(filter)) {
            var err = String.format(
                    "Ein anderer Speicheranbieter mit diesem Endpoint %s und Bucket %s existiert bereits.",
                    StringUtils.quote(config.endpoint),
                    StringUtils.quote(config.bucket)
            );

            var derivedRuntimeData = new DerivedRuntimeElementData();
            derivedRuntimeData.putError("endpoint", err);
            derivedRuntimeData.putError("bucket", err);
            throw ResponseException.badRequest(err, derivedRuntimeData);
        }
    }

    @Override
    public void validateMetadataAttributes(List<StorageProviderMetadataAttribute> attributes) throws ResponseException {
        for (var attribute : attributes) {
            var key = attribute.getKey();
            if (key == null || key.isBlank()) {
                throw ResponseException.badRequest(
                        "Geben Sie einen Feldnamen für das Metadaten-Attribut an."
                );
            }

            if (!isHttpFieldName(key)) {
                throw ResponseException.badRequest(
                        "Der Feldname %s des Metadaten-Attributs enthält ungültige Zeichen. " +
                                "Verwenden Sie einen Feldnamen wie „x-amz-meta-vorgangs-id“.",
                        StringUtils.quote(key)
                );
            }

            if (!key.startsWith(S3_AMZ_PREFIX)) {
                throw ResponseException.badRequest(
                        "Der Feldname %s des Metadaten-Attributs muss mit %s beginnen.",
                        StringUtils.quote(key),
                        StringUtils.quote(S3_AMZ_PREFIX)
                );
            }

            if (S3_AMZ_PREFIX.equals(key)) {
                throw ResponseException.badRequest(
                        "Geben Sie nach %s einen Feldnamen an.",
                        StringUtils.quote(S3_AMZ_PREFIX)
                );
            }

            if (!key.toLowerCase(Locale.ROOT).equals(key)) {
                throw ResponseException.badRequest(
                        "Der Feldname %s des Metadaten-Attributs darf keine Großbuchstaben enthalten.",
                        StringUtils.quote(key)
                );
            }
        }
    }

    @Nullable
    @Override
    public ConfigLayoutElement getProviderConfigLayout() throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e);
        }

        return layout;
    }

    @Override
    public Class<S3StorageProviderDefinitionV1.Config> getConfigClass() {
        return Config.class;
    }

    @Override
    public void initializeProvider(@Nonnull Config config) throws StorageException {
        // Nothing to do here
    }

    @Override
    public boolean shouldResync(@Nullable Config oldConfig, @Nonnull Config newConfig) {
        if (oldConfig == null) {
            return true;
        }
        return !oldConfig.endpoint.equals(newConfig.endpoint)
                || !oldConfig.bucket.equals(newConfig.bucket)
                || !oldConfig.accessKey.equals(newConfig.accessKey)
                || !oldConfig.secretKeySecret.equals(newConfig.secretKeySecret);
    }

    @Override
    public void testConnection(@Nonnull Config config, @Nonnull Boolean mustCheckWritable) throws StorageException {
        var client = client(config);

        var bucketTestRequest = BucketExistsArgs
                .builder()
                .bucket(config.bucket)
                .build();

        boolean bucketExists;
        try {
            bucketExists = client
                    .bucketExists(bucketTestRequest);
        } catch (MinioException e) {
            throw failure(e, CONNECTION_FAILED_MESSAGE);
        }

        if (!bucketExists) {
            throw new StorageException("Der angegebene Bucket '%s' existiert nicht.", config.bucket);
        }

        if (mustCheckWritable) {
            checkWritable(client, config.bucket);
        }
    }

    /**
     * Proves that Prosuna can create and remove objects by doing both with a test object of its own. The check
     * requires both rights because Prosuna also removes and moves objects of a writable storage.
     * <p>
     * The check never replaces or removes an object it did not create. The test object gets a unique name, which also
     * keeps concurrent checks apart, and is only created if that name is free. It repeats its name as content, so the
     * check recognizes its own object where the outcome of the write is unknown.
     * <p>
     * A request can end without an answer of the storage, for example when the connection breaks off. Such a
     * {@link MinioException} is no {@link ErrorResponseException} and leaves open whether the storage carried the
     * request out.
     */
    private void checkWritable(@Nonnull S3Client client, @Nonnull String bucket) throws StorageException {
        var testObjectName = WRITABLE_CHECK_OBJECT_PREFIX + UUID.randomUUID();

        createWritableCheckObject(client, bucket, testObjectName);

        try {
            removeWritableCheckObject(client, bucket, testObjectName);
        } catch (ErrorResponseException e) {
            if (ACCESS_DENIED_ERROR_CODE.equals(e.errorResponse().code())) {
                // Writing worked, so the missing right is named instead of reporting the storage as not writable.
                throw new StorageException(
                        e,
                        "Die Testdatei %s wurde angelegt, konnte aber nicht wieder entfernt werden: " +
                                "Dem Access Key fehlt das Recht, Dateien im Bucket %s zu löschen. " +
                                "Die Testdatei liegt noch im Bucket. Entfernen Sie sie dort und prüfen Sie die Berechtigungen des Access Keys.",
                        StringUtils.quote(testObjectName),
                        StringUtils.quote(bucket)
                );
            }
            throw writableCheckObjectNotRemoved(e, bucket, testObjectName);
        } catch (MinioException e) {
            throw writableCheckObjectNotRemoved(e, bucket, testObjectName);
        }
    }

    /**
     * Creates the test object of the writable check. Returns only if the object exists and belongs to this check.
     */
    private void createWritableCheckObject(@Nonnull S3Client client,
                                           @Nonnull String bucket,
                                           @Nonnull String testObjectName) throws StorageException {
        try {
            try {
                putWritableCheckObject(client, bucket, testObjectName, true);
            } catch (ErrorResponseException e) {
                if (!NOT_IMPLEMENTED_ERROR_CODE.equals(e.errorResponse().code())) {
                    throw e;
                }
                // Not every S3-compatible storage can create an object only if its name is free. Such a storage
                // would never pass the check, so the unique name has to protect existing objects on its own there.
                putWritableCheckObject(client, bucket, testObjectName, false);
            }
        } catch (ErrorResponseException e) {
            var errorCode = e.errorResponse().code();
            if (ACCESS_DENIED_ERROR_CODE.equals(errorCode)) {
                throw new StorageException(
                        e,
                        "Im S3-kompatiblen Speicher konnte keine Testdatei angelegt werden: " +
                                "Dem Access Key fehlt das Recht, Dateien in den Bucket %s zu schreiben. " +
                                "Prüfen Sie die Berechtigungen des Access Keys.",
                        StringUtils.quote(bucket)
                );
            }
            if (PRECONDITION_FAILED_ERROR_CODE.equals(errorCode)) {
                // The HTTP client repeats a request whose answer was lost. The repetition then meets the object the
                // first attempt created, which the check still has to remove.
                if (isOwnWritableCheckObject(client, bucket, testObjectName)) {
                    return;
                }
                throw new StorageException(
                        e,
                        "Unter dem Namen der Testdatei %s existiert bereits eine Datei im S3-kompatiblen Speicher. " +
                                "Sie wurde nicht verändert. Führen Sie den Test erneut aus.",
                        StringUtils.quote(testObjectName)
                );
            }
            throw new StorageException(e, WRITABLE_CHECK_FAILED_MESSAGE);
        } catch (MinioException e) {
            // Without an answer of the storage the object may exist nevertheless, for example after a lost connection.
            if (isOwnWritableCheckObject(client, bucket, testObjectName)) {
                try {
                    removeWritableCheckObject(client, bucket, testObjectName);
                } catch (MinioException removalFailure) {
                    e.addSuppressed(removalFailure);
                }
            }
            throw failure(e, WRITABLE_CHECK_FAILED_MESSAGE);
        }
    }

    private static void putWritableCheckObject(@Nonnull S3Client client,
                                               @Nonnull String bucket,
                                               @Nonnull String testObjectName,
                                               boolean onlyIfNameIsFree) throws MinioException {
        var content = testObjectName.getBytes(StandardCharsets.UTF_8);
        var putObjectArgs = PutObjectArgs
                .builder()
                .bucket(bucket)
                .object(testObjectName)
                .stream(new ByteArrayInputStream(content), (long) content.length, -1L);

        if (onlyIfNameIsFree) {
            // Lets the storage reject the write instead of replacing an object that already has this name.
            putObjectArgs.headers(Map.of("If-None-Match", "*"));
        }

        client.putObject(putObjectArgs.build());
    }

    private static void removeWritableCheckObject(@Nonnull S3Client client,
                                                  @Nonnull String bucket,
                                                  @Nonnull String testObjectName) throws MinioException {
        client.removeObject(
                RemoveObjectArgs
                        .builder()
                        .bucket(bucket)
                        .object(testObjectName)
                        .build()
        );
    }

    /**
     * Tells whether the object under the name of a test object was created by the check with that name. Without
     * that proof the object counts as someone else's and stays untouched.
     */
    private static boolean isOwnWritableCheckObject(@Nonnull S3Client client,
                                                    @Nonnull String bucket,
                                                    @Nonnull String testObjectName) {
        var expectedContent = testObjectName.getBytes(StandardCharsets.UTF_8);
        var getObjectArgs = GetObjectArgs
                .builder()
                .bucket(bucket)
                .object(testObjectName)
                .build();

        try (var content = client.getObject(getObjectArgs)) {
            // Reading one byte more tells a longer object with the same beginning apart.
            return Arrays.equals(expectedContent, content.readNBytes(expectedContent.length + 1));
        } catch (MinioException | IOException e) {
            return false;
        }
    }

    @Nonnull
    private static StorageException writableCheckObjectNotRemoved(@Nonnull MinioException cause,
                                                                  @Nonnull String bucket,
                                                                  @Nonnull String testObjectName) {
        return new StorageException(
                cause,
                "Die Testdatei %s wurde angelegt, konnte aber nicht wieder aus dem S3-kompatiblen Speicher entfernt werden. " +
                        "Prüfen Sie, ob sie noch im Bucket %s liegt, und entfernen Sie sie dort.",
                StringUtils.quote(testObjectName),
                StringUtils.quote(bucket)
        );
    }

    @Nonnull
    @Override
    public Optional<StorageFolder> retrieveFolder(@Nonnull Config config, @Nonnull String pathFromRoot, boolean recursive) throws StorageException {
        var normalizedPath = toSuffixWithSlash(toPrefixWithSlash(pathFromRoot));
        var client = client(config);

        var listObjectsArgs = ListObjectsArgs
                .builder()
                .bucket(config.bucket)
                .prefix(normalizedPath.substring(1))
                .includeUserMetadata(true)
                .build();

        var objects = client
                .listObjects(listObjectsArgs);

        var folder = new StorageFolder(
                normalizedPath,
                normalizedPath.substring(1).isEmpty() ? "Root" : StringUtils.getLastPathSegment(normalizedPath),
                new LinkedList<>(),
                new LinkedList<>(),
                recursive
        );
        var folderMarkerExists = false;
        Set<String> subfolderPaths = new HashSet<>();

        for (var object : objects) {
            var item = getListedObject(object);
            var objectName = item.objectName();

            if (item.isDir() || objectName.endsWith("/")) {
                var folderPath = "/" + objectName;
                if (normalizedPath.equals(folderPath)) {
                    folderMarkerExists = true;
                    withLastModified(folder, item.lastModified());
                } else if (subfolderPaths.add(folderPath)) {
                    if (recursive) {
                        retrieveFolder(config, folderPath, true)
                                .ifPresent(folder::addSubfolder);
                    } else {
                        folder.addSubfolder(withLastModified(new StorageFolder(
                                folderPath,
                                StringUtils.getLastPathSegment(folderPath),
                                new LinkedList<>(),
                                new LinkedList<>(),
                                false
                        ), item.lastModified()));
                    }
                }
            } else {
                var metadata = new StorageItemMetadata();

                if (item.userMetadata() != null) {
                    // Normalize the metadata keys to lowercase
                    for (var entry : item.userMetadata().entrySet()) {
                        var val = entry.getValue();
                        var key = entry.getKey().toLowerCase();

                        if (!key.startsWith(S3_AMZ_PREFIX)) {
                            metadata.put(S3_AMZ_PREFIX + key, val);
                        } else {
                            metadata.put(key, val);
                        }
                    }
                }

                folder.addDocument(withLastModified(new StorageDocument(
                        "/" + objectName,
                        StringUtils.getLastPathSegment(objectName),
                        item.size(),
                        metadata
                ), item.lastModified()));
            }
        }

        // The bucket root has no marker object, so an empty bucket still has an existing, empty root folder.
        var isRoot = "/".equals(normalizedPath);
        if (!isRoot && !folderMarkerExists && folder.getDocuments().isEmpty() && folder.getSubfolders().isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(folder);
    }

    @Nonnull
    @Override
    public StorageFolder createFolder(@Nonnull Config config, @Nonnull String pathFromRoot) throws StorageException {
        var normalizedPath = toSuffixWithSlash(toPrefixWithSlash(pathFromRoot));
        if (!"/".equals(normalizedPath)) {
            var client = client(config);
            var putObjectArgs = PutObjectArgs
                    .builder()
                    .bucket(config.bucket)
                    .object(normalizedPath.substring(1))
                    .stream(new ByteArrayInputStream(new byte[0]), 0L, -1L)
                    .build();

            try {
                client.putObject(putObjectArgs);
            } catch (MinioException e) {
                throw failure(e, "Der Ordner konnte nicht im S3-kompatiblen Speicher erstellt werden.");
            }
        }

        return new StorageFolder(
                normalizedPath,
                "/".equals(normalizedPath) ? "Root" : StringUtils.getLastPathSegment(normalizedPath),
                new LinkedList<>(),
                new LinkedList<>(),
                false
        );
    }

    @Override
    public boolean folderExists(@Nonnull Config config, @Nonnull String path) {
        return true;
    }

    @Nonnull
    @Override
    public StorageFolder moveFolder(@Nonnull Config config,
                                    @Nonnull String sourcePathFromRoot,
                                    @Nonnull String targetPathFromRoot) throws StorageException {
        var normalizedSourcePath = toSuffixWithSlash(toPrefixWithSlash(sourcePathFromRoot));
        var normalizedTargetPath = toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot));

        if (normalizedSourcePath.equals(normalizedTargetPath)) {
            return retrieveFolder(config, normalizedTargetPath, true).orElseGet(() -> new StorageFolder(
                    normalizedTargetPath,
                    StringUtils.getLastPathSegment(normalizedTargetPath),
                    new LinkedList<>(),
                    new LinkedList<>(),
                    true
            ));
        }

        var copiedFolder = copyFolder(config, normalizedSourcePath, normalizedTargetPath);
        deleteFolder(config, normalizedSourcePath);

        return copiedFolder;
    }

    @Nonnull
    @Override
    public StorageFolder copyFolder(@Nonnull Config config,
                                    @Nonnull String sourcePathFromRoot,
                                    @Nonnull String targetPathFromRoot) throws StorageException {
        var normalizedSourcePath = toSuffixWithSlash(toPrefixWithSlash(sourcePathFromRoot));
        var normalizedTargetPath = toSuffixWithSlash(toPrefixWithSlash(targetPathFromRoot));

        if (normalizedTargetPath.startsWith(normalizedSourcePath) && !normalizedTargetPath.equals(normalizedSourcePath)) {
            throw new StorageException("Der Zielordner %s darf nicht innerhalb des Quellordners %s liegen.", StringUtils.quote(normalizedTargetPath), StringUtils.quote(normalizedSourcePath));
        }

        var sourcePrefix = normalizedSourcePath.substring(1);
        var targetPrefix = normalizedTargetPath.substring(1);
        var client = client(config);

        var listArgs = ListObjectsArgs
                .builder()
                .bucket(config.bucket)
                .prefix(sourcePrefix)
                .recursive(true)
                .build();

        var objects = client.listObjects(listArgs).iterator();
        if (!objects.hasNext()) {
            throw new StorageException("Der Quellordner %s konnte nicht gefunden werden.", StringUtils.quote(normalizedSourcePath));
        }

        var firstObject = getListedObject(objects.next());
        if (!normalizedSourcePath.equals(normalizedTargetPath)) {
            deleteFolder(config, normalizedTargetPath);
        }

        copyFolderObject(config, client, sourcePrefix, targetPrefix, firstObject);

        while (objects.hasNext()) {
            copyFolderObject(config, client, sourcePrefix, targetPrefix, getListedObject(objects.next()));
        }

        return retrieveFolder(config, normalizedTargetPath, true).orElseGet(() -> new StorageFolder(
                normalizedTargetPath,
                StringUtils.getLastPathSegment(normalizedTargetPath),
                new LinkedList<>(),
                new LinkedList<>(),
                true
        ));
    }

    @Override
    public void deleteFolder(@Nonnull Config config, @Nonnull String path) throws StorageException {
        var normalizedPath = toSuffixWithSlash(toPrefixWithSlash(path));
        // The root folder has an empty prefix, which matches every object of the bucket.
        if ("/".equals(normalizedPath)) {
            throw new StorageException("Das Stammverzeichnis des S3-kompatiblen Speichers kann nicht gelöscht werden.");
        }

        var client = client(config);

        var listArgs = ListObjectsArgs
                .builder()
                .bucket(config.bucket)
                .prefix(normalizedPath.substring(1))
                .recursive(true)
                .build();

        List<DeleteRequest.Object> objectsToDelete = new LinkedList<>();
        var objects = client.listObjects(listArgs);
        for (var object : objects) {
            Item item;
            try {
                item = object.get();
            } catch (MinioException e) {
                throw failure(e, "Fehler beim Auflisten der Objekte im S3-kompatiblen Speicher.");
            }

            objectsToDelete.add(new DeleteRequest.Object(item.objectName()));
        }

        if (objectsToDelete.isEmpty()) {
            return;
        }

        var removeArgs = RemoveObjectsArgs
                .builder()
                .bucket(config.bucket)
                .objects(objectsToDelete)
                .build();

        // The client removes the objects lazily: the requests are only sent while the result is iterated. The result
        // contains an entry for every object that could not be removed.
        String firstFailedObjectName = null;
        for (var result : client.removeObjects(removeArgs)) {
            try {
                var failedObjectName = result.get().objectName();
                if (firstFailedObjectName == null) {
                    firstFailedObjectName = failedObjectName;
                }
            } catch (MinioException e) {
                throw failure(e, "Der Ordner konnte nicht aus dem S3-kompatiblen Speicher gelöscht werden.");
            }
        }

        if (firstFailedObjectName != null) {
            throw new StorageException(
                    "Das Objekt %s konnte nicht aus dem S3-kompatiblen Speicher gelöscht werden.",
                    StringUtils.quote(firstFailedObjectName)
            );
        }
    }

    @Nonnull
    @Override
    public String resolveDocumentPath(@Nonnull String pathFromRoot) throws StorageException {
        if (pathFromRoot.substring(1).getBytes(StandardCharsets.UTF_8).length > MAX_OBJECT_KEY_BYTES) {
            throw new StorageException("Der Pfad %s ist für den S3-kompatiblen Speicher zu lang. Kürzen Sie den Namen der Datei oder der Ordner.",
                    StringUtils.quote(pathFromRoot));
        }
        return pathFromRoot;
    }

    @Nonnull
    @Override
    public StorageDocument storeDocument(@Nonnull Config config, @Nonnull String path, @Nonnull InputStream data, @Nonnull StorageItemMetadata metadata) throws StorageException {
        var mimeType = knownExtensionsService
                .determineMimeType(path)
                .orElse(StorageService.UNKNOWN_MIME_TYPE);

        var userMetadata = toUserMetadata(metadata);

        var client = client(config);

        var putObjectArgs = PutObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(path.substring(1))
                .stream(data, -1L, 10L * 1024L * 1024L)
                .userMetadata(userMetadata)
                .contentType(mimeType)
                .build();

        try {
            client.putObject(putObjectArgs);
        } catch (MinioException e) {
            throw failure(e, "Die Datei konnte nicht im S3-kompatiblen Speicher gespeichert werden.");
        }

        return ExternalRequestGuard.followUp(() -> retrieveDocument(config, path)).orElseGet(() -> new StorageDocument(
                path,
                StringUtils.getLastPathSegment(path),
                0L,
                metadata
        ));
    }

    @Nonnull
    @Override
    public StorageDocument updateDocumentMetadata(@Nonnull Config config,
                                                  @Nonnull String pathFromRoot,
                                                  @Nonnull StorageItemMetadata metadata) throws StorageException {
        var userMetadata = toUserMetadata(metadata);
        var client = client(config);
        var statObjectArgs = StatObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(pathFromRoot.substring(1))
                .build();

        StatObjectResponse objectStats;
        try {
            objectStats = client.statObject(statObjectArgs);
        } catch (ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) {
                throw new StorageException("Die Datei %s konnte nicht gefunden werden.", StringUtils.quote(pathFromRoot));
            }
            throw new StorageException(e, "Die Metadaten der Datei konnten im S3-kompatiblen Speicher nicht aktualisiert werden.");
        } catch (MinioException e) {
            throw failure(e, "Die Metadaten der Datei konnten im S3-kompatiblen Speicher nicht aktualisiert werden.");
        }

        var copyObjectArgsBuilder = CopyObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(pathFromRoot.substring(1))
                .source(
                        SourceObject
                                .builder()
                                .bucket(config.bucket)
                                .object(pathFromRoot.substring(1))
                                .build()
                )
                .metadataDirective(Directive.REPLACE)
                .userMetadata(userMetadata);

        if (objectStats.contentType() != null && !objectStats.contentType().isBlank()) {
            copyObjectArgsBuilder.headers(Map.of("Content-Type", objectStats.contentType()));
        }

        try {
            client.copyObject(copyObjectArgsBuilder.build());
        } catch (ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) {
                throw new StorageException("Die Datei %s konnte nicht gefunden werden.", StringUtils.quote(pathFromRoot));
            }
            throw new StorageException(e, "Die Metadaten der Datei konnten im S3-kompatiblen Speicher nicht aktualisiert werden.");
        } catch (MinioException e) {
            throw failure(e, "Die Metadaten der Datei konnten im S3-kompatiblen Speicher nicht aktualisiert werden.");
        }

        return retrieveDocument(config, pathFromRoot).orElseGet(() -> new StorageDocument(
                pathFromRoot,
                StringUtils.getLastPathSegment(pathFromRoot),
                objectStats.size(),
                metadata
        ));
    }

    @Nonnull
    @Override
    public Optional<StorageDocument> retrieveDocument(@Nonnull Config config, @Nonnull String path) throws StorageException {
        var client = client(config);

        var statObjectArgs = StatObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(path.substring(1))
                .build();

        StatObjectResponse response;
        try {
            response = client.statObject(statObjectArgs);
        } catch (ErrorResponseException e) {
            if (e.errorResponse().code().equals("NoSuchKey")) {
                return Optional.empty();
            }
            throw new StorageException(e, "Fehler beim Abrufen der Datei aus dem S3-kompatiblen Speicher.");
        } catch (MinioException e) {
            throw failure(e, "Fehler beim Abrufen der Datei aus dem S3-kompatiblen Speicher.");
        }

        var metadata = fromUserMetadata(response.userMetadata());

        return Optional.of(withLastModified(new StorageDocument(
                path,
                StringUtils.getLastPathSegment(path),
                response.size(),
                metadata
        ), response.lastModified()));
    }

    @Nonnull
    @Override
    public InputStream retrieveDocumentContent(@Nonnull Config config, @Nonnull String pathFromRoot) throws StorageException {
        var client = client(config);

        var getObjectArgs = GetObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(pathFromRoot.substring(1))
                .build();

        InputStream inputStream;
        try {
            inputStream = client.getObject(getObjectArgs);
        } catch (MinioException e) {
            throw failure(e, "Fehler beim Abrufen der Datei aus dem S3-kompatiblen Speicher.");
        }

        return inputStream;
    }

    @Override
    public boolean documentExists(@Nonnull Config config, @Nonnull String path) throws StorageException {
        var client = client(config);

        var statObjectArgs = StatObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(path.substring(1))
                .build();

        try {
            client.statObject(statObjectArgs);
            return true;
        } catch (ErrorResponseException e) {
            if (e.errorResponse().code().equals("NoSuchKey")) {
                return false;
            }
            throw new StorageException(e, "Fehler beim Überprüfen der Existenz der Datei im S3-kompatiblen Speicher.");
        } catch (MinioException e) {
            throw failure(e, "Fehler beim Überprüfen der Existenz der Datei im S3-kompatiblen Speicher.");
        }
    }

    @Nonnull
    @Override
    public StorageDocument moveDocument(@Nonnull Config config,
                                        @Nonnull String sourcePathFromRoot,
                                        @Nonnull String targetPathFromRoot) throws StorageException {
        if (sourcePathFromRoot.equals(targetPathFromRoot)) {
            return retrieveDocument(config, sourcePathFromRoot)
                    .orElseThrow(() -> new StorageException("Die Quelldatei %s konnte nicht gefunden werden.", StringUtils.quote(sourcePathFromRoot)));
        }

        var copiedDocument = copyDocument(config, sourcePathFromRoot, targetPathFromRoot);
        deleteDocument(config, sourcePathFromRoot);
        return copiedDocument;
    }

    @Nonnull
    @Override
    public StorageDocument copyDocument(@Nonnull Config config,
                                        @Nonnull String sourcePathFromRoot,
                                        @Nonnull String targetPathFromRoot) throws StorageException {
        var client = client(config);

        var copyObjectArgs = CopyObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(targetPathFromRoot.substring(1))
                .source(
                        SourceObject
                                .builder()
                                .bucket(config.bucket)
                                .object(sourcePathFromRoot.substring(1))
                                .build()
                )
                .build();

        try {
            client.copyObject(copyObjectArgs);
        } catch (ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) {
                throw new StorageException("Die Quelldatei %s konnte nicht gefunden werden.", StringUtils.quote(sourcePathFromRoot));
            }
            throw new StorageException(e, "Die Datei konnte nicht im S3-kompatiblen Speicher kopiert werden.");
        } catch (MinioException e) {
            throw failure(e, "Die Datei konnte nicht im S3-kompatiblen Speicher kopiert werden.");
        }

        return retrieveDocument(config, targetPathFromRoot).orElseGet(() -> new StorageDocument(
                targetPathFromRoot,
                StringUtils.getLastPathSegment(targetPathFromRoot),
                0L,
                StorageItemMetadata.empty()
        ));
    }

    @Override
    public void deleteDocument(@Nonnull Config config, @Nonnull String path) throws StorageException {
        var client = client(config);

        var removeObjectArgs = RemoveObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(path.substring(1))
                .build();

        try {
            client.removeObject(removeObjectArgs);
        } catch (MinioException e) {
            throw failure(e, "Die Datei konnte nicht aus dem S3-kompatiblen Speicher gelöscht werden.");
        }
    }

    /**
     * Returns the client for the requests of a provider. A provider that was saved before its configuration was
     * checked can still carry a bucket name the S3 client rejects; it is reported here, before a request is built.
     */
    @Nonnull
    private S3Client client(@Nonnull Config config) throws StorageException {
        var invalidBucketName = describeInvalidBucketName(config.bucket);
        if (invalidBucketName != null) {
            throw new StorageException(invalidBucketName);
        }

        var httpClient = S3Client.newHttpClient();
        return new S3Client(getClient(config, httpClient), httpClient);
    }

    MinioClient getClient(@Nonnull Config config, @Nonnull OkHttpClient httpClient) throws StorageException {
        var invalidEndpoint = describeInvalidEndpoint(config.endpoint);
        if (invalidEndpoint != null) {
            throw new StorageException(invalidEndpoint);
        }

        UUID secretUUID;
        try {
            secretUUID = UUID
                    .fromString(config.secretKeySecret);
        } catch (Exception e) {
            throw new StorageException("Der Secret Key ist ungültig.");
        }

        SecretEntity secret = secretService
                .retrieve(secretUUID)
                .orElseThrow(() -> new StorageException("Das Geheimnis für den Secret Key wurde nicht gefunden."));

        String storageSecretKey;
        try {
            storageSecretKey = secretService
                    .decrypt(secret);
        } catch (Exception e) {
            throw new StorageException(e, "Fehler beim Entschlüsseln des Geheimnisses für den Secret Key.");
        }

        var client = MinioClient
                .builder()
                .endpoint(config.endpoint)
                .credentials(config.accessKey, storageSecretKey)
                .httpClient(httpClient)
                .build();
        // MinIO waits up to 5 minutes by default. The limits apply to each network operation, not to a whole transfer.
        var connectTimeout = TimeUnit.SECONDS.toMillis(httpServiceProperties.getConnectionTimeoutSeconds());
        var readTimeout = TimeUnit.SECONDS.toMillis(httpServiceProperties.getReadTimeoutSeconds());
        client.setTimeout(connectTimeout, readTimeout, readTimeout);
        return client;
    }

    /**
     * Describes a request that failed. A failed connection gets the same message for every operation, with the reason
     * where it is known. An answer of the storage keeps the message of the operation.
     */
    @Nonnull
    private static StorageException failure(@Nonnull MinioException cause, @Nonnull String format, Object... args) {
        if (!(cause instanceof S3Client.ConnectionFailedException)) {
            return new StorageException(cause, format, args);
        }

        // The technical message of the HTTP client stays in the cause. The message does not name the endpoint either,
        // because it also reaches staff who cannot see the configuration of the storage provider.
        var reason = StorageConnectionFailure
                .of(cause)
                .map(failure -> switch (failure) {
                    case Unreachable -> "Der Speicher ist unter dem angegebenen Endpoint nicht erreichbar. Prüfen Sie Adresse und Port.";
                    case NoAnswerInTime -> "Der Speicher hat nicht rechtzeitig geantwortet.";
                    case UnknownServerName -> "Der Servername im Endpoint wurde nicht gefunden. Prüfen Sie die Schreibweise.";
                    case EncryptionFailed -> "Die verschlüsselte Verbindung (HTTPS) konnte nicht aufgebaut werden. " +
                            "Prüfen Sie, ob der Endpoint HTTPS anbietet und ob der Prosuna-Server sein Zertifikat akzeptiert.";
                });

        return new StorageException(
                reason.map(sentence -> CONNECTION_FAILED_MESSAGE + " " + sentence).orElse(CONNECTION_FAILED_MESSAGE),
                cause
        );
    }

    /**
     * Explains why a bucket name cannot be used, or returns {@code null} for a valid name. The S3 client rejects
     * invalid names with an English message of its own, so its check decides and this method only explains.
     */
    @Nullable
    static String describeInvalidBucketName(@Nullable String bucket) {
        if (StringUtils.isNullOrEmpty(bucket)) {
            return "Geben Sie einen Bucket-Namen an.";
        }

        try {
            BucketExistsArgs.builder().bucket(bucket).build();
            return null;
        } catch (IllegalArgumentException e) {
            var invalidName = "Der Bucket-Name %s ist kein gültiger S3-Bucket-Name. ".formatted(StringUtils.quote(bucket));
            if (BUCKET_NAME_LENGTH_AND_CHARACTERS.matcher(bucket).matches()) {
                if (bucket.contains("..") || bucket.contains(".-") || bucket.contains("-.")) {
                    return invalidName + "Zwei Punkte hintereinander und ein Punkt direkt neben einem Bindestrich sind nicht erlaubt.";
                }
                if (IP_ADDRESS_SHAPE.matcher(bucket).matches()) {
                    return invalidName + "Er darf nicht wie eine IP-Adresse aufgebaut sein.";
                }
            }
            return invalidName + "Er muss 3 bis 63 Zeichen lang sein, darf nur Kleinbuchstaben, Ziffern, Punkte und Bindestriche " +
                    "enthalten und muss mit einem Buchstaben oder einer Ziffer beginnen und enden.";
        }
    }

    /**
     * Explains why an endpoint cannot be used, or returns {@code null} for a valid endpoint. As with the bucket name,
     * the check of the S3 client decides.
     */
    @Nullable
    static String describeInvalidEndpoint(@Nullable String endpoint) {
        if (StringUtils.isNullOrEmpty(endpoint)) {
            return "Geben Sie einen Endpoint an.";
        }

        try {
            MinioClient.builder().endpoint(endpoint);
            return null;
        } catch (IllegalArgumentException e) {
            if (isWebAddressWithPath(endpoint)) {
                return "Der Endpoint %s darf keinen Pfad enthalten. Geben Sie nur die Adresse des Speichers an, zum Beispiel https://s3.example.org."
                        .formatted(StringUtils.quote(endpoint));
            }
            return "Der Endpoint %s ist keine gültige Adresse. Geben Sie die Adresse des Speichers mit http:// oder https:// an, zum Beispiel https://s3.example.org."
                    .formatted(StringUtils.quote(endpoint));
        }
    }

    private static boolean isWebAddressWithPath(@Nonnull String endpoint) {
        try {
            var uri = URI.create(endpoint.trim());
            var isWebAddress = ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null;
            var path = uri.getPath();
            return isWebAddress && path != null && !path.isEmpty() && !"/".equals(path);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Nonnull
    private Item getListedObject(@Nonnull Result<Item> objectResult) throws StorageException {
        try {
            return objectResult.get();
        } catch (MinioException e) {
            throw failure(e, "Fehler beim Auflisten der Objekte im S3-kompatiblen Speicher.");
        }
    }

    private void copyFolderObject(@Nonnull Config config,
                                  @Nonnull S3Client client,
                                  @Nonnull String sourcePrefix,
                                  @Nonnull String targetPrefix,
                                  @Nonnull Item object) throws StorageException {
        var sourceObjectName = object.objectName();
        var relativeObjectName = sourceObjectName.substring(sourcePrefix.length());
        var targetObjectName = targetPrefix + relativeObjectName;

        var copyArgs = CopyObjectArgs
                .builder()
                .bucket(config.bucket)
                .object(targetObjectName)
                .source(
                        SourceObject
                                .builder()
                                .bucket(config.bucket)
                                .object(sourceObjectName)
                                .build()
                )
                .build();

        try {
            client.copyObject(copyArgs);
        } catch (MinioException e) {
            throw failure(e, "Der Ordner konnte nicht im S3-kompatiblen Speicher kopiert werden.");
        }
    }

    @Nonnull
    private static Map<String, String> toUserMetadata(@Nonnull StorageItemMetadata metadata) throws StorageException {
        var userMetadata = new HashMap<String, String>();
        for (var entry : metadata.entrySet()) {
            var key = entry.getKey();
            // MinIO adds the prefix to bare names and recognizes an existing prefix regardless of case.
            if (!isHttpFieldName(key) || S3_AMZ_PREFIX.equalsIgnoreCase(key)) {
                throw new StorageException(
                        "Der Feldname %s ist für S3-Metadaten ungültig. " +
                                "Prüfen Sie die Metadaten-Attribute in der Konfiguration des Speicheranbieters.",
                        StringUtils.quote(key)
                );
            }
            userMetadata.put(key, entry.getValue().toString());
        }
        return userMetadata;
    }

    private static final String S3_AMZ_PREFIX = "x-amz-meta-";

    // S3 sends metadata keys as HTTP field names, which must be tokens (RFC 9110, sections 5.1 and 5.6.2).
    private static final Pattern HTTP_FIELD_NAME_PATTERN = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]+");

    private static boolean isHttpFieldName(@Nullable String key) {
        return key != null && HTTP_FIELD_NAME_PATTERN.matcher(key).matches();
    }

    @Nonnull
    private static StorageItemMetadata fromUserMetadata(@Nullable Http.Headers userMetadata) {
        var metadata = new StorageItemMetadata();
        if (userMetadata == null) {
            return metadata;
        }

        // Normalize the metadata keys to lowercase
        for (var entry : userMetadata.entrySet()) {
            var val = entry.getValue();
            var key = entry.getKey().toLowerCase();

            if (!key.startsWith(S3_AMZ_PREFIX)) {
                metadata.put(S3_AMZ_PREFIX + key, val);
            } else {
                metadata.put(key, val);
            }
        }

        return metadata;
    }

    @Nonnull
    private static <T extends StorageItem> T withLastModified(@Nonnull T item,
                                                              @Nullable ZonedDateTime lastModified) {
        if (lastModified != null) {
            var timestamp = lastModified.toInstant();
            item
                    .setCreated(timestamp)
                    .setUpdated(timestamp);
        }
        return item;
    }

    /**
     * Ensures the given path is prefixed with a single '/'.
     */
    private static String toPrefixWithSlash(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.startsWith("/") ? path : "/" + path;
    }

    private static String toSuffixWithSlash(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.endsWith("/") ? path : path + "/";
    }


    @LayoutElementPOJOBinding(id = "config", type = ElementType.ConfigLayout)
    public static class Config {
        @InputElementPOJOBinding(id = "endpoint", type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Endpoint"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Die URL des S3-kompatiblen Speichers."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 8)
        })
        public String endpoint;

        @InputElementPOJOBinding(id = "bucket", type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Bucket"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Der Name des Buckets, in dem die Dateien gespeichert werden."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 4)
        })
        public String bucket;

        @InputElementPOJOBinding(id = "access_key", type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Access Key"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Der Access Key für den Zugriff auf den S3-kompatiblen Speicher."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6)
        })
        public String accessKey;

        @InputElementPOJOBinding(id = "secret_key_secret", type = ElementType.SecretSelectInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Secret Key"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Das Geheimnis des Secret Keys für den Zugriff auf den S3-kompatiblen Speicher."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6)
        })
        public String secretKeySecret;
    }
}
