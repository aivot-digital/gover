package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.repositories.SystemConfigRepository;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.CreateEntityService;
import de.aivot.prosuna.backend.lib.services.DeleteEntityService;
import de.aivot.prosuna.backend.lib.services.ReadEntityService;
import de.aivot.prosuna.backend.process.configs.DefaultStorageProcessAttachmentsSystemConfigDefinition;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class ProcessInstanceAttachmentService implements ReadEntityService<ProcessInstanceAttachmentEntity, UUID>,
        CreateEntityService<ProcessInstanceAttachmentEntity>,
        DeleteEntityService<ProcessInstanceAttachmentEntity, UUID> {
    private static final Logger logger = LoggerFactory.getLogger(ProcessInstanceAttachmentService.class);
    private static final Duration DELETION_RETRY_DELAY = Duration.ofMinutes(5);
    /** An attempt decides about its attachments right after storing them, so this only applies if that never happens. */
    private static final Duration STAGED_LIFETIME = Duration.ofDays(1);

    private final ProcessInstanceAttachmentRepository processInstanceAttachmentRepository;
    @Nullable
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;
    private final StorageService storageService;
    private final SystemConfigRepository systemConfigRepository;
    private final ProcessInstanceRepository processInstanceRepository;
    @Nullable
    private final ProcessInstanceAttachmentSetRepository processInstanceAttachmentSetRepository;
    @Nullable
    private final TransactionTemplate fileDeletionTransaction;
    @Nullable
    private final TransactionTemplate insertTransaction;
    private final DataSize maxUploadFileSize;

    @Autowired
    public ProcessInstanceAttachmentService(ProcessInstanceAttachmentRepository processInstanceAttachmentRepository,
                                            StorageService storageService,
                                            SystemConfigRepository systemConfigRepository,
                                            ProcessInstanceRepository processInstanceRepository,
                                            @Nullable ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory,
                                            @Nullable ProcessInstanceAttachmentSetRepository processInstanceAttachmentSetRepository,
                                            @Nullable PlatformTransactionManager transactionManager,
                                            @Nonnull @Value("${spring.servlet.multipart.max-file-size}") DataSize maxUploadFileSize) {
        this.processInstanceAttachmentRepository = processInstanceAttachmentRepository;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
        this.storageService = storageService;
        this.systemConfigRepository = systemConfigRepository;
        this.processInstanceRepository = processInstanceRepository;
        this.processInstanceAttachmentSetRepository = processInstanceAttachmentSetRepository;
        this.maxUploadFileSize = maxUploadFileSize;
        if (transactionManager != null) {
            // Files are deleted after the commit, when data access would otherwise join the committed transaction.
            this.fileDeletionTransaction = new TransactionTemplate(transactionManager);
            this.fileDeletionTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.insertTransaction = new TransactionTemplate(transactionManager);
            // The status of the task is read after waiting for the instance lock, so it must show what its holder committed.
            this.insertTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        } else {
            this.fileDeletionTransaction = null;
            this.insertTransaction = null;
        }
    }

    protected ProcessInstanceAttachmentService(ProcessInstanceAttachmentRepository processInstanceAttachmentRepository,
                                               StorageService storageService,
                                               SystemConfigRepository systemConfigRepository,
                                               ProcessInstanceRepository processInstanceRepository) {
        this(processInstanceAttachmentRepository, storageService, systemConfigRepository, processInstanceRepository,
                null, null, null, DataSize.ofBytes(0));
    }

    /**
     * Rejects files above the size limit of the storage provider for attachments before anything is stored. Run it
     * before creating a process instance for uploaded files, so a rejected file does not leave a failed instance
     * behind. A missing storage provider is not rejected here, because {@link #create} reports it.
     */
    public void requireWithinMaxFileSize(@Nonnull Collection<MultipartFile> files) throws ResponseException {
        var largestFileSize = files.stream().mapToLong(MultipartFile::getSize).max();
        if (largestFileSize.isEmpty()) {
            return;
        }

        var defaultStorageProviderId = resolveDefaultStorageProviderId();
        if (defaultStorageProviderId != null) {
            storageService.requireWithinMaxFileSize(defaultStorageProviderId, largestFileSize.getAsLong());
        }
    }

    /**
     * The size limit of the storage provider for attachments for each file in bytes, or 0 if it sets none.
     */
    public long getMaxFileSizeInBytes() {
        var defaultStorageProviderId = resolveDefaultStorageProviderId();
        return defaultStorageProviderId != null ? storageService.getMaxFileSizeInBytes(defaultStorageProviderId) : 0L;
    }

    /**
     * The effective per-file limit for internal attachment copies. The multipart request limit applies to uploads.
     */
    public long getEffectiveMaxFileSizeInBytes() {
        var providerLimit = getMaxFileSizeInBytes();
        var systemLimit = maxUploadFileSize.toBytes();
        if (systemLimit <= 0) {
            return providerLimit;
        }
        if (providerLimit <= 0) {
            return systemLimit;
        }
        return Math.min(providerLimit, systemLimit);
    }

    @Nullable
    private Integer resolveDefaultStorageProviderId() {
        return systemConfigRepository
                .findById(DefaultStorageProcessAttachmentsSystemConfigDefinition.KEY)
                .map(SystemConfigEntity::getValue)
                .map(v -> {
                    try {
                        return Integer.parseInt(v);
                    } catch (NumberFormatException ex) {
                        return null;
                    }
                })
                .orElse(null);
    }

    /**
     * Stores the file and its attachment. Without a transaction, the file is deleted again if the attachment cannot be
     * stored. An element that runs outside the transaction stores attachments only for its attempt: they stay hidden
     * until {@link #publishAttachmentsOfAttempt}, and they are rejected once the task has ended.
     */
    @Nonnull
    @Override
    public ProcessInstanceAttachmentEntity create(@Nonnull ProcessInstanceAttachmentEntity entity) throws ResponseException {
        return store(null, entity);
    }

    /**
     * Like {@link #create(ProcessInstanceAttachmentEntity)}, but creates the attachment set together with the
     * attachment. Elements that run outside the transaction use this, so no empty set exists during the upload.
     */
    @Nonnull
    public ProcessInstanceAttachmentEntity create(@Nonnull ProcessInstanceAttachmentSetEntity attachmentSet,
                                                  @Nonnull ProcessInstanceAttachmentEntity entity) throws ResponseException {
        return store(attachmentSet, entity);
    }

    @Nonnull
    private ProcessInstanceAttachmentEntity store(@Nullable ProcessInstanceAttachmentSetEntity newSet,
                                                  @Nonnull ProcessInstanceAttachmentEntity entity) throws ResponseException {
        // Set the key to a new random UUID, to ensure that the client cannot specify the key and that it is always unique.
        entity.setKey(UUID.randomUUID());
        if (StringUtils.isNullOrEmpty(entity.getOriginalFileName())) {
            entity.setOriginalFileName(entity.getFileName());
        }

        // region Store the attachment in the default storage provider

        var defaultStorageProviderId = resolveDefaultStorageProviderId();
        if (defaultStorageProviderId == null) {
            throw ResponseException.internalServerError("Es wurde kein Standard-Speicheranbieter für Vorgangsanlagen konfiguriert.");
        }

        var processInstance = processInstanceRepository
                .findById(entity.getProcessInstanceId())
                .orElseThrow(() -> ResponseException
                        .badRequest(
                                "Der Vorgang mit der ID %s existiert nicht.",
                                entity.getProcessInstanceId()
                        )
                );

        var extension = StringUtils
                .extractExtensionFromFileName(entity.getFileName())
                .orElse("dat");

        // Storage paths are visible to everyone who may browse the storage provider. They must therefore never contain
        // secrets such as the access key of the process instance, which grants customers access to the instance.
        var processFolderPath = "/proc-" + processInstance.getProcessId();
        var instanceFolderPath = processFolderPath + "/" + processInstance.getId();

        // Providers such as WebDAV only create a folder inside an existing parent, so the path is created level by
        // level. Creating an existing folder returns it unchanged.
        storageService.createFolder(defaultStorageProviderId, processFolderPath);
        storageService.createFolder(defaultStorageProviderId, instanceFolderPath);
        var folder = storageService
                .createFolder(defaultStorageProviderId, instanceFolderPath + "/attachments");

        var filePath = folder.resolvePath(String.format(
                "%s.%s",
                entity.getKey(),
                extension
        ));

        // A provider can finish writing and then fail when retrieving metadata. Rollback cleanup
        // needs the UUID-based target even if storeDocument never returns the effective path.
        entity.setStorageProviderId(defaultStorageProviderId);
        entity.setStoragePathFromRoot(filePath);
        // endregion

        StorageDocument doc;
        ProcessInstanceAttachmentEntity savedEntity;
        try {
            doc = storageService
                    .storeDocument(defaultStorageProviderId,
                            filePath,
                            entity.getFileBytes(),
                            StorageItemMetadata.empty()); // TODO: Think of and specify metadata
            entity.setStoragePathFromRoot(doc.getPathFromRoot());
            savedEntity = insert(newSet, entity);
        } catch (ResponseException | RuntimeException exception) {
            deleteUnreferencedFile(entity);
            throw exception;
        }
        // JPA merge may return a different instance and does not copy transient metadata.
        savedEntity.setSizeInBytes(doc.getSizeInBytes());
        logAttachmentCreationEvent(savedEntity);
        return savedEntity;
    }

    /**
     * Deletes the file of an attachment again if the current transaction rolls back, because external storage does not
     * participate in it. Call this before {@link #create}, which can also fail after it stored the file.
     */
    public void deleteFileAfterRollback(@Nonnull ProcessInstanceAttachmentEntity attachment) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK || attachment.getStoragePathFromRoot() == null) {
                    return;
                }
                try {
                    Objects.requireNonNull(fileDeletionTransaction).executeWithoutResult(transaction -> {
                        try {
                            storageService.deleteDocument(attachment.getStorageProviderId(), attachment.getStoragePathFromRoot());
                        } catch (ResponseException e) {
                            throw new IllegalStateException(e);
                        }
                    });
                } catch (RuntimeException e) {
                    logger.warn("Failed to delete the file of the rolled back attachment {}.", attachment.getKey(), e);
                }
            }
        });
    }

    @Nonnull
    private ProcessInstanceAttachmentEntity insert(@Nullable ProcessInstanceAttachmentSetEntity newSet,
                                                   @Nonnull ProcessInstanceAttachmentEntity entity) throws ResponseException {
        // The caller of a transaction has already checked the task, and a rollback removes the attachment again.
        if (insertTransaction == null || TransactionSynchronizationManager.isActualTransactionActive()) {
            return insertRows(newSet, entity);
        }
        var saved = ScriptChangeGuard.save(() -> insertTransaction.execute(status -> {
            if (entity.getProcessInstanceTaskId() != null) {
                // The lock keeps staff from ending the task between this check and the commit.
                var taskStatus = processInstanceRepository.lockAccessById(entity.getProcessInstanceId())
                        .flatMap(ignored -> processInstanceAttachmentRepository.findTaskStatus(entity.getProcessInstanceTaskId()))
                        .orElse(null);
                if (taskStatus == null || taskStatus.isTerminal()) {
                    return null;
                }
                if (taskStatus == ProcessTaskStatus.Executing) {
                    var now = Instant.now();
                    entity.setRemovedAt(now).setDeletionDueAt(now.plus(STAGED_LIFETIME));
                }
            }
            return insertRows(newSet, entity);
        }));
        if (saved == null) {
            throw ResponseException.conflict("Die Aufgabe wurde beendet, bevor die Datei als Anlage gespeichert war.");
        }
        return saved;
    }

    @Nonnull
    private ProcessInstanceAttachmentEntity insertRows(@Nullable ProcessInstanceAttachmentSetEntity newSet,
                                                       @Nonnull ProcessInstanceAttachmentEntity entity) {
        if (newSet != null) {
            newSet.setId(null);
            entity.setAttachmentSetId(Objects.requireNonNull(processInstanceAttachmentSetRepository).save(newSet).getId());
        }
        return processInstanceAttachmentRepository.save(entity);
    }

    /**
     * Without an attachment, nothing refers to the file anymore and no later cleanup would find it. Within a
     * transaction, only its owner knows whether the attachment remains.
     */
    private void deleteUnreferencedFile(@Nonnull ProcessInstanceAttachmentEntity attachment) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        try {
            // The attachment can exist although storing it failed, if only the acknowledgement of the commit was lost.
            if (!processInstanceAttachmentRepository.existsById(attachment.getKey())) {
                // The task can have ended, which must not keep the file.
                ExternalRequestGuard.withoutGate(() -> {
                    try {
                        storageService.deleteDocument(attachment.getStorageProviderId(), attachment.getStoragePathFromRoot());
                    } catch (ResponseException exception) {
                        throw new IllegalStateException(exception);
                    }
                });
            }
        } catch (RuntimeException exception) {
            logger.warn("Failed to delete the file of the attachment {} that was not stored.", attachment.getKey(), exception);
        }
    }

    private void logAttachmentCreationEvent(@Nonnull ProcessInstanceAttachmentEntity attachment) {
        if (processNodeExecutionLoggerFactory == null) {
            return;
        }

        var details = new LinkedHashMap<String, Object>();
        details.put("attachmentKey", attachment.getKey());
        details.put("fileName", attachment.getFileName());
        details.put("originalFileName", attachment.getOriginalFileName());
        details.put("group", attachment.getGroup());
        details.put("position", attachment.getPosition());
        details.put("attachmentSetId", attachment.getAttachmentSetId());
        details.put("processInstanceId", attachment.getProcessInstanceId());
        details.put("processInstanceTaskId", attachment.getProcessInstanceTaskId());
        details.put("storageProviderId", attachment.getStorageProviderId());
        details.put("storagePathFromRoot", attachment.getStoragePathFromRoot());
        details.put("uploadedByUserId", attachment.getUploadedByUserId());

        processNodeExecutionLoggerFactory
                .create(attachment.getProcessInstanceId(), attachment.getProcessInstanceTaskId(), attachment.getUploadedByUserId(), null)
                .saveEvent(
                    ProcessNodeExecutionLogLevel.Info,
                    attachment.getUploadedByUserId() == null,
                    true,
                    false,
                    "Anlage erstellt",
                    String.format("Die Anlage %s wurde erstellt.", StringUtils.quote(attachment.getFileName())),
                    details,
                    Instant.now(),
                    null,
                    null,
                    null
                );
    }

    @Nullable
    @Override
    public Page<ProcessInstanceAttachmentEntity> performList(@Nonnull Pageable pageable,
                                                             @Nullable Specification<ProcessInstanceAttachmentEntity> specification,
                                                             @Nullable Filter<ProcessInstanceAttachmentEntity> filter) throws ResponseException {
        var page = processInstanceAttachmentRepository.findAll(specification, pageable);
        populateFileSizes(page.getContent());
        return page;
    }

    @Nonnull
    @Override
    public Optional<ProcessInstanceAttachmentEntity> retrieve(@Nonnull UUID key) throws ResponseException {
        var attachment = processInstanceAttachmentRepository.findById(key);
        attachment.ifPresent(entity -> populateFileSizes(List.of(entity)));
        return attachment;
    }

    @Nonnull
    @Override
    public Optional<ProcessInstanceAttachmentEntity> retrieve(@Nonnull Specification<ProcessInstanceAttachmentEntity> specification) throws ResponseException {
        var attachment = processInstanceAttachmentRepository.findOne(specification);
        attachment.ifPresent(entity -> populateFileSizes(List.of(entity)));
        return attachment;
    }

    @Nonnull
    public List<ProcessInstanceAttachmentEntity> findAllByProcessInstanceIdAndFileName(@Nonnull Long processInstanceId,
                                                                                         @Nonnull String fileName) {
        var attachments = processInstanceAttachmentRepository
                .findAllByProcessInstanceIdAndFileName(processInstanceId, fileName);
        populateFileSizes(attachments);
        return attachments;
    }

    @Nonnull
    public List<ProcessInstanceAttachmentEntity> findAllByAttachmentSetId(@Nonnull Integer attachmentSetId) {
        var attachments = processInstanceAttachmentRepository
                .findAllByAttachmentSetIdAndRemovedAtIsNullOrderByPositionAscKeyAsc(attachmentSetId);
        populateFileSizes(attachments);
        return attachments;
    }

    private void populateFileSizes(@Nonnull List<ProcessInstanceAttachmentEntity> attachments) {
        if (attachments.isEmpty()) {
            return;
        }

        // Resolve metadata in one database query instead of contacting the storage provider for every file.
        var sizes = new HashMap<UUID, Long>();
        processInstanceAttachmentRepository.findSizesByKeys(attachments.stream()
                        .map(ProcessInstanceAttachmentEntity::getKey)
                        .toList())
                .forEach(item -> sizes.put(item.getKey(), item.getSizeInBytes()));
        attachments.forEach(attachment -> attachment.setSizeInBytes(sizes.get(attachment.getKey())));
    }

    /** Includes removed attachments because their upload fields can still restore them. */
    public boolean hasAttachmentsOfTask(@Nonnull Long taskId) {
        return processInstanceAttachmentRepository.existsByProcessInstanceTaskId(taskId);
    }

    public boolean hasAvailableAttachmentsOfTask(@Nonnull Long taskId) {
        return processInstanceAttachmentRepository.existsByProcessInstanceTaskIdAndRemovedAtIsNull(taskId);
    }

    /**
     * Returns the attachments that a task uploaded into the given attachment sets and that are not flagged as removed.
     */
    @Nonnull
    public List<ProcessInstanceAttachmentEntity> findAllUploadsOfTask(@Nonnull Long processInstanceTaskId,
                                                                      @Nonnull Collection<Integer> attachmentSetIds) {
        return findAllUploadsOfTaskIncludingRemoved(processInstanceTaskId, attachmentSetIds)
                .stream()
                .filter(attachment -> attachment.getRemovedAt() == null)
                .toList();
    }

    /**
     * Returns the attachments that a task uploaded into the given attachment sets, including those flagged as removed.
     */
    @Nonnull
    public List<ProcessInstanceAttachmentEntity> findAllUploadsOfTaskIncludingRemoved(@Nonnull Long processInstanceTaskId,
                                                                                      @Nonnull Collection<Integer> attachmentSetIds) {
        if (attachmentSetIds.isEmpty()) {
            return List.of();
        }

        return processInstanceAttachmentRepository
                .findAllByProcessInstanceTaskIdAndAttachmentSetIdIn(processInstanceTaskId, attachmentSetIds);
    }

    /**
     * Flags the attachments that a task uploaded into the given attachment sets once its upload fields no longer
     * reference them, and clears the flag when they reference them again. Referenced attachments take the position of
     * their item, so the order of a set follows the upload fields. The flagged attachments are deleted when the task
     * ends, see {@link #deleteRemovedUploadsOfTask}, unless they are retained.
     *
     * @param attachmentPositions the positions of referenced attachments; attachments without one keep theirs
     */
    public void updateRemovedUploadsOfTask(@Nonnull Long processInstanceTaskId,
                                           @Nonnull Collection<Integer> attachmentSetIds,
                                           @Nonnull Set<UUID> referencedAttachmentKeys,
                                           @Nonnull Map<UUID, Integer> attachmentPositions) {
        if (attachmentSetIds.isEmpty()) {
            return;
        }

        var now = Instant.now();
        var attachments = processInstanceAttachmentRepository
                .findAllByProcessInstanceTaskIdAndAttachmentSetIdIn(processInstanceTaskId, attachmentSetIds);
        for (var attachment : attachments) {
            // A restarted task may run again, but the attachments due for deletion stay deleted.
            if (attachment.getDeletionDueAt() != null) {
                continue;
            }

            var removedAt = referencedAttachmentKeys.contains(attachment.getKey())
                    ? null
                    : Objects.requireNonNullElse(attachment.getRemovedAt(), now);
            var position = attachmentPositions.getOrDefault(attachment.getKey(), attachment.getPosition());

            if (!Objects.equals(removedAt, attachment.getRemovedAt()) || !position.equals(attachment.getPosition())) {
                processInstanceAttachmentRepository.save(attachment.setRemovedAt(removedAt).setPosition(position));
            }
        }
    }

    /**
     * Retains attachments of an instance, so that they stay available after an upload field removed them.
     */
    public void retain(@Nonnull Long processInstanceId, @Nonnull Collection<UUID> attachmentKeys) {
        findAllNotDue(processInstanceId, attachmentKeys)
                .filter(attachment -> !attachment.getRetained())
                .forEach(attachment -> processInstanceAttachmentRepository.save(attachment.setRetained(true)));
    }

    /**
     * Flags attachments of an instance as removed but retains them, no matter which task uploaded them. Later steps no
     * longer find them, while staff can still look them up.
     */
    public void replace(@Nonnull Long processInstanceId, @Nonnull Collection<UUID> attachmentKeys) {
        var now = Instant.now();
        findAllNotDue(processInstanceId, attachmentKeys)
                .forEach(attachment -> processInstanceAttachmentRepository.save(attachment
                        .setRetained(true)
                        .setRemovedAt(Objects.requireNonNullElse(attachment.getRemovedAt(), now))));
    }

    /**
     * Adapts the uploads of a task to what the task finally wrote.
     *
     * @param removedKeys      the attachments that nothing references anymore, which are flagged like in
     *                         {@link #updateRemovedUploadsOfTask}. Attachments of other tasks stay unchanged.
     * @param attachmentSetIds the attachment sets for the attachments that belong to another one now. Sets that no
     *                         attachment is left in are deleted.
     */
    public void settleUploadsOfTask(@Nonnull Long processInstanceId,
                                    @Nonnull Long processInstanceTaskId,
                                    @Nonnull Collection<UUID> removedKeys,
                                    @Nonnull Map<UUID, Integer> attachmentSetIds) {
        var now = Instant.now();
        findAllNotDue(processInstanceId, removedKeys)
                .filter(attachment -> processInstanceTaskId.equals(attachment.getProcessInstanceTaskId()) && attachment.getRemovedAt() == null)
                .forEach(attachment -> processInstanceAttachmentRepository.save(attachment.setRemovedAt(now)));

        var earlierSetIds = new HashSet<Integer>();
        findAllNotDue(processInstanceId, attachmentSetIds.keySet())
                .filter(attachment -> processInstanceTaskId.equals(attachment.getProcessInstanceTaskId()))
                .forEach(attachment -> {
                    earlierSetIds.add(attachment.getAttachmentSetId());
                    processInstanceAttachmentRepository.save(attachment.setAttachmentSetId(attachmentSetIds.get(attachment.getKey())));
                });
        if (!earlierSetIds.isEmpty()) {
            processInstanceAttachmentRepository.flush();
            earlierSetIds.stream()
                    .filter(id -> !processInstanceAttachmentRepository.existsByAttachmentSetId(id))
                    .forEach(id -> Objects.requireNonNull(processInstanceAttachmentSetRepository).deleteById(id));
        }
    }

    /** Returns the groups of those given attachments of an instance that belong to one. */
    @Nonnull
    public Map<UUID, String> findGroups(@Nonnull Long processInstanceId, @Nonnull Collection<UUID> attachmentKeys) {
        return findAllNotDue(processInstanceId, attachmentKeys)
                .filter(attachment -> attachment.getGroup() != null)
                .collect(Collectors.toMap(ProcessInstanceAttachmentEntity::getKey, ProcessInstanceAttachmentEntity::getGroup));
    }

    @Nonnull
    private Stream<ProcessInstanceAttachmentEntity> findAllNotDue(@Nonnull Long processInstanceId,
                                                                  @Nonnull Collection<UUID> attachmentKeys) {
        return processInstanceAttachmentRepository
                .findAllById(attachmentKeys)
                .stream()
                .filter(attachment -> processInstanceId.equals(attachment.getProcessInstanceId())
                        && attachment.getDeletionDueAt() == null);
    }

    /**
     * Deletes the attachments that the upload fields of a task no longer referenced when it ended, and the attachment
     * sets that no attachment is left in. Retained attachments and attachments of other tasks are never deleted, so
     * documents that were submitted before stay in the instance.
     * <p>
     * The attachments are only marked as due for deletion in the current transaction, so a rollback keeps them. Their
     * rows and files are deleted after the commit, and {@link #retryOverdueAttachmentDeletions} retries deletions that
     * failed or never ran, e.g. because the storage provider was unavailable or the application stopped.
     *
     * @param userId the user who ended the task, or {@code null} if the system ended it
     */
    public void deleteRemovedUploadsOfTask(@Nonnull ProcessInstanceTaskEntity task,
                                           @Nullable String userId) {
        scheduleRemovedAttachmentDeletion(task, userId,
                "Anhang gelöscht",
                "Der Anhang %s wurde gelöscht, weil er vor dem Ende der Aufgabe aus dem Anlagen-Feld entfernt wurde.");
    }

    /**
     * Schedules deletion of attachments marked as removed during cleanup of a failed task.
     */
    public void deleteRemovedAttachmentsOfFailedTask(@Nonnull ProcessInstanceTaskEntity task) {
        scheduleRemovedAttachmentDeletion(task, null,
                "Anlage zur Löschung vorgemerkt",
                "Die Anlage %s wurde zur Löschung vorgemerkt, weil die Aufgabe fehlgeschlagen ist.");
    }

    /**
     * Shows the attachments that an attempt of an element outside the transaction has stored. Call this in the
     * transaction that accepts its result, so both become visible together.
     */
    public void publishAttachmentsOfAttempt(@Nonnull ProcessInstanceTaskEntity task) {
        findStagedAttachments(task).forEach(attachment ->
                processInstanceAttachmentRepository.save(attachment.setRemovedAt(null).setDeletionDueAt(null)));
    }

    /** Only staged attachments are due in the future; uploads that were removed are due at once. */
    @Nonnull
    private List<ProcessInstanceAttachmentEntity> findStagedAttachments(@Nonnull ProcessInstanceTaskEntity task) {
        return processInstanceAttachmentRepository
                .findAllByProcessInstanceTaskIdAndDeletionDueAtAfter(task.getId(), Instant.now());
    }

    /**
     * Deletes everything that an attempt of an element outside the transaction has stored, once its result is not used.
     * Every attempt has its own task, so its attachments are known by the task ID. Call this in the transaction that
     * ends the task or discards the result. The attachments were never visible to a restart or a later element; their
     * files are deleted after the commit like in {@link #deleteRemovedUploadsOfTask}.
     */
    public void deleteAttachmentsOfAttempt(@Nonnull ProcessInstanceTaskEntity task) {
        var now = Instant.now();
        findStagedAttachments(task)
                .forEach(attachment -> processInstanceAttachmentRepository.save(attachment.setDeletionDueAt(null)));
        // Published in this transaction, before accepting the result failed.
        processInstanceAttachmentRepository
                .findAllByProcessInstanceTaskIdAndRemovedAtIsNull(task.getId())
                .forEach(attachment -> processInstanceAttachmentRepository.save(attachment.setRemovedAt(now)));
        scheduleRemovedAttachmentDeletion(task, null,
                "Anlage zur Löschung vorgemerkt",
                "Die Anlage %s wurde zur Löschung vorgemerkt, weil das Ergebnis der Aufgabe nicht übernommen wurde.");

        // The other sets are deleted together with their last attachment.
        var attachmentSetRepository = Objects.requireNonNull(processInstanceAttachmentSetRepository);
        attachmentSetRepository
                .findAllByProcessInstanceIdAndProcessInstanceTaskId(task.getProcessInstanceId(), task.getId())
                .stream()
                .filter(set -> !processInstanceAttachmentRepository.existsByAttachmentSetId(set.getId()))
                .forEach(attachmentSetRepository::delete);
    }

    private void scheduleRemovedAttachmentDeletion(@Nonnull ProcessInstanceTaskEntity task,
                                                   @Nullable String userId,
                                                   @Nonnull String eventTitle,
                                                   @Nonnull String eventMessageTemplate) {
        var removedAttachments = processInstanceAttachmentRepository
                .findAllByProcessInstanceTaskIdAndRemovedAtIsNotNullAndRetainedIsFalseAndDeletionDueAtIsNull(task.getId());
        if (removedAttachments.isEmpty()) {
            return;
        }

        var now = Instant.now();
        for (var attachment : removedAttachments) {
            processInstanceAttachmentRepository.save(attachment.setDeletionDueAt(now));
            logAttachmentDeletionEvent(attachment, userId, eventTitle, eventMessageTemplate);
        }

        var keys = removedAttachments
                .stream()
                .map(ProcessInstanceAttachmentEntity::getKey)
                .toList();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    keys.forEach(ProcessInstanceAttachmentService.this::deleteDueAttachment);
                }
            });
        } else {
            keys.forEach(this::deleteDueAttachment);
        }
    }

    /**
     * Retries the deletion of due attachments whose deletion failed or never ran after the commit.
     */
    @Scheduled(fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
    public void retryOverdueAttachmentDeletions() {
        // Recently due attachments are still being deleted after their commit.
        processInstanceAttachmentRepository
                .findTop100ByDeletionDueAtLessThanOrderByDeletionDueAtAsc(Instant.now().minus(DELETION_RETRY_DELAY))
                .forEach(attachment -> deleteDueAttachment(attachment.getKey()));
    }

    /**
     * Deletes a due attachment, its file and its attachment set once it is empty in a new transaction. If the file
     * cannot be deleted, the transaction rolls back and the attachment stays due for the next retry.
     */
    private void deleteDueAttachment(@Nonnull UUID attachmentKey) {
        try {
            Objects.requireNonNull(fileDeletionTransaction).executeWithoutResult(status -> {
                // Absent if the instance or another run deleted it in the meantime.
                var attachment = processInstanceAttachmentRepository
                        .findByKeyAndDeletionDueAtIsNotNull(attachmentKey)
                        .orElse(null);
                if (attachment == null) {
                    return;
                }

                // The storage index still has a foreign key from this row; flush its deletion first.
                processInstanceAttachmentRepository.delete(attachment);
                processInstanceAttachmentRepository.flush();

                try {
                    storageService.deleteDocument(attachment.getStorageProviderId(), attachment.getStoragePathFromRoot());
                } catch (ResponseException e) {
                    throw new IllegalStateException(e);
                }

                var attachmentSetId = attachment.getAttachmentSetId();
                if (!processInstanceAttachmentRepository.existsByAttachmentSetId(attachmentSetId)) {
                    Objects.requireNonNull(processInstanceAttachmentSetRepository).deleteById(attachmentSetId);
                }
            });
        } catch (RuntimeException e) {
            logger.warn("Failed to delete the removed attachment {}. The deletion is retried later.", attachmentKey, e);
        }
    }

    private void logAttachmentDeletionEvent(@Nonnull ProcessInstanceAttachmentEntity attachment,
                                            @Nullable String userId,
                                            @Nonnull String eventTitle,
                                            @Nonnull String eventMessageTemplate) {
        if (processNodeExecutionLoggerFactory == null) {
            return;
        }

        var details = new LinkedHashMap<String, Object>();
        details.put("attachmentKey", attachment.getKey());
        details.put("fileName", attachment.getFileName());
        details.put("originalFileName", attachment.getOriginalFileName());
        details.put("attachmentSetId", attachment.getAttachmentSetId());
        details.put("processInstanceId", attachment.getProcessInstanceId());
        details.put("processInstanceTaskId", attachment.getProcessInstanceTaskId());
        details.put("removedAt", String.valueOf(attachment.getRemovedAt()));

        processNodeExecutionLoggerFactory
                .create(attachment.getProcessInstanceId(), attachment.getProcessInstanceTaskId(), userId, null)
                .saveEvent(
                        ProcessNodeExecutionLogLevel.Info,
                        userId == null,
                        true,
                        true,
                        eventTitle,
                        eventMessageTemplate.formatted(StringUtils.quote(attachment.getFileName())),
                        details,
                        Instant.now(),
                        null,
                        null,
                        null
                );
    }

    @Override
    public boolean exists(@Nonnull UUID key) {
        return processInstanceAttachmentRepository.existsById(key);
    }

    @Override
    public boolean exists(@Nonnull Specification<ProcessInstanceAttachmentEntity> specification) {
        return processInstanceAttachmentRepository.exists(specification);
    }

    @Override
    public void performDelete(@Nonnull ProcessInstanceAttachmentEntity entity) throws ResponseException {
        // The storage index still has a foreign key from this row; flush its deletion first.
        processInstanceAttachmentRepository.delete(entity);
        processInstanceAttachmentRepository.flush();

        // Delete the attachment from the storage provider
        storageService
                .deleteDocument(entity.getStorageProviderId(), entity.getStoragePathFromRoot());
    }
}
