package de.aivot.prosuna.backend.process.entities;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.storage.models.StoredFile;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "process_instance_attachments")
@EntityListeners(ProcessInstanceStaffEventListener.class)
public class ProcessInstanceAttachmentEntity {
    public static final int MAX_FILE_NAME_LENGTH = 255;

    @Id
    @Nonnull
    @Column(name = "key")
    private UUID key;

    @Nonnull
    @NotNull(message = "Der Dateiname darf nicht null sein.")
    @NotBlank(message = "Der Dateiname darf nicht leer sein.")
    @Size(max = MAX_FILE_NAME_LENGTH, message = "Der Dateiname darf maximal {max} Zeichen lang sein.")
    private String fileName;

    @Nonnull
    @NotNull(message = "Der ursprüngliche Dateiname darf nicht null sein.")
    @NotBlank(message = "Der ursprüngliche Dateiname darf nicht leer sein.")
    @Size(max = MAX_FILE_NAME_LENGTH, message = "Der ursprüngliche Dateiname darf maximal {max} Zeichen lang sein.")
    private String originalFileName;

    // Read from the storage index so existing attachments also expose their current size without duplicating it.
    @Transient
    @Nullable
    private Long sizeInBytes;

    @Nullable
    @Column(name = "\"group\"")
    private String group;

    @Nonnull
    @NotNull(message = "Die Position der Anlage darf nicht null sein.")
    @Min(value = 1, message = "Die Position der Anlage muss größer oder gleich 1 sein.")
    private Integer position;

    @Nonnull
    @NotNull(message = "Die ID des Anlagensatzes darf nicht null sein.")
    private Integer attachmentSetId;

    @Nonnull
    @NotNull(message = "Die ID des Vorgangs darf nicht null sein.")
    private Long processInstanceId;

    @Nullable
    private Long processInstanceTaskId;

    @Nonnull
    @NotNull(message = "Die ID des Speicherindex-Items darf nicht null sein.")
    private Integer storageProviderId;

    @Nonnull
    @NotNull(message = "Der Pfad des Speicherindex-Items darf nicht null sein.")
    @NotBlank(message = "Der Pfad des Speicherindex-Items darf nicht leer sein.")
    private String storagePathFromRoot;

    @Nullable
    private String uploadedByUserId;

    /**
     * When the upload field of a task view stopped referencing this attachment. Flagged attachments are hidden from
     * lists, process data and steps, and they are due for deletion when their task ends. An element that runs outside
     * a transaction stores its attachments flagged and due in the future; accepting its result clears both fields.
     */
    @Nullable
    private Instant removedAt;

    /**
     * When the task of this flagged attachment ended. The row is kept until its file is deleted from storage, so a
     * failed deletion can be retried; a due attachment is never restored. A time in the future marks an attachment
     * whose attempt has not ended yet, so it is deleted even if nothing ever decides about it. In both cases the
     * attachment cannot be read by its key either.
     */
    @Nullable
    private Instant deletionDueAt;

    /**
     * Ignore this field in database mapping and JSON serialization. This is only used when creating the file and saving it to the database.
     */
    @Transient
    @JsonIgnore
    private byte[] fileBytes;

    /**
     * Where the file of this new attachment is or may be stored. It is set before the upload, so the file can be deleted
     * there if the attachment is not saved in the end, even if the storage provider was changed meanwhile.
     */
    @Transient
    @JsonIgnore
    @Nullable
    private StoredFile storedFile;

    // region Constructors

    // Empty constructor is required by JPA
    public ProcessInstanceAttachmentEntity() {
    }

    // Full constructor for easier creation of the entity
    public ProcessInstanceAttachmentEntity(@Nonnull UUID key,
                                           @Nonnull String fileName,
                                           @Nonnull String originalFileName,
                                           @Nullable String group,
                                           @Nonnull Integer position,
                                           @Nonnull Integer attachmentSetId,
                                           @Nonnull Long processInstanceId,
                                           @Nullable Long processInstanceTaskId,
                                           @Nonnull Integer storageProviderId,
                                           @Nonnull String storagePathFromRoot,
                                           @Nullable String uploadedByUserId,
                                           byte[] fileBytes) {
        this.key = key;
        this.fileName = fileName;
        this.originalFileName = originalFileName;
        this.group = group;
        this.position = position;
        this.attachmentSetId = attachmentSetId;
        this.processInstanceId = processInstanceId;
        this.processInstanceTaskId = processInstanceTaskId;
        this.storageProviderId = storageProviderId;
        this.storagePathFromRoot = storagePathFromRoot;
        this.uploadedByUserId = uploadedByUserId;
        this.fileBytes = fileBytes;
    }

    public static ProcessInstanceAttachmentEntity of(
            @Nonnull String fileName,
            @Nonnull Integer position,
            @Nonnull Long processInstanceId,
            @Nullable Long processInstanceTaskId,
            @Nonnull byte[] fileBytes
    ) {
        return of(fileName, fileName, null, position, processInstanceId, processInstanceTaskId, fileBytes);
    }

    public static ProcessInstanceAttachmentEntity of(
            @Nonnull String fileName,
            @Nonnull String originalFileName,
            @Nonnull Integer position,
            @Nonnull Long processInstanceId,
            @Nullable Long processInstanceTaskId,
            @Nonnull byte[] fileBytes
    ) {
        return of(fileName, originalFileName, null, position, processInstanceId, processInstanceTaskId, fileBytes);
    }

    public static ProcessInstanceAttachmentEntity of(
            @Nonnull String fileName,
            @Nonnull String originalFileName,
            @Nullable String group,
            @Nonnull Integer position,
            @Nonnull Long processInstanceId,
            @Nullable Long processInstanceTaskId,
            @Nonnull byte[] fileBytes
    ) {
        return new ProcessInstanceAttachmentEntity(
                null,
                fileName,
                originalFileName,
                group,
                position,
                null,
                processInstanceId,
                processInstanceTaskId,
                null,
                null,
                null,
                fileBytes
        );
    }

    // endregion

    // region Getters and Setters

    @Nonnull
    public UUID getKey() {
        return key;
    }

    public ProcessInstanceAttachmentEntity setKey(@Nonnull UUID key) {
        this.key = key;
        return this;
    }

    @Nonnull
    public String getFileName() {
        return fileName;
    }

    public ProcessInstanceAttachmentEntity setFileName(@Nonnull String fileName) {
        this.fileName = fileName;
        return this;
    }

    @Nonnull
    public String getOriginalFileName() {
        return originalFileName;
    }

    public ProcessInstanceAttachmentEntity setOriginalFileName(@Nonnull String originalFileName) {
        this.originalFileName = originalFileName;
        return this;
    }

    @Nullable
    public Long getSizeInBytes() {
        return sizeInBytes;
    }

    public ProcessInstanceAttachmentEntity setSizeInBytes(@Nullable Long sizeInBytes) {
        this.sizeInBytes = sizeInBytes;
        return this;
    }

    @Nullable
    public String getGroup() {
        return group;
    }

    public ProcessInstanceAttachmentEntity setGroup(@Nullable String group) {
        this.group = group;
        return this;
    }

    @Nonnull
    public Integer getPosition() {
        return position;
    }

    public ProcessInstanceAttachmentEntity setPosition(@Nonnull Integer position) {
        this.position = position;
        return this;
    }

    @Nonnull
    public Integer getAttachmentSetId() {
        return attachmentSetId;
    }

    public ProcessInstanceAttachmentEntity setAttachmentSetId(@Nonnull Integer attachmentSetId) {
        this.attachmentSetId = attachmentSetId;
        return this;
    }

    @Nonnull
    public Long getProcessInstanceId() {
        return processInstanceId;
    }

    public ProcessInstanceAttachmentEntity setProcessInstanceId(@Nonnull Long processInstanceId) {
        this.processInstanceId = processInstanceId;
        return this;
    }

    @Nullable
    public Long getProcessInstanceTaskId() {
        return processInstanceTaskId;
    }

    public ProcessInstanceAttachmentEntity setProcessInstanceTaskId(@Nullable Long processInstanceTaskId) {
        this.processInstanceTaskId = processInstanceTaskId;
        return this;
    }

    @Nonnull
    public Integer getStorageProviderId() {
        return storageProviderId;
    }

    public ProcessInstanceAttachmentEntity setStorageProviderId(@Nonnull Integer storageProviderId) {
        this.storageProviderId = storageProviderId;
        return this;
    }

    @Nonnull
    public String getStoragePathFromRoot() {
        return storagePathFromRoot;
    }

    public ProcessInstanceAttachmentEntity setStoragePathFromRoot(@Nonnull String storagePathFromRoot) {
        this.storagePathFromRoot = storagePathFromRoot;
        return this;
    }

    @Nullable
    public String getUploadedByUserId() {
        return uploadedByUserId;
    }

    public ProcessInstanceAttachmentEntity setUploadedByUserId(@Nullable String uploadedByUserId) {
        this.uploadedByUserId = uploadedByUserId;
        return this;
    }

    @Nullable
    public Instant getRemovedAt() {
        return removedAt;
    }

    public ProcessInstanceAttachmentEntity setRemovedAt(@Nullable Instant removedAt) {
        this.removedAt = removedAt;
        return this;
    }

    @Nullable
    public Instant getDeletionDueAt() {
        return deletionDueAt;
    }

    public ProcessInstanceAttachmentEntity setDeletionDueAt(@Nullable Instant deletionDueAt) {
        this.deletionDueAt = deletionDueAt;
        return this;
    }

    public byte[] getFileBytes() {
        return fileBytes;
    }

    public ProcessInstanceAttachmentEntity setFileBytes(byte[] fileBytes) {
        this.fileBytes = fileBytes;
        return this;
    }

    @Nullable
    public StoredFile getStoredFile() {
        return storedFile;
    }

    public ProcessInstanceAttachmentEntity setStoredFile(@Nullable StoredFile storedFile) {
        this.storedFile = storedFile;
        return this;
    }

    // endregion
}
