package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile;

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

import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
class TextFileAttachmentWriter {
    private static final Logger logger = LoggerFactory.getLogger(TextFileAttachmentWriter.class);

    private final ProcessInstanceAttachmentSetService attachmentSets;
    private final ProcessInstanceAttachmentSetRepository attachmentSetRepository;
    private final ProcessInstanceAttachmentService attachments;
    private final StorageService storage;
    private final TransactionTemplate rollbackCleanup;

    TextFileAttachmentWriter(@Nonnull ProcessInstanceAttachmentSetService attachmentSets,
                             @Nonnull ProcessInstanceAttachmentSetRepository attachmentSetRepository,
                             @Nonnull ProcessInstanceAttachmentService attachments,
                             @Nonnull StorageService storage,
                             @Nonnull PlatformTransactionManager transactionManager) {
        this.attachmentSets = attachmentSets;
        this.attachmentSetRepository = attachmentSetRepository;
        this.attachments = attachments;
        this.storage = storage;
        rollbackCleanup = new TransactionTemplate(transactionManager);
        rollbackCleanup.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Nonnull
    FileUploadInputElementItem write(@Nonnull ProcessInstanceTaskEntity task,
                                    @Nonnull String dataKey,
                                    @Nonnull String setName,
                                    @Nonnull String fileName,
                                    @Nonnull byte[] bytes) throws ProcessNodeExecutionException {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new ProcessNodeExecutionExceptionBrokenImplementation("Die Datei konnte nicht in der Aufgabe gespeichert werden.");
        }

        var storageLimit = attachments.getMaxFileSizeInBytes();
        if (storageLimit > 0 && bytes.length > storageLimit) {
            throw new ProcessNodeExecutionExceptionIO("Die Datei %s überschreitet die zulässige Größe für Vorgangsanlagen.",
                    StringUtils.quote(fileName));
        }

        var attachment = ProcessInstanceAttachmentEntity.of(fileName, 1, task.getProcessInstanceId(), task.getId(), bytes);
        try {
            var set = attachmentSets.create(new ProcessInstanceAttachmentSetEntity()
                    .setProcessInstanceId(task.getProcessInstanceId())
                    .setProcessInstanceTaskId(task.getId())
                    .setDataKey(dataKey)
                    .setName(setName));
            attachment.setAttachmentSetId(set.getId());
            registerCleanup(task, set, attachment);

            var saved = attachments.create(attachment);
            return FileUploadMultipartInputService.buildAttachmentItem(saved, bytes.length);
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionIO(e, "Die Datei %s konnte nicht als Anlage gespeichert werden.",
                    StringUtils.quote(fileName));
        } finally {
            attachment.setFileBytes(null);
        }
    }

    private void registerCleanup(@Nonnull ProcessInstanceTaskEntity task,
                                 @Nonnull ProcessInstanceAttachmentSetEntity set,
                                 @Nonnull ProcessInstanceAttachmentEntity attachment) {
        var initialNodeData = task.getNodeData();
        var initialProcessData = task.getProcessData();
        var initialSummary = task.getExecutionSummaryMarkdown();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                if (task.getStatus() != ProcessTaskStatus.Failed) {
                    return;
                }

                // The worker still commits failed attempts. Undo outputs that may have been applied before the failure.
                task.setNodeData(initialNodeData)
                        .setProcessData(initialProcessData)
                        .setExecutionSummaryMarkdown(initialSummary);
                var setIds = List.of(set.getId());
                if (attachments.findAllUploadsOfTaskIncludingRemoved(task.getId(), setIds).isEmpty()) {
                    attachmentSetRepository.delete(set);
                    return;
                }
                attachments.updateRemovedUploadsOfTask(task.getId(), setIds, Set.of(), Map.of());
                attachments.deleteRemovedUploadsOfTask(task, null);
            }

            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK && attachment.getStoragePathFromRoot() != null) {
                    deleteRolledBackFile(attachment);
                }
            }
        });
    }

    private void deleteRolledBackFile(@Nonnull ProcessInstanceAttachmentEntity attachment) {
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
}
