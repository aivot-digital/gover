package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.storage.services.StorageService;
import jakarta.annotation.Nonnull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;

@Service
public class ProcessInterventionAttachmentService {
    private static final Logger logger = LoggerFactory.getLogger(ProcessInterventionAttachmentService.class);
    private final FileUploadMultipartInputService uploads;
    private final ProcessInstanceAttachmentSetService sets;
    private final ProcessInstanceAttachmentService attachments;
    private final StorageService storage;
    private final TransactionTemplate cleanup;

    public ProcessInterventionAttachmentService(@Nonnull FileUploadMultipartInputService uploads,
                                                 @Nonnull ProcessInstanceAttachmentSetService sets,
                                                 @Nonnull ProcessInstanceAttachmentService attachments,
                                                 @Nonnull StorageService storage,
                                                 @Nonnull PlatformTransactionManager transactions) {
        this.uploads = uploads;
        this.sets = sets;
        this.attachments = attachments;
        this.storage = storage;
        this.cleanup = new TransactionTemplate(transactions);
        cleanup.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void store(@Nonnull Long instanceId, @Nonnull String actorId, @Nonnull String name,
                      @Nonnull MultipartFile[] files, @Nonnull Map<String, Object> details) throws ResponseException {
        uploads.validateFiles(files);
        var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var file : files) {
            var filename = file.getOriginalFilename();
            if (file.isEmpty() || filename == null || filename.isBlank() || filename.contains("/") || filename.contains("\\")
                    || filename.chars().anyMatch(Character::isISOControl)
                    || filename.length() > ProcessInstanceAttachmentEntity.MAX_FILE_NAME_LENGTH) {
                throw ResponseException.badRequest("Wählen Sie für jeden Nachweis eine Datei mit Inhalt und gültigem Dateinamen aus.");
            }
            if (!names.add(filename)) {
                throw ResponseException.badRequest("Mehrere Nachweise haben denselben Dateinamen. Benennen Sie die Dateien eindeutig.");
            }
        }

        var set = sets.create(new ProcessInstanceAttachmentSetEntity().setProcessInstanceId(instanceId)
                .setName(name).setDataKey("intervention_" + UUID.randomUUID().toString().replace("-", "")));
        var attempted = new ArrayList<ProcessInstanceAttachmentEntity>();
        // External storage does not participate in the database transaction.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) attempted.forEach(ProcessInterventionAttachmentService.this::removeFile);
            }
        });
        var references = new ArrayList<Map<String, Object>>();
        for (var file : files) {
            try {
                var attachment = ProcessInstanceAttachmentEntity.of(Objects.requireNonNull(file.getOriginalFilename()),
                        attempted.size() + 1, instanceId, null, file.getBytes())
                        .setUploadedByUserId(actorId).setAttachmentSetId(set.getId());
                attempted.add(attachment);
                var saved = attachments.create(attachment);
                attachment.setFileBytes(null);
                references.add(Map.of("key", saved.getKey(), "fileName", saved.getFileName()));
            } catch (IOException e) {
                throw ResponseException.internalServerError(e, "Der Nachweis konnte nicht gelesen werden.");
            }
        }
        details.put("attachmentSetId", set.getId());
        details.put("attachments", references);
    }

    private void removeFile(@Nonnull ProcessInstanceAttachmentEntity file) {
        if (file.getStoragePathFromRoot() == null) return;
        try {
            cleanup.executeWithoutResult(status -> {
                try {
                    storage.deleteDocument(file.getStorageProviderId(), file.getStoragePathFromRoot());
                } catch (ResponseException e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (RuntimeException e) {
            logger.warn("Could not remove rolled back intervention attachment {}", file.getKey(), e);
        }
    }
}
