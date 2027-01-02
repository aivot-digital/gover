package de.aivot.prosuna.backend.storage.services;

import com.beust.jcommander.Strings;
import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntity;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntityId;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.models.StoredFile;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.utils.StoragePathUtils;
import de.aivot.prosuna.backend.utils.NumberUtils;
import de.aivot.prosuna.backend.utils.PaginationUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Service
public class StorageService {
    public static final String FOLDER_MIME_TYPE = "inode/directory";
    public static final String UNKNOWN_MIME_TYPE = "application/octet-stream";
    // Every further attempt requires that another upload to the same path was indexed since the previous one.
    private static final int INDEX_ATTEMPTS = 10;
    /** How long reading a whole file into memory may take. */
    private final Duration readLimit = Duration.ofMinutes(10);
    /**
     * How long checking a file for viruses and storing it may take. This only ends calls that hang: at 1 Mbit/s, a file
     * of 100 MB, the default upload limit, takes about a quarter of an hour.
     */
    private final Duration storeLimit = Duration.ofMinutes(30);

    private final StorageProviderRepository storageProviderRepository;
    private final StorageProviderDefinitionService storageProviderDefinitionService;
    private final StorageProviderConfigurationService storageProviderConfigurationService;
    private final StorageIndexItemRepository storageIndexItemRepository;
    private final AssetRepository assetRepository;
    private final KnownExtensionsService knownExtensionsService;
    private final AVService avService;
    private final TransactionTemplate transaction;
    private final DataSize maxUploadTotalSize;

    @Autowired
    public StorageService(StorageProviderRepository storageProviderRepository,
                          StorageProviderDefinitionService storageProviderDefinitionService,
                          StorageProviderConfigurationService storageProviderConfigurationService,
                          StorageIndexItemRepository storageIndexItemRepository,
                          AssetRepository assetRepository,
                          KnownExtensionsService knownExtensionsService,
                          AVService avService,
                          PlatformTransactionManager transactionManager,
                          @Value("${spring.servlet.multipart.max-request-size}") DataSize maxUploadTotalSize) {
        this.storageProviderRepository = storageProviderRepository;
        this.storageProviderDefinitionService = storageProviderDefinitionService;
        this.storageProviderConfigurationService = storageProviderConfigurationService;
        this.storageIndexItemRepository = storageIndexItemRepository;
        this.assetRepository = assetRepository;
        this.knownExtensionsService = knownExtensionsService;
        this.avService = avService;
        this.transaction = new TransactionTemplate(transactionManager);
        // Uploads to an existing path replace each other. At REPEATABLE READ, all but one would fail after storing the file.
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.maxUploadTotalSize = maxUploadTotalSize;
    }

    /**
     * Describes the upload limits for the person uploading files. Limits of zero or less are unlimited.
     * The text must not name storage providers, because it also reaches people submitting forms.
     */
    @Nonnull
    public static String describeUploadLimits(double maxFileSizeInMegabytes, double maxTotalSizeInMegabytes) {
        var fileLimit = formatMegabytes(maxFileSizeInMegabytes);
        var totalLimit = formatMegabytes(maxTotalSizeInMegabytes);
        if (fileLimit != null && totalLimit != null) {
            return "Jede Datei darf höchstens %s groß sein, alle Dateien zusammen höchstens %s.".formatted(fileLimit, totalLimit);
        }
        if (fileLimit != null) {
            return "Jede Datei darf höchstens %s groß sein.".formatted(fileLimit);
        }
        if (totalLimit != null) {
            return "Alle Dateien zusammen dürfen höchstens %s groß sein.".formatted(totalLimit);
        }
        return "";
    }

    /**
     * Converts a Spring upload limit to megabytes. Spring reads "100MB" as 100 × 1024², so the configured number is shown.
     */
    public static double toMegabytes(@Nonnull DataSize dataSize) {
        return dataSize.toBytes() / (1024.0 * 1024.0);
    }

    @Nullable
    private static String formatMegabytes(double megabytes) {
        return megabytes > 0 ? NumberUtils.formatGermanNumber(megabytes, 0, 2) + " MB" : null;
    }

    @Nonnull
    public StorageFolder createFolder(@Nonnull Integer providerId, @Nonnull String path) throws ResponseException {
        var normalizedPath = normalizeInputFolderPath(path);
        return createFolder(retrieveProvider(providerId), normalizedPath);
    }

    /** Creates a folder like {@link #createFolder(Integer, String)}, unless the storage provider was changed. */
    @Nonnull
    public StorageFolder createFolder(@Nonnull Integer providerId,
                                      @Nullable Long expectedLockVersion,
                                      @Nonnull String path) throws ResponseException {
        var normalizedPath = normalizeInputFolderPath(path);
        return createFolder(retrieveUnchangedProvider(providerId, expectedLockVersion), normalizedPath);
    }

    @Nonnull
    private StorageFolder createFolder(@Nonnull StorageProviderEntity provider, @Nonnull String normalizedPath) throws ResponseException {
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Ordner erstellt werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        var createdFolder = storeWithin(new Deadline(storeLimit), "Das Anlegen des Ordners %s".formatted(StringUtils.quote(normalizedPath)), () -> {
            try {
                return definition.createFolder(config, normalizedPath);
            } catch (StorageException e) {
                throw wrapStorageException(e);
            }
        });

        var createdFolderPathFromRoot = normalizeInputFolderPath(createdFolder.getPathFromRoot());
        var createdFolderPathParts = StringUtils
                .getPathSegments(createdFolderPathFromRoot);

        var current = provider;
        while (!indexFolders(current, createdFolderPathParts)) {
            current = retrieveProvider(provider.getId());
            if (isPlaceChanged(provider, current)) throw new StorageProviderChangedException(provider);
        }

        return createdFolder;
    }

    private boolean indexFolders(@Nonnull StorageProviderEntity provider, @Nonnull List<String> pathSegments) {
        return writeIndex(provider, () -> {
            for (int i = 0; i < pathSegments.size(); i++) {
                var folderPath = Strings.join("/", pathSegments.subList(0, i + 1)) + "/";
                storageIndexItemRepository.insertIfAbsent(createFolderIndexItem(provider, folderPath));
            }
            return true;
        });
    }

    public Optional<StorageFolder> getFolder(@Nonnull Integer providerId, @Nonnull String path) throws ResponseException {
        return getFolder(providerId, path, false);
    }

    public Optional<StorageFolder> getFolder(@Nonnull Integer providerId,
                                             @Nonnull String path,
                                             boolean recursive) throws ResponseException {
        var normalizedPath = normalizeInputFolderPath(path);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        try {
            return definition.retrieveFolder(config, normalizedPath, recursive);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }
    }

    @Nonnull
    public StorageFolder getFolderTreeFromIndex(@Nonnull Integer providerId) throws ResponseException {
        var provider = retrieveProvider(providerId);
        var indexedItems = storageIndexItemRepository.findAllByStorageProviderIdAndDirectoryIsTrue(provider.getId());

        Map<String, StorageFolder> foldersByPath = new HashMap<>();
        var rootFolder = new StorageFolder("/", "Root", new LinkedList<>(), new LinkedList<>(), true);
        foldersByPath.put("/", rootFolder);

        for (var item : indexedItems) {
            if (item.getMissing()) {
                continue;
            }

            var folderPath = normalizeIndexFolderPath(item.getPathFromRoot());
            foldersByPath.computeIfAbsent(folderPath, p -> new StorageFolder(
                    p,
                    "/".equals(p) ? "Root" : StringUtils.getLastPathSegment(p),
                    new LinkedList<>(),
                    new LinkedList<>(),
                    true
            ));
        }

        foldersByPath
                .keySet()
                .stream()
                .sorted(Comparator.comparingInt(String::length))
                .filter(path -> !"/".equals(path))
                .forEach(path -> {
                    var folder = foldersByPath.get(path);
                    var parentPath = getParentFolderPath(path);
                    var parentFolder = foldersByPath.computeIfAbsent(parentPath, p -> new StorageFolder(
                            p,
                            "/".equals(p) ? "Root" : StringUtils.getLastPathSegment(p),
                            new LinkedList<>(),
                            new LinkedList<>(),
                            true
                    ));

                    var alreadyAdded = parentFolder.getSubfolders()
                            .stream()
                            .anyMatch(subfolder -> subfolder.getPathFromRoot().equals(folder.getPathFromRoot()));
                    if (!alreadyAdded) {
                        parentFolder.addSubfolder(folder);
                    }
                });

        return rootFolder;
    }

    @Nonnull
    public Page<StorageIndexItemEntity> searchIndexItems(@Nonnull Integer providerId,
                                                         @Nullable String search,
                                                         boolean includeMissing,
                                                         @Nonnull Pageable pageable) {
        var effectivePageable = createSearchPageable(pageable);

        if (StringUtils.isNullOrEmpty(search)) {
            return Page.empty(effectivePageable);
        }

        var searchPattern = "%" + search.trim().toLowerCase() + "%";
        Specification<StorageIndexItemEntity> specification = (root, query, builder) -> builder.and(
                builder.equal(root.get("storageProviderId").as(Integer.class), providerId),
                includeMissing
                        ? builder.conjunction()
                        : builder.equal(root.get("missing").as(Boolean.class), false),
                builder.or(
                        builder.like(builder.lower(root.get("filename").as(String.class)), searchPattern),
                        builder.like(builder.lower(root.get("pathFromRoot").as(String.class)), searchPattern)
                )
        );

        return storageIndexItemRepository.findAll(specification, effectivePageable);
    }

    public void deleteFolder(@Nonnull Integer providerId, @Nonnull String path) throws ResponseException {
        var normalizedPath = normalizeInputFolderPath(path);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Ordner gelöscht werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        // Deleting the root folder would remove every file of the storage and its whole index. Refused here for
        // all provider definitions, because not every definition protects its root itself.
        if ("/".equals(normalizedPath)) {
            throw ResponseException
                    .badRequest(
                            "Das Stammverzeichnis des Speicheranbieters %s (ID %d) kann nicht gelöscht werden. Löschen Sie die enthaltenen Ordner und Dateien einzeln.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        try {
            definition.deleteFolder(config, normalizedPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }

        storageIndexItemRepository.deleteFolderTree(provider.getId(), normalizedPath);
    }

    @Nonnull
    public StorageFolder moveFolder(@Nonnull Integer providerId,
                                    @Nonnull String sourcePath,
                                    @Nonnull String targetPath) throws ResponseException {
        var normalizedSourcePath = normalizeInputFolderPath(sourcePath);
        var normalizedTargetPath = normalizeInputFolderPath(targetPath);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Ordner verschoben werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        StorageFolder movedFolder;
        try {
            movedFolder = definition.moveFolder(config, normalizedSourcePath, normalizedTargetPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }
        var targetFolderPath = normalizeInputFolderPath(movedFolder.getPathFromRoot());
        StorageFolder targetFolderTree;
        try {
            targetFolderTree = definition
                    .retrieveFolder(config, targetFolderPath, true)
                    .orElse(movedFolder);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }

        upsertFolderTreeIndex(provider, targetFolderTree);

        if (!normalizedSourcePath.equals(targetFolderPath)) {
            storageIndexItemRepository.deleteFolderTree(provider.getId(), normalizedSourcePath);
        }

        return movedFolder;
    }

    @Nonnull
    public StorageFolder copyFolder(@Nonnull Integer providerId,
                                    @Nonnull String sourcePath,
                                    @Nonnull String targetPath) throws ResponseException {
        var normalizedSourcePath = normalizeInputFolderPath(sourcePath);
        var normalizedTargetPath = normalizeInputFolderPath(targetPath);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Ordner kopiert werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        StorageFolder copiedFolder;
        try {
            copiedFolder = definition.copyFolder(config, normalizedSourcePath, normalizedTargetPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }
        var targetFolderPath = normalizeInputFolderPath(copiedFolder.getPathFromRoot());
        StorageFolder targetFolderTree;
        try {
            targetFolderTree = definition
                    .retrieveFolder(config, targetFolderPath, true)
                    .orElse(copiedFolder);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }

        upsertFolderTreeIndex(provider, targetFolderTree);

        return copiedFolder;
    }

    public Optional<StorageDocument> getDocument(@Nonnull Integer providerId, @Nonnull String path) throws ResponseException {
        var normalizedPath = normalizeInputDocumentPath(path);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        Optional<StorageDocument> doc;
        try {
            doc = definition.retrieveDocument(config, normalizedPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }

        doc.ifPresent(d -> {
            d.setMetadata(filterMetadataByRegisteredAttributes(provider, d.getMetadata()));
        });

        return doc;
    }

    public InputStream getDocumentContent(@Nonnull Integer providerId, @Nonnull String path) throws ResponseException {
        var normalizedPath = normalizeInputDocumentPath(path);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        try {
            return definition.retrieveDocumentContent(config, normalizedPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }
    }

    /** Reads a whole file, see {@link #readDocument(Integer, String, int)}. */
    @Nonnull
    public byte[] readDocument(@Nonnull Integer providerId, @Nonnull String path) throws ResponseException, IOException {
        return readDocument(providerId, path, Integer.MAX_VALUE);
    }

    /**
     * Reads a file into memory, but at most the given number of bytes. A provider can stall in the middle of a file, and
     * the limit of its client can be disabled or end with the start of the answer. The file is therefore opened and read
     * within a time limit, so a task does not occupy its place for execution forever. Within a transaction, the limit
     * only covers reading.
     *
     * @throws IOException if the file cannot be read, also if the limit has expired or this thread was interrupted
     */
    @Nonnull
    public byte[] readDocument(@Nonnull Integer providerId, @Nonnull String path, int maxBytes) throws ResponseException, IOException {
        var opened = new AtomicReference<InputStream>();
        // This thread keeps the connection of its transaction, and another one would need a second to load the password.
        if (TransactionSynchronizationManager.isActualTransactionActive()) opened.set(getDocumentContent(providerId, path));
        // Closing the file ends its request as well.
        try (Closeable ignored = () -> {
            if (opened.get() != null) opened.get().close();
        }) {
            return runWithin(new Deadline(readLimit), "Das Lesen der Datei", () -> {
                if (opened.get() == null) opened.set(getDocumentContent(providerId, path));
                try (var content = opened.get()) {
                    return content.readNBytes(maxBytes);
                }
            });
        }
    }

    /**
     * Runs a call on a thread of its own and waits for it until the limit has expired. The interruption that follows
     * closes the connection of the call, and the call cannot send further requests.
     *
     * @throws IOException if the call fails with it, if the limit has expired or if this thread was interrupted
     */
    private static <T> T runWithin(@Nonnull Deadline deadline,
                                   @Nonnull String action,
                                   @Nonnull ExternalRequestGuard.Request<T, ?> call) throws ResponseException, IOException {
        var task = ExternalRequestGuard.task(call, deadline.remaining());
        Thread.ofVirtual().name("storage-call").start(task);
        try {
            return task.get();
        } catch (CancellationException exception) {
            throw new IOException("%s wurde nach %d Minuten abgebrochen.".formatted(action, deadline.limit().toMinutes()), exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException(action + " wurde unterbrochen.", exception);
        } catch (ExecutionException exception) {
            switch (exception.getCause()) {
                case IOException failure -> throw failure;
                case ResponseException failure -> throw failure;
                case RuntimeException failure -> throw failure;
                default -> throw new IOException(exception.getCause());
            }
        } finally {
            task.cancel(true);
        }
    }

    /**
     * Runs a request that stores something, or reads what was stored, until the deadline. Within a transaction, only the
     * limits of the provider's own client apply: the request needs this thread, because another one would need a second
     * connection to load the password.
     */
    private <T> T storeWithin(@Nonnull Deadline deadline, @Nonnull String action, @Nonnull ExternalRequestGuard.Request<T, ResponseException> request) throws ResponseException {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return request.send();
        return storeOnOwnThread(deadline, action, request);
    }

    private <T> T storeOnOwnThread(@Nonnull Deadline deadline, @Nonnull String action, @Nonnull ExternalRequestGuard.Request<T, ResponseException> request) throws ResponseException {
        try {
            return runWithin(deadline, action, request);
        } catch (IOException exception) {
            throw new StoringAbortedException(exception);
        }
    }

    /** The end of a limit that all requests of one action share. */
    private record Deadline(@Nonnull Duration limit, long endsAt) {
        private Deadline(@Nonnull Duration limit) {
            this(limit, System.nanoTime() + limit.toNanos());
        }

        /** Negative after the end, which cancels a request at once. */
        @Nonnull
        private Duration remaining() {
            return Duration.ofNanos(endsAt - System.nanoTime());
        }
    }

    /**
     * The size limit of the storage provider for each file in bytes, or 0 if it sets none or does not exist.
     */
    public long getMaxFileSizeInBytes(@Nonnull Integer providerId) {
        return storageProviderRepository
                .findById(providerId)
                .map(StorageProviderEntity::getMaxFileSizeInBytes)
                .filter(maxFileSize -> maxFileSize > 0)
                .orElse(0L);
    }

    /**
     * Rejects a file above the size limit of the storage provider with the message that storing it would show, so
     * callers can check uploads before they create anything a rejected file would leave behind. An unknown provider
     * is not rejected here, because storing the file reports it.
     */
    public void requireWithinMaxFileSize(@Nonnull Integer providerId, long fileSizeInBytes) throws ResponseException {
        var provider = storageProviderRepository.findById(providerId).orElse(null);
        if (provider == null) {
            return;
        }

        var maxFileSize = provider.getMaxFileSizeInBytes() != null ? provider.getMaxFileSizeInBytes() : 0L;
        if (maxFileSize > 0 && fileSizeInBytes > maxFileSize) {
            throw createFileTooLargeException(provider);
        }
    }

    /**
     * Checks a file for viruses and uploads it. Both can take minutes, so this method opens no transaction for them. The
     * index entry and the asset are saved together afterwards, in the transaction of the caller if there is one.
     */
    public StorageDocument storeDocument(@Nonnull Integer providerId,
                                         @Nonnull String path,
                                         @Nonnull InputStream content,
                                         @Nonnull StorageItemMetadata metadata) throws ResponseException {
        var normalizedPath = normalizeInputDocumentPath(path);
        return storeDocument(retrieveProvider(providerId), normalizedPath, content, metadata, ignored -> {});
    }

    /**
     * Stores a file like {@link #storeDocument(Integer, String, InputStream, StorageItemMetadata)}, unless the storage
     * provider was changed. Callers that store several files together pass the lock version of the provider that they
     * have checked, because a new configuration can point to another place.
     */
    public StorageDocument storeDocument(@Nonnull Integer providerId,
                                         @Nullable Long expectedLockVersion,
                                         @Nonnull String path,
                                         @Nonnull InputStream content,
                                         @Nonnull StorageItemMetadata metadata) throws ResponseException {
        var normalizedPath = normalizeInputDocumentPath(path);
        return storeDocument(retrieveUnchangedProvider(providerId, expectedLockVersion), normalizedPath, content, metadata, ignored -> {});
    }

    private <T> StorageDocument storeDocument(@Nonnull StorageProviderEntity provider,
                                              @Nonnull String normalizedPath,
                                              @Nonnull InputStream content,
                                              @Nonnull StorageItemMetadata metadata,
                                              @Nonnull Consumer<StoredFile> onStoring) throws ResponseException {
        StorageProviderDefinition<T> definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        // Check if the provider is read-only before doing any other checks, to avoid unnecessary processing.
        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Dateien gespeichert werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        String targetPath;
        try {
            targetPath = StoragePathUtils.resolveDocumentPath(definition, normalizedPath);
        } catch (StorageException e) {
            throw ResponseException.badRequest(e.getMessage());
        }

        byte[] contentBytes;
        try (var limitedContent = withProviderFileSizeLimit(provider, content);
             var contentBuffer = new ByteArrayOutputStream()) {
            limitedContent.transferTo(contentBuffer);
            contentBytes = contentBuffer.toByteArray();
        } catch (IOException e) {
            if (isCausedByMaxFileSizeExceeded(e)) {
                throw createFileTooLargeException(provider);
            }
            throw ResponseException.internalServerError(e, "Der Inhalt der Datei %s konnte nicht gelesen werden.", StringUtils.quote(normalizedPath));
        }

        // Only respect metadata attributes if the provider definition supports them.
        // Additionally, filter out any metadata attributes that are not supported by the provider definition.
        var filteredMetadata = definition.getSupportsMetadataAttributes()
                ? filterMetadataByRegisteredAttributes(provider, metadata)
                : StorageItemMetadata.empty();

        var action = "Das Speichern der Datei %s".formatted(StringUtils.quote(normalizedPath));
        ExternalRequestGuard.Request<Void, ResponseException> scan = () -> {
            avService.testFile(new ByteArrayInputStream(contentBytes), normalizedPath);
            return null;
        };
        var insideTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        var deadline = new Deadline(storeLimit);
        // The scan needs no database, so its limit also applies within a transaction.
        if (insideTransaction) storeOnOwnThread(deadline, action, scan);

        // Store the document in the storage provider.
        onStoring.accept(new StoredFile(provider, targetPath));
        var indexedBefore = new AtomicReference<Instant>();
        var createdDocument = storeWithin(deadline, action, () -> {
            if (!insideTransaction) scan.send();
            indexedBefore.set(findIndexedAt(provider, targetPath));
            try {
                return definition
                        .storeDocument(config, normalizedPath, new ByteArrayInputStream(contentBytes), filteredMetadata);
            } catch (StorageException e) {
                if (isCausedByMaxFileSizeExceeded(e)) {
                    throw createFileTooLargeException(provider);
                }
                throw wrapStorageException(e);
            }
        });

        var createdDocumentFilteredMetadata = filterMetadataByRegisteredAttributes(provider, createdDocument.getMetadata());
        createdDocument.setMetadata(createdDocumentFilteredMetadata);

        var createdPath = normalizeInputDocumentPath(createdDocument.getPathFromRoot());
        onStoring.accept(new StoredFile(provider, createdPath));
        indexStoredDocument(provider, createdDocument, createdPath, targetPath, indexedBefore.get(), deadline, action);

        return createdDocument;
    }

    /**
     * Indexes a stored file under the path returned by the provider. Uploads to one path replace each other, but their
     * index entries can be saved in another order. If another upload has saved its entry since {@code indexedBefore} was
     * read, the file at the provider may no longer be this one, so the entry describes what the provider holds now. The
     * same applies if the provider was changed during the upload, because its new configuration can name another place.
     */
    private void indexStoredDocument(@Nonnull StorageProviderEntity provider,
                                     @Nonnull StorageDocument createdDocument,
                                     @Nonnull String path,
                                     @Nonnull String expectedPath,
                                     @Nullable Instant indexedBefore,
                                     @Nonnull Deadline deadline,
                                     @Nonnull String action) throws ResponseException {
        // Without the entry of the actual path, it is unknown whether another upload has changed it.
        var indexed = path.equals(expectedPath) && indexDocumentIfUnchanged(provider, createdDocument, path, indexedBefore);
        var current = provider;
        for (var attempt = 0; !indexed; attempt++) {
            if (attempt == INDEX_ATTEMPTS) {
                throw ResponseException.internalServerError(
                        "Die Datei %s wurde gespeichert, aber ihr Eintrag im Speicherindex konnte nicht aktualisiert werden, weil sie laufend ersetzt wird.",
                        StringUtils.quote(path)
                );
            }
            current = retrieveProvider(provider.getId());
            indexed = indexCurrentDocument(current, path, deadline, action);
        }
        // The caller would refer to a file that lies at the previous place.
        if (isPlaceChanged(provider, current)) throw new StorageProviderChangedException(provider);
    }

    /** Makes the index entry describe what the provider holds now. Returns false if it was changed meanwhile. */
    private <T> boolean indexCurrentDocument(@Nonnull StorageProviderEntity provider, @Nonnull String path,
                                             @Nonnull Deadline deadline, @Nonnull String action) throws ResponseException {
        StorageProviderDefinition<T> definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);
        var indexedAt = findIndexedAt(provider, path);
        Optional<StorageDocument> storedDocument = ExternalRequestGuard.followUp(() -> storeWithin(deadline, action, () -> {
            try {
                return definition.retrieveDocument(config, path);
            } catch (StorageException e) {
                throw wrapStorageException(e);
            }
        }));
        if (storedDocument.isEmpty()) {
            // The file was deleted meanwhile, or it lies at the previous place of the provider.
            return indexedAt == null || writeIndex(provider,
                    () -> storageIndexItemRepository.markMissingIfUnchanged(provider.getId(), path, indexedAt, Instant.now()) > 0);
        }
        storedDocument.get().setMetadata(filterMetadataByRegisteredAttributes(provider, storedDocument.get().getMetadata()));
        return indexDocumentIfUnchanged(provider, storedDocument.get(), path, indexedAt);
    }

    private <T> boolean isPlaceChanged(@Nonnull StorageProviderEntity before, @Nonnull StorageProviderEntity after) throws ResponseException {
        if (Objects.equals(before.getLockVersion(), after.getLockVersion())) return false;
        StorageProviderDefinition<T> definition = retrieveDefinition(after);
        return definition.shouldResync(createConfig(before, definition), createConfig(after, definition));
    }

    /** Saves the index entry and the asset, unless the entry was changed since {@code indexedBefore} was read. */
    private boolean indexDocumentIfUnchanged(@Nonnull StorageProviderEntity provider,
                                             @Nonnull StorageDocument document,
                                             @Nonnull String path,
                                             @Nullable Instant indexedBefore) {
        return writeIndex(provider, () -> {
            var indexItem = createDocumentIndexItem(provider, document, path);
            var saved = indexedBefore == null
                    ? storageIndexItemRepository.insertIfAbsent(indexItem)
                    : storageIndexItemRepository.replaceIfUnchanged(indexItem, indexedBefore);
            if (saved == 0) return false;
            ensureAssetForDocument(provider, path);
            return true;
        });
    }

    /**
     * Writes to the index, unless the provider was changed since it was read. A synchronization for the new configuration
     * could already be finished and would not correct the entry anymore.
     *
     * <p>Within a transaction of the caller, the provider is not checked. At REPEATABLE READ, the lock would fail after
     * every synchronization, and at each isolation level it would stop synchronizations until the caller is done.
     */
    private boolean writeIndex(@Nonnull StorageProviderEntity provider, @Nonnull BooleanSupplier write) {
        var checksProvider = !TransactionSynchronizationManager.isActualTransactionActive();
        try {
            return Boolean.TRUE.equals(transaction.execute(status -> {
                if (!write.getAsBoolean()) return false;
                // A synchronization also locks the index entries first and the provider last.
                if (checksProvider && !Objects.equals(
                        storageProviderRepository.findLockVersionForShare(provider.getId()).orElse(null), provider.getLockVersion())) {
                    status.setRollbackOnly();
                    return false;
                }
                return true;
            }));
        } catch (PessimisticLockingFailureException exception) {
            if (!checksProvider) throw exception;
            // Deleting a provider locks it before its index entries, so one of the two can fail with a deadlock. The
            // caller reads the provider again and then reports that it no longer exists.
            return false;
        }
    }

    @Nullable
    private Instant findIndexedAt(@Nonnull StorageProviderEntity provider, @Nonnull String path) {
        return transaction.execute(status -> storageIndexItemRepository.findUpdated(provider.getId(), path).orElse(null));
    }

    public StorageDocument storeDocument(@Nonnull Integer providerId,
                                         @Nonnull String path,
                                         @Nonnull byte[] content,
                                         @Nonnull StorageItemMetadata metadata) throws ResponseException {
        return storeDocument(providerId, path, new ByteArrayInputStream(content), metadata);
    }

    /**
     * Stores a file like {@link #storeDocument(Integer, String, InputStream, StorageItemMetadata)} and tells the caller its
     * place before the upload, and again if the provider has named the actual path. Storing can also fail after the
     * provider has received the file. The caller can then delete it with {@link #deleteDocument(StoredFile)}.
     */
    public StorageDocument storeDocument(@Nonnull Integer providerId,
                                         @Nonnull String path,
                                         @Nonnull byte[] content,
                                         @Nonnull StorageItemMetadata metadata,
                                         @Nonnull Consumer<StoredFile> onStoring) throws ResponseException {
        var normalizedPath = normalizeInputDocumentPath(path);
        return storeDocument(retrieveProvider(providerId), normalizedPath, new ByteArrayInputStream(content), metadata, onStoring);
    }

    @Nonnull
    public StorageDocument updateDocumentMetadata(@Nonnull Integer providerId,
                                                  @Nonnull String path,
                                                  @Nonnull StorageItemMetadata metadata) throws ResponseException {
        var normalizedPath = normalizeInputDocumentPath(path);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Die Metadaten von Dateien können nicht aktualisiert werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        if (!definition.getSupportsMetadataAttributes()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) unterstützt keine Metadatenattribute.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        var filteredMetadata = filterMetadataByRegisteredAttributes(provider, metadata);

        StorageDocument updatedDocument;
        try {
            updatedDocument = definition.updateDocumentMetadata(config, normalizedPath, filteredMetadata);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }

        var updatedDocumentFilteredMetadata = filterMetadataByRegisteredAttributes(provider, updatedDocument.getMetadata());
        updatedDocument.setMetadata(updatedDocumentFilteredMetadata);

        var normalizedUpdatedPath = normalizeInputDocumentPath(updatedDocument.getPathFromRoot());
        var normalizedSourcePath = normalizedPath;
        if (!normalizedSourcePath.equals(normalizedUpdatedPath)) {
            storageIndexItemRepository.moveDocumentPath(provider.getId(), normalizedSourcePath, normalizedUpdatedPath);
        }
        upsertDocumentIndexItem(provider, updatedDocument);

        return updatedDocument;
    }

    @Nonnull
    public StorageDocument moveDocument(@Nonnull Integer providerId,
                                        @Nonnull String sourcePath,
                                        @Nonnull String targetPath) throws ResponseException {
        var normalizedSourcePath = normalizeInputDocumentPath(sourcePath);
        var normalizedTargetPath = normalizeInputDocumentPath(targetPath);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Dateien verschoben werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        StorageDocument movedDocument;
        try {
            movedDocument = definition.moveDocument(config, normalizedSourcePath, normalizedTargetPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }
        var movedDocumentFilteredMetadata = filterMetadataByRegisteredAttributes(provider, movedDocument.getMetadata());
        movedDocument.setMetadata(movedDocumentFilteredMetadata);

        var movedDocumentPath = normalizeInputDocumentPath(movedDocument.getPathFromRoot());
        if (!normalizedSourcePath.equals(movedDocumentPath)) {
            storageIndexItemRepository.moveDocumentPath(provider.getId(), normalizedSourcePath, movedDocumentPath);
        }
        upsertDocumentIndexItem(provider, movedDocument);

        return movedDocument;
    }

    @Nonnull
    public StorageDocument copyDocument(@Nonnull Integer providerId,
                                        @Nonnull String sourcePath,
                                        @Nonnull String targetPath) throws ResponseException {
        var normalizedSourcePath = normalizeInputDocumentPath(sourcePath);
        var normalizedTargetPath = normalizeInputDocumentPath(targetPath);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Dateien kopiert werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        StorageDocument copiedDocument;
        try {
            copiedDocument = definition.copyDocument(config, normalizedSourcePath, normalizedTargetPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }
        var copiedDocumentFilteredMetadata = filterMetadataByRegisteredAttributes(provider, copiedDocument.getMetadata());
        copiedDocument.setMetadata(copiedDocumentFilteredMetadata);

        upsertDocumentIndexItem(provider, copiedDocument);

        return copiedDocument;
    }

    public void deleteDocument(@Nonnull Integer providerId, @Nonnull String path) throws ResponseException {
        var normalizedPath = normalizeInputDocumentPath(path);
        var provider = retrieveProvider(providerId);
        var definition = retrieveDefinition(provider);
        var config = createConfig(provider, definition);

        if (provider.getReadOnlyStorage()) {
            throw ResponseException
                    .badRequest(
                            "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Es können keine Dateien gelöscht werden.",
                            StringUtils.quote(provider.getName()),
                            provider.getId()
                    );
        }

        try {
            definition.deleteDocument(config, normalizedPath);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }

        storageIndexItemRepository
                .deleteById(StorageIndexItemEntityId.of(
                        provider.getId(),
                        normalizedPath
                ));
    }

    /**
     * Deletes a file at the place that has received it, also if the provider was changed or deleted since. If the provider
     * points to another place by now, the index describes that place, and its synchronization corrects the entry.
     */
    public void deleteDocument(@Nonnull StoredFile file) throws ResponseException {
        deleteAtPlace(file.provider(), file.pathFromRoot());

        var current = storageProviderRepository.findById(file.provider().getId()).orElse(null);
        if (current != null && !isPlaceChanged(file.provider(), current)) {
            storageIndexItemRepository.deleteById(StorageIndexItemEntityId.of(current.getId(), file.pathFromRoot()));
        }
    }

    private <T> void deleteAtPlace(@Nonnull StorageProviderEntity provider, @Nonnull String path) throws ResponseException {
        StorageProviderDefinition<T> definition = retrieveDefinition(provider);
        try {
            definition.deleteDocument(createConfig(provider, definition), path);
        } catch (StorageException e) {
            throw wrapStorageException(e);
        }
    }

    private void upsertDocumentIndexItem(@Nonnull StorageProviderEntity provider,
                                         @Nonnull StorageDocument document) throws ResponseException {
        storageIndexItemRepository.save(
                createDocumentIndexItem(provider, document, normalizeInputDocumentPath(document.getPathFromRoot())));
    }

    @Nonnull
    private StorageIndexItemEntity createDocumentIndexItem(@Nonnull StorageProviderEntity provider,
                                                           @Nonnull StorageDocument document,
                                                           @Nonnull String normalizedPath) {
        return new StorageIndexItemEntity(
                provider.getId(),
                provider.getType(),
                normalizedPath,
                false,
                document.getName(),
                document.getSizeInBytes(),
                knownExtensionsService
                        .determineMimeType(document.getName())
                        .orElse(UNKNOWN_MIME_TYPE),
                false,
                document.getMetadata(),
                Instant.now(),
                Instant.now()
        );
    }

    private void ensureAssetForDocument(@Nonnull StorageProviderEntity provider,
                                        @Nonnull String normalizedPath) {
        if (provider.getType() != StorageProviderType.Assets) {
            return;
        }

        var asset = assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(provider.getId(), normalizedPath)
                .orElseGet(() -> new AssetEntity()
                        .setKey(UUID.randomUUID())
                        .setUploaderId(null)
                        .setPrivate(true)
                        .setStorageProviderId(provider.getId())
                        .setStoragePathFromRoot(normalizedPath));

        asset
                .setStorageProviderId(provider.getId())
                .setStoragePathFromRoot(normalizedPath);

        assetRepository.save(asset);
    }

    private void upsertFolderTreeIndex(@Nonnull StorageProviderEntity provider,
                                       @Nonnull StorageFolder folderTree) throws ResponseException {
        upsertFolderIndexItem(provider, folderTree);
        for (var document : folderTree.getDocuments()) {
            var filteredMetadata = filterMetadataByRegisteredAttributes(provider, document.getMetadata());
            document.setMetadata(filteredMetadata);
            upsertDocumentIndexItem(provider, document);
        }
        for (var subfolder : folderTree.getSubfolders()) {
            upsertFolderTreeIndex(provider, subfolder);
        }
    }

    private void upsertFolderIndexItem(@Nonnull StorageProviderEntity provider,
                                       @Nonnull StorageFolder folder) throws ResponseException {
        storageIndexItemRepository.save(createFolderIndexItem(provider, normalizeInputFolderPath(folder.getPathFromRoot())));
    }

    @Nonnull
    private static StorageIndexItemEntity createFolderIndexItem(@Nonnull StorageProviderEntity provider, @Nonnull String normalizedPath) {
        return new StorageIndexItemEntity(
                provider.getId(),
                provider.getType(),
                normalizedPath,
                true,
                StringUtils.getLastPathSegment(normalizedPath),
                0L,
                FOLDER_MIME_TYPE,
                false,
                StorageItemMetadata.empty(),
                Instant.now(),
                Instant.now()
        );
    }

    @Nonnull
    private static String normalizeInputDocumentPath(@Nonnull String path) throws ResponseException {
        try {
            return StoragePathUtils.normalizeDocumentPath(path);
        } catch (StorageException e) {
            throw ResponseException.badRequest(e.getMessage());
        }
    }

    @Nonnull
    private static String normalizeInputFolderPath(@Nonnull String path) throws ResponseException {
        try {
            return StoragePathUtils.normalizeFolderPath(path);
        } catch (StorageException e) {
            throw ResponseException.badRequest(e.getMessage());
        }
    }

    @Nonnull
    private static String normalizeIndexFolderPath(@Nonnull String path) {
        var normalizedPath = path.trim();
        if (!normalizedPath.startsWith("/")) {
            normalizedPath = "/" + normalizedPath;
        }
        if (!normalizedPath.endsWith("/")) {
            normalizedPath = normalizedPath + "/";
        }
        return normalizedPath;
    }

    @Nonnull
    private static String getParentFolderPath(@Nonnull String folderPath) {
        var normalizedPath = normalizeIndexFolderPath(folderPath);
        if ("/".equals(normalizedPath)) {
            return "/";
        }

        var withoutTrailingSlash = normalizedPath.substring(0, normalizedPath.length() - 1);
        var lastSlash = withoutTrailingSlash.lastIndexOf('/');
        if (lastSlash <= 0) {
            return "/";
        }
        return withoutTrailingSlash.substring(0, lastSlash + 1);
    }

    @Nonnull
    private static Pageable createSearchPageable(@Nonnull Pageable pageable) {
        var filteredPageable = PaginationUtils.filterSorting(
                pageable,
                "directory",
                "filename",
                "pathFromRoot",
                "mimeType",
                "sizeInBytes",
                "missing",
                "created",
                "updated"
        );

        if (filteredPageable.getSort().isSorted()) {
            // The path is unique within a storage provider. It keeps the pages of a sorted search free of overlaps and gaps.
            return PaginationUtils.withUniqueOrder(filteredPageable, "pathFromRoot");
        }

        return PageRequest.of(
                filteredPageable.getPageNumber(),
                filteredPageable.getPageSize(),
                Sort.by(
                        Sort.Order.desc("directory"),
                        Sort.Order.asc("filename"),
                        Sort.Order.asc("pathFromRoot")
                )
        );
    }

    @Nonnull
    private ResponseException createFileTooLargeException(@Nonnull StorageProviderEntity provider) {
        // Provider limits are entered in megabytes of 1024² bytes, so getMaxFileSizeInMegabytes() shows the configured number.
        return ResponseException.badRequest("Eine Datei ist zu groß. " + describeUploadLimits(
                provider.getMaxFileSizeInMegabytes(),
                toMegabytes(maxUploadTotalSize)
        ));
    }

    @Nonnull
    private static ResponseException wrapStorageException(@Nonnull StorageException e) {
        return ResponseException.internalServerError(e.getMessage(), e);
    }

    private StorageProviderEntity retrieveProvider(@Nonnull Integer providerId) throws ResponseException {
        return storageProviderRepository
                .findById(providerId)
                .orElseThrow(() -> ResponseException
                        .internalServerError(
                                "Der Speicheranbieter mit der ID %d konnte nicht gefunden werden.",
                                providerId
                        ));
    }

    @Nonnull
    private StorageProviderEntity retrieveUnchangedProvider(@Nonnull Integer providerId,
                                                            @Nullable Long expectedLockVersion) throws ResponseException {
        var provider = retrieveProvider(providerId);
        if (!Objects.equals(provider.getLockVersion(), expectedLockVersion)) {
            throw new StorageProviderChangedException(provider);
        }
        return provider;
    }

    private <T> StorageProviderDefinition<T> retrieveDefinition(@Nonnull StorageProviderEntity provider) throws ResponseException {
        var definition = storageProviderDefinitionService
                .retrieveProviderDefinition(provider.getStorageProviderDefinitionKey(), provider.getStorageProviderDefinitionVersion())
                .orElseThrow(() -> ResponseException
                        .internalServerError(
                                "Die Definition des Speicheranbieters %s (ID %d) mit dem Schlüssel %s (Version %d) konnte nicht gefunden werden.",
                                StringUtils.quote(provider.getName()),
                                provider.getId(),
                                StringUtils.quote(provider.getStorageProviderDefinitionKey()),
                                provider.getStorageProviderDefinitionVersion()
                        ));

        return (StorageProviderDefinition<T>) definition;
    }

    private <T> T createConfig(@Nonnull StorageProviderEntity provider, @Nonnull StorageProviderDefinition<T> definition) throws ResponseException {
        return storageProviderConfigurationService
                .mapToConfig(provider, definition);
    }

    private static StorageItemMetadata filterMetadataByRegisteredAttributes(@Nonnull StorageProviderEntity provider,
                                                                            @Nonnull StorageItemMetadata metadata) {
        var filteredMetadata = new StorageItemMetadata();

        for (var metadataAttribute : provider.getMetadataAttributes()) {
            var key = metadataAttribute.getKey();
            if (metadata.containsKey(key)) {
                filteredMetadata.put(key, metadata.get(key));
            }
        }

        return filteredMetadata;
    }

    private static InputStream withProviderFileSizeLimit(@Nonnull StorageProviderEntity provider,
                                                         @Nonnull InputStream content) {
        var maxFileSize = provider.getMaxFileSizeInBytes() != null ? provider.getMaxFileSizeInBytes() : 0L;
        if (maxFileSize <= 0) {
            return content;
        }

        return new MaxFileSizeLimitedInputStream(content, maxFileSize);
    }

    private static boolean isCausedByMaxFileSizeExceeded(@Nonnull Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof MaxFileSizeExceededIOException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /** The storage provider no longer has the configuration that the caller has checked. */
    public static final class StorageProviderChangedException extends ResponseException {
        private StorageProviderChangedException(@Nonnull StorageProviderEntity provider) {
            super(HttpStatus.CONFLICT, "Der Speicheranbieter %s (ID %d) wurde zwischenzeitlich geändert."
                    .formatted(StringUtils.quote(provider.getName()), provider.getId()), (String) null);
        }
    }

    /** Storing was given up, but the provider can still have received the whole file. */
    public static final class StoringAbortedException extends ResponseException {
        private StoringAbortedException(@Nonnull IOException cause) {
            super(HttpStatus.INTERNAL_SERVER_ERROR, cause.getMessage(), cause);
        }
    }

    private static final class MaxFileSizeExceededIOException extends IOException {
        private MaxFileSizeExceededIOException() {
            super("InputStream exceeds configured max file size.");
        }
    }

    private static final class MaxFileSizeLimitedInputStream extends FilterInputStream {
        private final long maxFileSizeInBytes;
        private long bytesRead;

        private MaxFileSizeLimitedInputStream(@Nonnull InputStream in, long maxFileSizeInBytes) {
            super(in);
            this.maxFileSizeInBytes = maxFileSizeInBytes;
            this.bytesRead = 0;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value != -1) {
                incrementAndValidate(1);
            }
            return value;
        }

        @Override
        public int read(@Nonnull byte[] b, int off, int len) throws IOException {
            int read = super.read(b, off, len);
            if (read > 0) {
                incrementAndValidate(read);
            }
            return read;
        }

        private void incrementAndValidate(int delta) throws IOException {
            bytesRead += delta;
            if (bytesRead > maxFileSizeInBytes) {
                throw new MaxFileSizeExceededIOException();
            }
        }
    }
}
