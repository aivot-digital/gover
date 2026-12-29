package de.aivot.prosuna.backend.storage.services;

import de.aivot.prosuna.backend.asset.configs.DefaultStorageAssetsSystemConfigDefinition;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.EntityService;
import de.aivot.prosuna.backend.process.configs.DefaultStorageProcessAttachmentsSystemConfigDefinition;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderStatus;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Service
public class StorageProviderService implements EntityService<StorageProviderEntity, Integer> {
    private final StorageProviderRepository storageProviderRepository;
    private final StorageProviderDefinitionService storageProviderDefinitionService;
    private final StorageProviderConfigurationService storageProviderConfigurationService;
    private final StorageSyncWorker storageSyncWorker;
    private final DataSize maxFileSize;
    private final SystemConfigService systemConfigService;

    @Autowired
    public StorageProviderService(StorageProviderRepository storageProviderRepository,
                                  StorageProviderDefinitionService storageProviderDefinitionService,
                                  StorageProviderConfigurationService storageProviderConfigurationService,
                                  StorageSyncWorker storageSyncWorker,
                                  @Value("${spring.servlet.multipart.max-file-size}") DataSize maxFileSize,
                                  SystemConfigService systemConfigService) {
        this.storageProviderRepository = storageProviderRepository;
        this.storageProviderDefinitionService = storageProviderDefinitionService;
        this.storageProviderConfigurationService = storageProviderConfigurationService;
        this.storageSyncWorker = storageSyncWorker;
        this.maxFileSize = maxFileSize;
        this.systemConfigService = systemConfigService;
    }

    @Nonnull
    @Override
    public StorageProviderEntity create(@Nonnull StorageProviderEntity entity) throws ResponseException {
        // Retrieve the payment provider definition
        var def = storageProviderDefinitionService
                .retrieveProviderDefinition(entity.getStorageProviderDefinitionKey(), entity.getStorageProviderDefinitionVersion())
                .orElseThrow(() -> new ResponseException(HttpStatus.BAD_REQUEST, "Der ausgewählte Speicheranbieter wurde nicht gefunden."));

        // Validate the configuration of the provider
        validateProvider(def, entity);

        // Validate of the systemwide max file size is exceeded
        validateMaxFileSize(entity);

        // Ensure the ID is null for creation
        entity.setId(null);

        // Set initial status
        entity.setStatus(StorageProviderStatus.SyncPending);

        // Save and return the storage provider entity
        var res = storageProviderRepository.save(entity);

        // Trigger synchronization
        storageSyncWorker.publish(res.getId());

        return res;
    }

    @NotNull
    @Override
    public Page<StorageProviderEntity> performList(
            @Nonnull Pageable pageable,
            @Nullable Specification<StorageProviderEntity> specification,
            @Nullable Filter<StorageProviderEntity> filter) {
        return storageProviderRepository
                .findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<StorageProviderEntity> retrieve(
            @Nonnull Integer key
    ) {
        return storageProviderRepository
                .findById(key);
    }

    @Nonnull
    public List<StorageProviderEntity> listAllByType(@Nonnull StorageProviderType type) {
        return storageProviderRepository
                .findAllByType(type);
    }

    @Nonnull
    @Override
    public Optional<StorageProviderEntity> retrieve(
            @Nonnull Specification<StorageProviderEntity> specification
    ) {
        return storageProviderRepository
                .findOne(specification);
    }

    @Override
    public boolean exists(@Nonnull Integer id) {
        return storageProviderRepository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<StorageProviderEntity> specification) {
        return storageProviderRepository.exists(specification);
    }

    @Nonnull
    @Override
    public StorageProviderEntity performUpdate(
            @Nonnull Integer id,
            @Nonnull StorageProviderEntity entity,
            @Nonnull StorageProviderEntity existingEntity
    ) throws ResponseException {
        validateMaxFileSize(entity);

        // A resynchronization is requested through requestSync, not by sending the pending status.
        if (existingEntity.getSystemProvider()) {
            throw ResponseException.badRequest("Dieser Speicheranbieter kann nicht bearbeitet werden.");
        }

        // Only the switch is checked, so a default provider that is already read-only can still be edited.
        if (!Boolean.TRUE.equals(existingEntity.getReadOnlyStorage()) && Boolean.TRUE.equals(entity.getReadOnlyStorage())) {
            testSystemConfigRelated(DefaultStorageProcessAttachmentsSystemConfigDefinition.KEY, existingEntity, "Anlagen von Vorgängen", "auf schreibgeschützt gesetzt");
            testSystemConfigRelated(DefaultStorageAssetsSystemConfigDefinition.DEFAULT_STORAGE_ASSETS_KEY, existingEntity, "Dateien und Medien", "auf schreibgeschützt gesetzt");
        }

        var def = storageProviderDefinitionService
                .retrieveProviderDefinition(
                        existingEntity.getStorageProviderDefinitionKey(),
                        existingEntity.getStorageProviderDefinitionVersion()
                )
                .orElseThrow(() -> ResponseException.badRequest(
                        "Die Speicheranbieter-Definition mit dem Schlüssel " +
                                existingEntity.getStorageProviderDefinitionKey() +
                                " und der Version " +
                                existingEntity.getStorageProviderDefinitionVersion() +
                                " ist nicht vorhanden")
                );

        existingEntity.setName(entity.getName());
        existingEntity.setDescription(entity.getDescription());
        existingEntity.setMaxFileSizeInBytes(entity.getMaxFileSizeInBytes());
        existingEntity.setReadOnlyStorage(entity.getReadOnlyStorage());
        existingEntity.setTestProvider(entity.getTestProvider());
        existingEntity.setMetadataAttributes(entity.getMetadataAttributes());

        var shouldResync = shouldResync(def, existingEntity, entity);

        if (shouldResync) {
            existingEntity
                    .setStatus(StorageProviderStatus.SyncPending)
                    .setStatusMessage(null);
        }

        // Assign this here to prevent resync check failing due to overwritten data
        existingEntity.setConfiguration(entity.getConfiguration());

        // Validate the metadata and configuration
        validateProvider(def, existingEntity);

        var res = storageProviderRepository
                .save(existingEntity);

        if (shouldResync) {
            storageSyncWorker.publish(res.getId());
        }

        return res;
    }

    /**
     * Requests a resynchronization of a provider, including a system provider. The request is stored as the pending
     * status, so it is published again if the message is lost.
     */
    @Nonnull
    public StorageProviderEntity requestSync(@Nonnull Integer id) throws ResponseException {
        if (storageProviderRepository.requestSync(id, Instant.now()) != 1) {
            throw ResponseException.notFound();
        }

        storageSyncWorker.publish(id);

        return storageProviderRepository
                .findById(id)
                .orElseThrow(ResponseException::notFound);
    }

    /**
     * Tests the connection to the storage of a provider and, if requested, whether the storage can be written to.
     * A read-only provider is never written to, so the writable check is refused for it before the storage is
     * contacted.
     *
     * @throws ResponseException if the requested test must not run for this provider
     * @throws StorageException  if the storage failed the test
     */
    public <T> void testConnection(@Nonnull StorageProviderEntity provider,
                                   @Nonnull StorageProviderDefinition<T> definition,
                                   boolean checkWritable) throws ResponseException, StorageException {
        if (checkWritable && Boolean.TRUE.equals(provider.getReadOnlyStorage())) {
            throw ResponseException.badRequest(
                    "Der Speicheranbieter %s (ID %d) ist schreibgeschützt. Die Beschreibbarkeit kann nicht getestet werden.",
                    StringUtils.quote(provider.getName()),
                    provider.getId()
            );
        }

        testStorage(provider, definition, checkWritable);
    }

    /**
     * Tests the connection to the storage of a provider without changing the storage, as an unattended test has to.
     * Whether the storage can be written to is only checked where the provider is meant to be written to and the
     * check itself leaves no trace. A provider whose check writes a test object is therefore only tested for its
     * connection.
     *
     * @throws StorageException if the storage failed the test
     */
    public <T> void testConnectionWithoutChanges(@Nonnull StorageProviderEntity provider,
                                                 @Nonnull StorageProviderDefinition<T> definition) throws StorageException {
        var checkWritable = !Boolean.TRUE.equals(provider.getReadOnlyStorage())
                && definition.writableCheckLeavesStorageUnchanged();

        testStorage(provider, definition, checkWritable);
    }

    private <T> void testStorage(@Nonnull StorageProviderEntity provider,
                                 @Nonnull StorageProviderDefinition<T> definition,
                                 boolean checkWritable) throws StorageException {
        T config;
        try {
            config = storageProviderConfigurationService
                    .mapToConfig(provider, definition);
        } catch (ResponseException e) {
            throw new StorageException(e, "Fehler beim Konvertieren der Speicheranbieter-Konfiguration.");
        }

        definition.testConnection(config, checkWritable);
    }

    private <T> boolean shouldResync(@Nonnull StorageProviderDefinition<T> def,
                                     @Nonnull StorageProviderEntity existing,
                                     @Nonnull StorageProviderEntity updated) throws ResponseException {
        var existingConfig = storageProviderConfigurationService
                .mapToConfig(existing, def);
        var updatedConfig = storageProviderConfigurationService
                .mapToConfig(updated, def);
        return def.shouldResync(existingConfig, updatedConfig);
    }

    @Override
    public void performDelete(
            @Nonnull StorageProviderEntity entity
    ) throws ResponseException {
        if (entity.getSystemProvider()) {
            throw ResponseException
                    .badRequest("Dieser Speicheranbieter kann nicht gelöscht werden, da es sich um einen Systemanbieter handelt");
        }

        testSystemConfigRelated(DefaultStorageProcessAttachmentsSystemConfigDefinition.KEY, entity, "Anlagen von Vorgängen", "gelöscht");
        testSystemConfigRelated(DefaultStorageAssetsSystemConfigDefinition.DEFAULT_STORAGE_ASSETS_KEY, entity, "Dateien und Medien", "gelöscht");

        // TODO: Check if any file of this storage provider is used in a process or process instance.

        storageProviderRepository.delete(entity);
    }

    /**
     * Prevents an operation, named by its past participle such as "gelöscht", that would leave a default storage
     * provider unable to store new files.
     */
    private void testSystemConfigRelated(@Nonnull String key,
                                         @Nonnull StorageProviderEntity entity,
                                         @Nonnull String label,
                                         @Nonnull String operation) throws ResponseException {
        var defaultAttachmentStorageIdRaw = systemConfigService
                .getValue(key);

        if (defaultAttachmentStorageIdRaw instanceof String defaultAttachmentStorageIdStr) {
            Integer defaultAttachmentStorageId;
            try {
                defaultAttachmentStorageId = Integer
                        .parseInt(defaultAttachmentStorageIdStr);
            } catch (NumberFormatException e) {
                throw ResponseException.internalServerError(
                        e,
                        "Die Systemkonfiguration %s enthält eine ungültige ID für den Standard-Speicheranbieter für %s: %s.",
                        StringUtils.quote(key),
                        StringUtils.quote(label),
                        StringUtils.quote(defaultAttachmentStorageIdStr)
                );
            }

            if (defaultAttachmentStorageId.equals(entity.getId())) {
                throw ResponseException
                        .badRequest(
                                String.format(
                                        "Dieser Speicheranbieter kann nicht %s werden, da es sich um den Standardanbieter für %s handelt.",
                                        operation,
                                        StringUtils.quote(label)
                                )
                        );
            }
        }
    }

    private void validateMaxFileSize(@Nonnull StorageProviderEntity entity) throws ResponseException {
        // Spring treats a negative multipart limit (-1) as unlimited.
        if (!maxFileSize.isNegative() && entity.getMaxFileSizeInBytes() > maxFileSize.toBytes()) {
            var message = "Die maximale Dateigröße des Speicheranbieters darf die systemweite Grenze für Uploads nicht überschreiten. Systemweit gelten %d Megabyte."
                    .formatted(maxFileSize.toMegabytes());
            var derivedRuntimeData = new DerivedRuntimeElementData();
            derivedRuntimeData.putError("maxFileSizeInBytes", message);
            throw ResponseException.badRequest(message, derivedRuntimeData);
        }
    }

    private <T> void validateProvider(@Nonnull StorageProviderDefinition<T> def,
                                      @Nonnull StorageProviderEntity entity) throws ResponseException {
        // Check if the configuration is valid
        var config = storageProviderConfigurationService
                .mapToConfig(entity, def);
        def.validateConfiguration(entity, config);

        // Check if the metadata attributes are valid
        def.validateMetadataAttributes(entity.getMetadataAttributes());
    }
}
