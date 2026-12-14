package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles;

import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntity;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionBrokenImplementation;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
class MediaAttachmentSetWriter {
    private static final Logger logger = LoggerFactory.getLogger(MediaAttachmentSetWriter.class);

    private final ProcessInstanceAttachmentSetService attachmentSets;
    private final ProcessInstanceAttachmentSetRepository attachmentSetRepository;
    private final ProcessInstanceAttachmentService attachments;
    private final StorageService storage;
    private final TransactionTemplate rollbackCleanup;

    MediaAttachmentSetWriter(@Nonnull ProcessInstanceAttachmentSetService attachmentSets,
                             @Nonnull ProcessInstanceAttachmentSetRepository attachmentSetRepository,
                             @Nonnull ProcessInstanceAttachmentService attachments,
                             @Nonnull StorageService storage,
                             @Nonnull PlatformTransactionManager transactionManager) {
        this.attachmentSets = attachmentSets;
        this.attachmentSetRepository = attachmentSetRepository;
        this.attachments = attachments;
        this.storage = storage;
        this.rollbackCleanup = new TransactionTemplate(transactionManager);
        this.rollbackCleanup.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Nonnull
    List<FileUploadInputElementItem> write(@Nonnull ProcessInstanceTaskEntity task,
                                          @Nonnull String dataKey,
                                          @Nonnull String name,
                                          @Nonnull List<VStorageIndexItemWithAssetEntity> files) throws ProcessNodeExecutionException {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new ProcessNodeExecutionExceptionBrokenImplementation("Der Anlagensatz konnte nicht in der Aufgabe gespeichert werden.");
        }

        var attachmentLimit = attachments.getEffectiveMaxFileSizeInBytes();
        // Attachment content is stored as a byte array and the file reference uses an integer size.
        var sizeLimit = (int) (attachmentLimit > 0 ? Math.min(attachmentLimit, Integer.MAX_VALUE - 1L) : Integer.MAX_VALUE - 1L);
        for (var file : files) {
            requireWithinSizeLimit(file, file.getSizeInBytes(), sizeLimit);
        }

        ProcessInstanceAttachmentSetEntity set;
        try {
            set = attachmentSets.create(new ProcessInstanceAttachmentSetEntity()
                    .setName(name)
                    .setDataKey(dataKey)
                    .setProcessInstanceId(task.getProcessInstanceId())
                    .setProcessInstanceTaskId(task.getId()));
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionIO(e, "Der Anlagensatz konnte nicht angelegt werden.");
        }

        var attempted = new ArrayList<ProcessInstanceAttachmentEntity>();
        registerCleanup(task, set, attempted);

        var result = new ArrayList<FileUploadInputElementItem>();
        for (var file : files) {
            var bytes = read(file, sizeLimit);
            var attachment = ProcessInstanceAttachmentEntity.of(
                    file.getFilename(), result.size() + 1, set.getProcessInstanceId(), task.getId(), bytes
            ).setAttachmentSetId(set.getId());
            attempted.add(attachment);
            try {
                var saved = attachments.create(attachment);
                result.add(FileUploadMultipartInputService.buildAttachmentItem(saved, bytes.length));
            } catch (ResponseException e) {
                throw new ProcessNodeExecutionExceptionIO(e, "Die Datei %s konnte nicht als Anlage gespeichert werden.",
                        StringUtils.quote(file.getFilename()));
            } finally {
                attachment.setFileBytes(null);
            }
        }
        return result;
    }

    private void registerCleanup(@Nonnull ProcessInstanceTaskEntity task,
                                 @Nonnull ProcessInstanceAttachmentSetEntity set,
                                 @Nonnull List<ProcessInstanceAttachmentEntity> attempted) {
        var initialNodeData = task.getNodeData();
        var initialProcessData = task.getProcessData();
        var initialSummary = task.getExecutionSummaryMarkdown();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                if (task.getStatus() != ProcessTaskStatus.Failed) {
                    return;
                }

                // A failed task is still committed for the history. The result handler may have already applied its outputs.
                task.setNodeData(initialNodeData)
                        .setProcessData(initialProcessData)
                        .setExecutionSummaryMarkdown(initialSummary);
                var setIds = List.of(set.getId());
                if (attachments.findAllUploadsOfTaskIncludingRemoved(task.getId(), setIds).isEmpty()) {
                    attachmentSetRepository.delete(set);
                    return;
                }
                attachments.updateRemovedUploadsOfTask(task.getId(), setIds, Set.of(), Map.of());
                attachments.deleteRemovedAttachmentsOfFailedTask(task);
            }

            @Override
            public void afterCompletion(int status) {
                // A database rollback removes the attachment records. Files stored outside the database need cleanup.
                if (status == STATUS_ROLLED_BACK) {
                    attempted.forEach(MediaAttachmentSetWriter.this::deleteRolledBackFile);
                }
            }
        });
    }

    private void deleteRolledBackFile(@Nonnull ProcessInstanceAttachmentEntity attachment) {
        if (attachment.getStoragePathFromRoot() == null) {
            return;
        }
        try {
            rollbackCleanup.executeWithoutResult(status -> {
                try {
                    storage.deleteDocument(attachment.getStorageProviderId(), attachment.getStoragePathFromRoot());
                } catch (ResponseException e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (RuntimeException e) {
            logger.warn("Could not remove rolled back process attachment {}", attachment.getKey(), e);
        }
    }

    @Nonnull
    private byte[] read(@Nonnull VStorageIndexItemWithAssetEntity file, int sizeLimit) throws ProcessNodeExecutionExceptionIO {
        try (var stream = storage.getDocumentContent(file.getStorageProviderId(), file.getPathFromRoot())) {
            var bytes = stream.readNBytes(sizeLimit + 1);
            requireWithinSizeLimit(file, bytes.length, sizeLimit);
            return bytes;
        } catch (IOException | ResponseException e) {
            throw new ProcessNodeExecutionExceptionIO(e, "Die Datei %s konnte nicht gelesen werden.",
                    StringUtils.quote(file.getFilename()));
        }
    }

    private static void requireWithinSizeLimit(@Nonnull VStorageIndexItemWithAssetEntity file,
                                               long size, int sizeLimit) throws ProcessNodeExecutionExceptionIO {
        if (size > sizeLimit) {
            throw new ProcessNodeExecutionExceptionIO("Die Datei %s überschreitet die zulässige Größe für Vorgangsanlagen.",
                    StringUtils.quote(file.getFilename()));
        }
    }
}
