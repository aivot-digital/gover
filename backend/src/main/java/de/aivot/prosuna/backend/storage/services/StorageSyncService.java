package de.aivot.prosuna.backend.storage.services;

import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntity;
import de.aivot.prosuna.backend.storage.entities.StorageIndexItemEntityId;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderStatus;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItem;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class StorageSyncService {
    private static final Logger logger = LoggerFactory.getLogger(StorageSyncService.class);
    private static final String SYSTEM_SYNC_UPLOADER_ID = null;

    private final KnownExtensionsService knownExtensions;
    private final StorageProviderRepository storageProviderRepository;
    private final StorageProviderDefinitionService storageProviderDefinitionService;
    private final StorageProviderConfigurationService storageProviderConfigurationService;
    private final StorageIndexItemRepository storageIndexItemRepository;
    private final AssetRepository assetRepository;
    private final TransactionTemplate transaction;
    private final MeterRegistry meterRegistry;

    public StorageSyncService(KnownExtensionsService knownExtensions,
                              StorageProviderRepository storageProviderRepository,
                              StorageProviderDefinitionService storageProviderDefinitionService,
                              StorageProviderConfigurationService storageProviderConfigurationService,
                              StorageIndexItemRepository storageIndexItemRepository,
                              AssetRepository assetRepository,
                              PlatformTransactionManager transactionManager,
                              MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        this.knownExtensions = knownExtensions;
        this.storageProviderRepository = storageProviderRepository;
        this.storageProviderDefinitionService = storageProviderDefinitionService;
        this.storageProviderConfigurationService = storageProviderConfigurationService;
        this.storageIndexItemRepository = storageIndexItemRepository;
        this.assetRepository = assetRepository;
        this.transaction = new TransactionTemplate(transactionManager);
        // The run reads the provider long before it locks it to record the result. Under REPEATABLE READ, any provider
        // or index item change committed meanwhile (an edit, a resync request, an upload) would fail the whole run with
        // a serialization error; the run ownership check after the lock already detects a superseded run.
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Runs a requested synchronization. Only one run can claim a request, so duplicate messages do nothing. The
     * provider is locked only to record the result, so requests, edits and the scheduled sweeps do not wait for the
     * storage to be read. If the provider was changed or requested again in the meantime, or a run that started
     * after {@code staleBefore} took it over, the run's index changes are rolled back. Returns whether the provider
     * must be published again, because a newer request is pending.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean syncRequestedStorageProvider(int id, @Nonnull Instant staleBefore) {
        var runId = UUID.randomUUID();
        if (storageProviderRepository.claimSync(id, runId, Instant.now(), staleBefore) != 1) {
            return false;
        }

        try {
            var storageProvider = storageProviderRepository
                    .findById(id)
                    .orElse(null);

            if (storageProvider == null) {
                return false;
            }

            var outcome = transaction.execute(status -> syncClaimed(storageProvider, runId, status));
            if (outcome != null) {
                meterRegistry.counter("prosuna.sync.runs", "type", "storage", "outcome", outcome).increment();
                return false;
            }
        } catch (RuntimeException e) {
            logger
                    .atError()
                    .setMessage("Error syncing storage provider {}: {}")
                    .addArgument(id)
                    .addArgument(e::getMessage)
                    .setCause(e)
                    .log();

            if (storageProviderRepository.failSync(id, runId, e.getMessage(), Instant.now()) == 1) {
                meterRegistry.counter("prosuna.sync.runs", "type", "storage", "outcome", "failed").increment();
                return false;
            }
        }

        // A newer request superseded this run. Releasing it lets the pending request be claimed.
        storageProviderRepository.releaseSync(id, runId);
        return true;
    }

    /**
     * Synchronizes the index and records the result in one transaction. Returns false and rolls back if the run no
     * longer owns the synchronization.
     */
    /** Returns the outcome of the recorded run, or {@code null} if the run was superseded and rolled back. */
    @Nullable
    private String syncClaimed(@Nonnull StorageProviderEntity storageProvider,
                               @Nonnull UUID runId,
                               @Nonnull TransactionStatus status) {
        String failureMessage = null;
        var failed = false;
        try {
            performSync(storageProvider);
        } catch (RuntimeException e) {
            // A failed database operation leaves nothing to commit; the failure is then recorded separately.
            if (status.isRollbackOnly()) {
                throw e;
            }

            logger
                    .atError()
                    .setMessage("Error syncing storage provider {} ({}): {}")
                    .addArgument(storageProvider::getName)
                    .addArgument(storageProvider::getId)
                    .addArgument(e::getMessage)
                    .setCause(e)
                    .log();

            failed = true;
            failureMessage = e.getMessage();
        }

        // Uploads also lock the index entries before the provider. Without this, the entries would be written at the commit.
        storageIndexItemRepository.flush();
        var current = storageProviderRepository
                .findByIdForUpdate(storageProvider.getId())
                .orElse(null);

        if (current == null || current.getStatus() != StorageProviderStatus.Syncing || !runId.equals(current.getSyncRunId())) {
            status.setRollbackOnly();
            return null;
        }

        if (failed) {
            current
                    .setStatus(StorageProviderStatus.SyncFailed)
                    .setStatusMessage(failureMessage);
        } else {
            current
                    .setStatus(StorageProviderStatus.Synced)
                    .setStatusMessage(null)
                    .setLastSync(Instant.now());
        }

        storageProviderRepository.save(current
                .setSyncRunId(null)
                .setSyncStarted(null));
        return failed ? "failed" : "success";
    }

    private void performSync(@Nonnull StorageProviderEntity storageProvider) {
        logger
                .atInfo()
                .setMessage("Syncing storage provider {} ({})")
                .addArgument(storageProvider::getName)
                .addArgument(storageProvider::getId)
                .log();

        var storageDefinition = storageProviderDefinitionService
                .retrieveProviderDefinition(storageProvider.getStorageProviderDefinitionKey(), storageProvider.getStorageProviderDefinitionVersion())
                .orElseThrow(() -> new IllegalStateException(
                        "Die Definition für den Speicheranbieter mit dem Schlüssel " +
                                storageProvider.getStorageProviderDefinitionKey() +
                                " und der Version " +
                                storageProvider.getStorageProviderDefinitionVersion() +
                                " konnte nicht gefunden werden. Bitte stellen Sie sicher, dass die entsprechende Erweiterung installiert ist und Sie die Anwendung neu gestartet haben."
                ));

        // Read before the listing. At READ COMMITTED the run also sees rows committed later (an upload during the run);
        // the listing misses them, but they are not missing. Only rows unchanged since this read may be marked missing.
        var indexedBeforeListing = storageIndexItemRepository.findStatesByStorageProviderId(storageProvider.getId());

        var root = getRoot(storageProvider, storageDefinition);
        var supportsMetadataAttributes = storageDefinition.getSupportsMetadataAttributes();

        Set<String> syncedPaths = new HashSet<>();

        root.apply(
                folder -> {
                    logger
                            .atInfo()
                            .setMessage("Storage provider '{}' root folder synced at path '{}'")
                            .addArgument(storageProvider::getName)
                            .addArgument(folder::getPathFromRoot)
                            .log();

                    var folderItem = storageIndexItemRepository
                            .findById(StorageIndexItemEntityId.of(storageProvider.getId(), folder.getPathFromRoot()))
                            .orElse(null);

                    if (folderItem == null) {
                        var created = createdForNewIndexItem(folder);
                        folderItem = new StorageIndexItemEntity(
                                storageProvider.getId(),
                                storageProvider.getType(),
                                folder.getPathFromRoot(),
                                true,
                                folder.getName(),
                                0L,
                                StorageService.FOLDER_MIME_TYPE,
                                false,
                                StorageItemMetadata.empty(), // Only store metadata for documents, not for folders for now
                                created,
                                updatedForNewIndexItem(folder, created)
                        );
                        storageIndexItemRepository.save(folderItem);
                    } else {
                        var dataChanged = hasFolderIndexItemChanged(folderItem, storageProvider, folder);
                        var timestampChanged = hasIndexItemTimestampsChanged(folderItem, folder);

                        if (dataChanged || timestampChanged) {
                            folderItem
                                    .setStorageProviderType(storageProvider.getType())
                                    .setMimeType(StorageService.FOLDER_MIME_TYPE)
                                    .setDirectory(true)
                                    .setFilename(folder.getName())
                                    .setSizeInBytes(0L)
                                    .setMissing(false)
                                    .setMetadata(StorageItemMetadata.empty());
                            applyIndexItemTimestamps(folderItem, folder, dataChanged);

                            storageIndexItemRepository.save(folderItem);
                        }
                    }

                    syncedPaths.add(folder.getPathFromRoot());

                    for (var document : folder.getDocuments()) {
                        var filteredDocumentMetadata = supportsMetadataAttributes
                                ? filterMetadataByRegisteredAttributes(storageProvider, document.getMetadata())
                                : StorageItemMetadata.empty();

                        var docItem = storageIndexItemRepository
                                .findById(StorageIndexItemEntityId.of(storageProvider.getId(), document.getPathFromRoot()))
                                .orElse(null);

                        var mimeType = knownExtensions
                                .determineMimeType(document.getName())
                                .orElse(MediaType.APPLICATION_OCTET_STREAM_VALUE);

                        if (docItem == null) {
                            var created = createdForNewIndexItem(document);
                            docItem = new StorageIndexItemEntity(
                                    storageProvider.getId(),
                                    storageProvider.getType(),
                                    document.getPathFromRoot(),
                                    false,
                                    document.getName(),
                                    document.getSizeInBytes(),
                                    mimeType,
                                    false,
                                    filteredDocumentMetadata,
                                    created,
                                    updatedForNewIndexItem(document, created)
                            );
                            storageIndexItemRepository.save(docItem);
                        } else {
                            var dataChanged = hasDocumentIndexItemChanged(docItem, storageProvider, document, mimeType, filteredDocumentMetadata);
                            var timestampChanged = hasIndexItemTimestampsChanged(docItem, document);

                            if (dataChanged || timestampChanged) {
                                docItem
                                        .setStorageProviderType(storageProvider.getType())
                                        .setMimeType(mimeType)
                                        .setDirectory(false)
                                        .setFilename(document.getName())
                                        .setSizeInBytes(document.getSizeInBytes())
                                        .setMissing(false)
                                        .setMetadata(filteredDocumentMetadata);
                                applyIndexItemTimestamps(docItem, document, dataChanged);

                                storageIndexItemRepository.save(docItem);
                            }
                        }

                        syncAssetEntityForDocument(storageProvider, docItem);

                        syncedPaths.add(docItem.getPathFromRoot());
                    }
                }
        );

        // Mark old entries as missing
        for (var item : indexedBeforeListing) {
            if (syncedPaths.contains(item.pathFromRoot())) {
                continue;
            }

            // An item changed, moved or deleted during the run is skipped.
            var marked = storageIndexItemRepository.markMissingIfUnchanged(
                    storageProvider.getId(),
                    item.pathFromRoot(),
                    item.updated(),
                    Instant.now()
            );
            if (marked == 0) {
                continue;
            }

            logger
                    .atInfo()
                    .setMessage("Removing stale storage index item at path '{}' for storage provider '{}' ({})")
                    .addArgument(item::pathFromRoot)
                    .addArgument(storageProvider::getName)
                    .addArgument(storageProvider::getId)
                    .log();

            if (!item.directory()) {
                removeAssetEntityForMissingDocument(storageProvider, item.pathFromRoot());
            }
        }
    }

    private <T> StorageFolder getRoot(StorageProviderEntity e, StorageProviderDefinition<T> def) {
        T config;
        try {
            config = storageProviderConfigurationService
                    .mapToConfig(e, def);
        } catch (ResponseException ex) {
            throw new IllegalStateException(
                    "Die Konfiguration des Speicheranbieters " +
                            e.getName() +
                            " mit dem Schlüssel " +
                            e.getStorageProviderDefinitionKey() +
                            " und der Version " +
                            e.getStorageProviderDefinitionVersion() +
                            " für die Speicheranbieter-Definition konnte nicht verarbeitet werden. Bitte stellen Sie sicher, dass der Speicheranbieter korrekt konfiguriert ist.", ex);
        }

        try {
            // Initialize provider for usage
            def.initializeProvider(config);

            // Retrieve root folder recursively
            return def.rootFolder(config, true);
        } catch (StorageException ex) {
            throw new IllegalStateException(
                    "Der Speicheranbieter " +
                            e.getName() +
                            " (" + e.getId() + ") konnte nicht synchronisiert werden, da auf den Speicher nicht zugegriffen werden konnte.",
                    ex
            );
        }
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

    private static boolean hasDocumentIndexItemChanged(@Nonnull StorageIndexItemEntity existingItem,
                                                       @Nonnull StorageProviderEntity storageProvider,
                                                       @Nonnull StorageDocument document,
                                                       @Nonnull String mimeType,
                                                       @Nonnull StorageItemMetadata filteredDocumentMetadata) {
        return !Objects.equals(existingItem.getStorageProviderType(), storageProvider.getType())
                || !Objects.equals(existingItem.getMimeType(), mimeType)
                || !Objects.equals(existingItem.getDirectory(), false)
                || !Objects.equals(existingItem.getFilename(), document.getName())
                || !Objects.equals(existingItem.getSizeInBytes(), document.getSizeInBytes())
                || !Objects.equals(existingItem.getMissing(), false)
                || !Objects.equals(existingItem.getMetadata(), filteredDocumentMetadata);
    }

    private static boolean hasFolderIndexItemChanged(@Nonnull StorageIndexItemEntity existingItem,
                                                     @Nonnull StorageProviderEntity storageProvider,
                                                     @Nonnull StorageFolder folder) {
        return !Objects.equals(existingItem.getStorageProviderType(), storageProvider.getType())
                || !Objects.equals(existingItem.getMimeType(), StorageService.FOLDER_MIME_TYPE)
                || !Objects.equals(existingItem.getDirectory(), true)
                || !Objects.equals(existingItem.getFilename(), folder.getName())
                || !Objects.equals(existingItem.getSizeInBytes(), 0L)
                || !Objects.equals(existingItem.getMissing(), false)
                || !Objects.equals(existingItem.getMetadata(), StorageItemMetadata.empty());
    }

    private static boolean hasIndexItemTimestampsChanged(@Nonnull StorageIndexItemEntity existingItem,
                                                         @Nonnull StorageItem item) {
        return item.getCreated() != null && !Objects.equals(existingItem.getCreated(), item.getCreated())
                || item.getUpdated() != null && !Objects.equals(existingItem.getUpdated(), item.getUpdated());
    }

    @Nonnull
    private static Instant createdForNewIndexItem(@Nonnull StorageItem item) {
        if (item.getCreated() != null) {
            return item.getCreated();
        }
        if (item.getUpdated() != null) {
            return item.getUpdated();
        }
        return Instant.now();
    }

    @Nonnull
    private static Instant updatedForNewIndexItem(@Nonnull StorageItem item,
                                                  @Nonnull Instant created) {
        return item.getUpdated() != null ? item.getUpdated() : created;
    }

    private static void applyIndexItemTimestamps(@Nonnull StorageIndexItemEntity indexItem,
                                                 @Nonnull StorageItem item,
                                                 boolean dataChanged) {
        if (item.getCreated() != null) {
            indexItem.setCreated(item.getCreated());
        }
        if (item.getUpdated() != null) {
            indexItem.setUpdated(item.getUpdated());
        } else if (dataChanged) {
            indexItem.setUpdated(Instant.now());
        } else if (item.getCreated() != null) {
            // A created-only provider timestamp should not turn into a synthetic updated timestamp.
            indexItem.setUpdated(indexItem.getUpdated());
        }
    }

    private void syncAssetEntityForDocument(@Nonnull StorageProviderEntity storageProvider,
                                            @Nonnull StorageIndexItemEntity documentIndexItem) {
        if (storageProvider.getType() != StorageProviderType.Assets) {
            return;
        }

        var asset = assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProvider.getId(), documentIndexItem.getPathFromRoot())
                .orElseGet(() -> new AssetEntity()
                        .setKey(UUID.randomUUID())
                        .setUploaderId(SYSTEM_SYNC_UPLOADER_ID)
                        .setPrivate(true)
                        .setStorageProviderId(storageProvider.getId())
                        .setStoragePathFromRoot(documentIndexItem.getPathFromRoot()));

        asset.setStorageProviderId(storageProvider.getId());
        asset.setStoragePathFromRoot(documentIndexItem.getPathFromRoot());

        assetRepository.save(asset);
    }

    private void removeAssetEntityForMissingDocument(@Nonnull StorageProviderEntity storageProvider,
                                                     @Nonnull String pathFromRoot) {
        if (storageProvider.getType() != StorageProviderType.Assets) {
            return;
        }

        assetRepository
                .findByStorageProviderIdAndStoragePathFromRoot(storageProvider.getId(), pathFromRoot)
                .ifPresent(assetRepository::delete);
    }
}
