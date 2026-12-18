package de.aivot.prosuna.backend.storage.entities;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.converters.AuthoredElementValuesConverter;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.storage.converters.StorageProviderMetadataAttributesConverter;
import de.aivot.prosuna.backend.storage.enums.StorageProviderStatus;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.models.StorageProviderMetadataAttribute;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.OptimisticLock;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "storage_providers")
public class StorageProviderEntity implements LockVersioned {
    private static final String ID_SEQUENCE_NAME = "storage_providers_id_seq";

    @Id
    @Nonnull
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = ID_SEQUENCE_NAME)
    @SequenceGenerator(name = ID_SEQUENCE_NAME, allocationSize = 1)
    @NotNull(message = "Die ID des Speicheranbieters muss angegeben werden.")
    private Integer id;

    @Nonnull
    @NotNull(message = "Der Definitionsschlüssel des Speicheranbieters muss angegeben werden.")
    @NotBlank(message = "Der Definitionsschlüssel des Speicheranbieters darf nicht leer sein.")
    @Size(max = 255, message = "Der Definitionsschlüssel des Speicheranbieters darf maximal 255 Zeichen lang sein.")
    private String storageProviderDefinitionKey;

    @Nonnull
    @NotNull(message = "Die Definitionsversion des Speicheranbieters muss angegeben werden.")
    private Integer storageProviderDefinitionVersion;

    @Nonnull
    @NotNull(message = "Der Name des Speicheranbieters muss angegeben werden.")
    @NotBlank(message = "Der Name des Speicheranbieters darf nicht leer sein.")
    @Size(max = 255, message = "Der Name des Speicheranbieters darf maximal 255 Zeichen lang sein.")
    private String name;

    @Nonnull
    @NotNull(message = "Die Beschreibung des Speicheranbieters muss angegeben werden.")
    @Size(max = 1024, message = "Die Beschreibung des Speicheranbieters darf maximal 1024 Zeichen lang sein.")
    private String description;

    @Nonnull
    @NotNull(message = "Der Typ des Speicheranbieters muss angegeben werden.")
    @Column(columnDefinition = "int2")
    private StorageProviderType type;

    // Sync bookkeeping and the update timestamp do not raise the lock version, so a finished sync
    // does not make open edit forms outdated. Content changes by a sync still do.
    @OptimisticLock(excluded = true)
    @Nonnull
    @NotNull(message = "Der Status des Speicheranbieters muss angegeben werden.")
    @Column(columnDefinition = "int2")
    private StorageProviderStatus status;

    @OptimisticLock(excluded = true)
    @Nullable
    @Size(max = 4096, message = "Die Statusnachricht des Speicheranbieters darf maximal 4096 Zeichen lang sein.")
    private String statusMessage;

    @Nonnull
    @NotNull(message = "Geben Sie an, ob der Speicheranbieter schreibgeschützt ist.")
    @ColumnDefault("FALSE")
    private Boolean readOnlyStorage;

    @Nonnull
    @NotNull(message = "Die Konfiguration des Speicheranbieters muss angegeben werden.")
    @Column(columnDefinition = "jsonb")
    @Convert(converter = AuthoredElementValuesConverter.class)
    private AuthoredElementValues configuration;

    @Nonnull
    @NotNull(message = "Die maximale Dateigröße des Speicheranbieters muss angegeben werden.")
    @Min(value = 0, message = "Die maximale Dateigröße des Speicheranbieters muss größer oder gleich 0 sein.")
    @ColumnDefault("0")
    private Long maxFileSizeInBytes;

    @Nonnull
    @NotNull(message = "Geben Sie an, ob der Speicheranbieter vor dem Löschen geschützt ist.")
    @ColumnDefault("FALSE")
    private Boolean systemProvider;

    @Nonnull
    @NotNull(message = "Geben Sie an, ob der Speicheranbieter im Testbetrieb verwendet wird.")
    @ColumnDefault("FALSE")
    private Boolean testProvider;

    @Nonnull
    @NotNull(message = "Die Liste der Metadatenattribute des Speicheranbieters muss angegeben werden.")
    @Column(columnDefinition = "jsonb")
    @Convert(converter = StorageProviderMetadataAttributesConverter.class)
    private List<StorageProviderMetadataAttribute> metadataAttributes;

    // The run that claimed the requested synchronization and when it started. Only this run records its result.
    @OptimisticLock(excluded = true)
    @Nullable
    @JsonIgnore
    private UUID syncRunId;

    @OptimisticLock(excluded = true)
    @Nullable
    @JsonIgnore
    private Instant syncStarted;

    @OptimisticLock(excluded = true)
    @Nullable
    private Instant lastSync;

    @Nonnull
    private Instant created;

    @OptimisticLock(excluded = true)
    @Nonnull
    private Instant updated;

    @Nullable
    @Version
    @Column(nullable = false)
    private Long lockVersion;

    // region Signals

    @PrePersist
    protected void onCreate() {
        created = Instant.now();
        updated = created;
    }

    @PreUpdate
    protected void onUpdate() {
        updated = Instant.now();
    }

    // endregion

    // region Constructors

    public StorageProviderEntity() {
    }

    public StorageProviderEntity(@Nonnull Integer id,
                                 @Nonnull String storageProviderDefinitionKey,
                                 @Nonnull Integer storageProviderDefinitionVersion,
                                 @Nonnull String name,
                                 @Nonnull String description,
                                 @Nonnull StorageProviderType type,
                                 @Nonnull StorageProviderStatus status,
                                 @Nullable String statusMessage,
                                 @Nonnull Boolean readOnlyStorage,
                                 @Nonnull Boolean testProvider,
                                 @Nonnull AuthoredElementValues configuration,
                                 @Nonnull Long maxFileSizeInBytes,
                                 @Nonnull Boolean systemProvider,
                                 @Nonnull List<StorageProviderMetadataAttribute> metadataAttributes,
                                 @Nullable Instant lastSync,
                                 @Nonnull Instant created,
                                 @Nonnull Instant updated) {
        this.id = id;
        this.storageProviderDefinitionKey = storageProviderDefinitionKey;
        this.storageProviderDefinitionVersion = storageProviderDefinitionVersion;
        this.name = name;
        this.description = description;
        this.type = type;
        this.status = status;
        this.statusMessage = statusMessage;
        this.readOnlyStorage = readOnlyStorage;
        this.configuration = configuration;
        this.maxFileSizeInBytes = maxFileSizeInBytes;
        this.systemProvider = systemProvider;
        this.testProvider = testProvider;
        this.metadataAttributes = metadataAttributes;
        this.lastSync = lastSync;
        this.created = created;
        this.updated = updated;
    }

    // endregion

    // region Equals & HashCode

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        StorageProviderEntity that = (StorageProviderEntity) o;
        return Objects.equals(id, that.id) && Objects.equals(storageProviderDefinitionKey, that.storageProviderDefinitionKey) && Objects.equals(storageProviderDefinitionVersion, that.storageProviderDefinitionVersion) && Objects.equals(name, that.name) && Objects.equals(description, that.description) && type == that.type && status == that.status && Objects.equals(statusMessage, that.statusMessage) && Objects.equals(readOnlyStorage, that.readOnlyStorage) && Objects.equals(testProvider, that.testProvider) && Objects.equals(configuration, that.configuration) && Objects.equals(maxFileSizeInBytes, that.maxFileSizeInBytes) && Objects.equals(systemProvider, that.systemProvider) && Objects.equals(metadataAttributes, that.metadataAttributes) && Objects.equals(syncRunId, that.syncRunId) && Objects.equals(syncStarted, that.syncStarted) && Objects.equals(lastSync, that.lastSync) && Objects.equals(created, that.created) && Objects.equals(updated, that.updated);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, storageProviderDefinitionKey, storageProviderDefinitionVersion, name, description, type, status, statusMessage, readOnlyStorage, testProvider, configuration, maxFileSizeInBytes, systemProvider, metadataAttributes, syncRunId, syncStarted, lastSync, created, updated);
    }

    // endregion

    // region Getters & Setters

    @Nonnull
    public Integer getId() {
        return id;
    }

    public StorageProviderEntity setId(@Nonnull Integer id) {
        this.id = id;
        return this;
    }

    @Nonnull
    public String getStorageProviderDefinitionKey() {
        return storageProviderDefinitionKey;
    }

    public StorageProviderEntity setStorageProviderDefinitionKey(@Nonnull String storageProviderDefinitionKey) {
        this.storageProviderDefinitionKey = storageProviderDefinitionKey;
        return this;
    }

    @Nonnull
    public Integer getStorageProviderDefinitionVersion() {
        return storageProviderDefinitionVersion;
    }

    public StorageProviderEntity setStorageProviderDefinitionVersion(@Nonnull Integer storageProviderDefinitionVersion) {
        this.storageProviderDefinitionVersion = storageProviderDefinitionVersion;
        return this;
    }

    @Nonnull
    public String getName() {
        return name;
    }

    public StorageProviderEntity setName(@Nonnull String name) {
        this.name = name;
        return this;
    }

    @Nonnull
    public String getDescription() {
        return description;
    }

    public StorageProviderEntity setDescription(@Nonnull String description) {
        this.description = description;
        return this;
    }

    @Nonnull
    public StorageProviderType getType() {
        return type;
    }

    public StorageProviderEntity setType(@Nonnull StorageProviderType type) {
        this.type = type;
        return this;
    }

    @Nonnull
    public StorageProviderStatus getStatus() {
        return status;
    }

    public StorageProviderEntity setStatus(@Nonnull StorageProviderStatus status) {
        this.status = status;
        return this;
    }

    @Nullable
    public String getStatusMessage() {
        return statusMessage;
    }

    public StorageProviderEntity setStatusMessage(@Nullable String statusMessage) {
        this.statusMessage = statusMessage;
        return this;
    }

    @Nonnull
    public Boolean getReadOnlyStorage() {
        return readOnlyStorage;
    }

    public StorageProviderEntity setReadOnlyStorage(@Nonnull Boolean readOnly) {
        this.readOnlyStorage = readOnly;
        return this;
    }

    @Nonnull
    public Boolean getTestProvider() {
        return testProvider;
    }

    public StorageProviderEntity setTestProvider(@Nonnull Boolean testProvider) {
        this.testProvider = testProvider;
        return this;
    }

    @Nonnull
    public AuthoredElementValues getConfiguration() {
        return configuration;
    }

    public StorageProviderEntity setConfiguration(@Nonnull AuthoredElementValues configuration) {
        this.configuration = configuration;
        return this;
    }

    @Nonnull
    public Long getMaxFileSizeInBytes() {
        return maxFileSizeInBytes;
    }

    /**
     * The limit in megabytes of 1024² bytes, the unit the staff UI uses for it and Spring for the system-wide limits.
     */
    @JsonIgnore
    public double getMaxFileSizeInMegabytes() {
        return ((double) maxFileSizeInBytes) / (1024.0d * 1024.0d);
    }

    public StorageProviderEntity setMaxFileSizeInBytes(@Nonnull Long maxFileSizeInBytes) {
        this.maxFileSizeInBytes = maxFileSizeInBytes;
        return this;
    }

    @Nonnull
    public Boolean getSystemProvider() {
        return systemProvider;
    }

    public StorageProviderEntity setSystemProvider(@Nonnull Boolean preventDeletion) {
        this.systemProvider = preventDeletion;
        return this;
    }

    @Nonnull
    public List<StorageProviderMetadataAttribute> getMetadataAttributes() {
        return metadataAttributes;
    }

    public StorageProviderEntity setMetadataAttributes(@Nonnull List<StorageProviderMetadataAttribute> metadataAttributes) {
        this.metadataAttributes = metadataAttributes;
        return this;
    }

    @Nullable
    public Instant getLastSync() {
        return lastSync;
    }

    @Nullable
    public UUID getSyncRunId() {
        return syncRunId;
    }

    public StorageProviderEntity setSyncRunId(@Nullable UUID syncRunId) {
        this.syncRunId = syncRunId;
        return this;
    }

    @Nullable
    public Instant getSyncStarted() {
        return syncStarted;
    }

    public StorageProviderEntity setSyncStarted(@Nullable Instant syncStarted) {
        this.syncStarted = syncStarted;
        return this;
    }

    public StorageProviderEntity setLastSync(@Nullable Instant lastSync) {
        this.lastSync = lastSync;
        return this;
    }

    @Nonnull
    public Instant getCreated() {
        return created;
    }

    public StorageProviderEntity setCreated(@Nonnull Instant created) {
        this.created = created;
        return this;
    }

    @Nonnull
    public Instant getUpdated() {
        return updated;
    }

    public StorageProviderEntity setUpdated(@Nonnull Instant updated) {
        this.updated = updated;
        return this;
    }

    @Nullable
    @Override
    public Long getLockVersion() {
        return lockVersion;
    }

    public StorageProviderEntity setLockVersion(@Nullable Long lockVersion) {
        this.lockVersion = lockVersion;
        return this;
    }

    // endregion
}
