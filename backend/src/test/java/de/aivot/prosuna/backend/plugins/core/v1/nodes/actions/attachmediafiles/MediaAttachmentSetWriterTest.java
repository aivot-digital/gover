package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles;

import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntity;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionBrokenImplementation;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.models.StoredFile;
import de.aivot.prosuna.backend.storage.services.StorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MediaAttachmentSetWriterTest {
    private final ProcessInstanceAttachmentSetService sets = mock(ProcessInstanceAttachmentSetService.class);
    private final ProcessInstanceAttachmentSetRepository setRepository = mock(ProcessInstanceAttachmentSetRepository.class);
    private final ProcessInstanceAttachmentService attachments = mock(ProcessInstanceAttachmentService.class);
    private final StorageService storage = mock(StorageService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final MediaAttachmentSetWriter writer = new MediaAttachmentSetWriter(sets, setRepository, attachments, storage, transactions);
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity()
            .setId(5L).setProcessInstanceId(8L).setStatus(ProcessTaskStatus.Running)
            .setNodeData(Map.of()).setProcessData(Map.of("existing", 42));
    private final List<ProcessInstanceAttachmentSetEntity> createdSets = new ArrayList<>();
    private final List<ProcessInstanceAttachmentEntity> createdAttachments = new ArrayList<>();
    private final List<String> copiedContents = new ArrayList<>();

    @BeforeEach
    void startExecution() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        when(sets.create(any())).thenAnswer(call -> {
            ProcessInstanceAttachmentSetEntity set = call.getArgument(0);
            set.setId(createdSets.size() + 1);
            createdSets.add(set);
            return set;
        });
        when(attachments.create(any())).thenAnswer(call -> {
            ProcessInstanceAttachmentEntity attachment = call.getArgument(0);
            copiedContents.add(new String(attachment.getFileBytes(), StandardCharsets.UTF_8));
            attachment.setKey(UUID.randomUUID());
            attachment.setStoredFile(new StoredFile(new StorageProviderEntity().setId(20), "/stored/" + attachment.getKey()));
            createdAttachments.add(attachment);
            return attachment;
        });
    }

    @AfterEach
    void endExecution() {
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void eachExecutionCreatesItsOwnSetWithOrderedCopies() throws Exception {
        var firstFile = source(12, "/dokumente/Merkblatt.pdf", "Merkblatt.pdf", "first");
        var secondFile = source(13, "/medien/Checkliste.pdf", "Checkliste.pdf", "second");
        var result = writer.write(task, "unterlagen", "Versandunterlagen", List.of(firstFile, secondFile));

        var set = createdSets.getFirst();
        assertEquals("unterlagen", set.getDataKey());
        assertEquals("Versandunterlagen", set.getName());
        assertEquals(8L, set.getProcessInstanceId());
        assertEquals(5L, set.getProcessInstanceTaskId());
        assertEquals(List.of("first", "second"), copiedContents);
        assertEquals(List.of(1, 2), createdAttachments.stream().map(ProcessInstanceAttachmentEntity::getPosition).toList());
        assertEquals(List.of(1, 1), createdAttachments.stream().map(ProcessInstanceAttachmentEntity::getAttachmentSetId).toList());
        assertEquals(List.of("Merkblatt.pdf", "Checkliste.pdf"), result.stream().map(item -> item.getName()).toList());
        assertEquals(FileUploadMultipartInputService.buildAttachmentUri(createdAttachments.getFirst().getKey()), result.getFirst().getUri());
        assertEquals(5, result.getFirst().getSize());

        var nextTask = new ProcessInstanceTaskEntity().setId(6L).setProcessInstanceId(8L).setStatus(ProcessTaskStatus.Running);
        assertEquals(1, writer.write(nextTask, "unterlagen", "Versandunterlagen", List.of(firstFile)).size());
        assertEquals(2, createdSets.size());
        assertEquals(6L, createdSets.getLast().getProcessInstanceTaskId());
        assertEquals(2, createdAttachments.getLast().getAttachmentSetId());

        task.setStatus(ProcessTaskStatus.Completed);
        nextTask.setStatus(ProcessTaskStatus.Completed);
        beforeCommit();
        verifyNoInteractions(setRepository);
        verify(attachments, never()).deleteRemovedAttachmentsOfFailedTask(any());
    }

    @Test
    void failureOnTheSecondFileHidesAndSchedulesCleanupForThePartialSet() throws Exception {
        var firstFile = source(12, "/Merkblatt.pdf", "Merkblatt.pdf", "first");
        var secondFile = file(12, "/Checkliste.pdf", "Checkliste.pdf", 6);
        when(storage.getDocumentContent(12, "/Checkliste.pdf")).thenThrow(ResponseException.internalServerError());
        when(attachments.findAllUploadsOfTaskIncludingRemoved(5L, List.of(1))).thenReturn(createdAttachments);

        var error = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> writer.write(task, "unterlagen", "Versandunterlagen", List.of(firstFile, secondFile)));
        assertTrue(error.getMessage().contains("Checkliste.pdf"));

        task.setStatus(ProcessTaskStatus.Failed);
        beforeCommit();
        var cleanup = inOrder(attachments);
        cleanup.verify(attachments).updateRemovedUploadsOfTask(5L, List.of(1), Set.of(), Map.of());
        cleanup.verify(attachments).deleteRemovedAttachmentsOfFailedTask(task);
        verify(attachments, never()).deleteRemovedUploadsOfTask(any(), any());
        verifyNoInteractions(setRepository);
        assertEquals(1, createdAttachments.size());

        var restartedTask = new ProcessInstanceTaskEntity().setId(6L).setProcessInstanceId(8L).setRestartForTaskId(5L);
        source(12, "/Checkliste.pdf", "Checkliste.pdf", "second");
        assertEquals(2, writer.write(restartedTask, "unterlagen", "Versandunterlagen", List.of(firstFile, secondFile)).size());
        assertEquals(List.of(1, 2, 2), createdAttachments.stream().map(ProcessInstanceAttachmentEntity::getAttachmentSetId).toList());
    }

    @Test
    void failedWriteOfTheFirstFileDiscardsTheEmptySet() throws Exception {
        var firstFile = source(12, "/Merkblatt.pdf", "Merkblatt.pdf", "first");
        doThrow(ResponseException.internalServerError()).when(attachments).create(any());

        assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> writer.write(task, "unterlagen", "Versandunterlagen", List.of(firstFile)));

        task.setStatus(ProcessTaskStatus.Failed);
        beforeCommit();
        verify(setRepository).delete(createdSets.getFirst());
        verify(attachments, never()).deleteRemovedAttachmentsOfFailedTask(any());
    }

    @Test
    void failureAfterApplyingTheResultRestoresTaskDataAndDiscardsTheSet() throws Exception {
        var source = source(12, "/Merkblatt.pdf", "Merkblatt.pdf", "first");
        var result = writer.write(task, "unterlagen", "Versandunterlagen", List.of(source));
        when(attachments.findAllUploadsOfTaskIncludingRemoved(5L, List.of(1))).thenReturn(createdAttachments);

        task.setNodeData(Map.of("files", result))
                .setProcessData(Map.of("existing", 42, "files", result))
                .setExecutionSummaryMarkdown("Eine Datei wurde als Anlage hinzugefügt.")
                .setStatus(ProcessTaskStatus.Failed);
        beforeCommit();

        assertTrue(task.getNodeData().isEmpty());
        assertEquals(Map.of("existing", 42), task.getProcessData());
        assertNull(task.getExecutionSummaryMarkdown());
        verify(attachments).updateRemovedUploadsOfTask(5L, List.of(1), Set.of(), Map.of());
        verify(attachments).deleteRemovedAttachmentsOfFailedTask(task);
    }

    @Test
    void outsideAWriteTransactionItFailsBeforeCreatingAnything() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        var file = file(12, "/Merkblatt.pdf", "Merkblatt.pdf", 5);

        assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class,
                () -> writer.write(task, "unterlagen", "Versandunterlagen", List.of(file)));
        verifyNoInteractions(sets, attachments, storage);
    }

    @Test
    void sizeLimitIsCheckedBeforeCopyingAndDuringTheRead() throws Exception {
        when(attachments.getEffectiveMaxFileSizeInBytes()).thenReturn(4L);
        assertThrows(ProcessNodeExecutionExceptionIO.class, () -> writer.write(task, "files", "Unterlagen",
                List.of(file(12, "/large.pdf", "large.pdf", 5))));
        verifyNoInteractions(sets, storage);

        when(storage.getDocumentContent(12, "/changed.pdf"))
                .thenReturn(new ByteArrayInputStream("123456".getBytes(StandardCharsets.UTF_8)));
        assertThrows(ProcessNodeExecutionExceptionIO.class, () -> writer.write(task, "files", "Unterlagen",
                List.of(file(12, "/changed.pdf", "changed.pdf", 3))));
        verify(attachments, never()).create(any());
    }

    @Test
    void copiesAFileAtTheEffectiveSizeLimit() throws Exception {
        when(attachments.getEffectiveMaxFileSizeInBytes()).thenReturn(4L);
        var file = source(12, "/limit.pdf", "limit.pdf", "1234");

        var result = writer.write(task, "files", "Unterlagen", List.of(file));

        assertEquals(4, result.getFirst().getSize());
    }

    @Test
    void databaseRollbackRemovesOnlyTheStoredCopy() throws Exception {
        var source = source(12, "/Merkblatt.pdf", "Merkblatt.pdf", "first");
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        writer.write(task, "unterlagen", "Versandunterlagen", List.of(source));

        TransactionSynchronizationManager.getSynchronizations().forEach(
                synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(storage).deleteDocument(createdAttachments.getFirst().getStoredFile());
        verify(storage, never()).deleteDocument(any(), anyString());
    }

    private void beforeCommit() {
        TransactionSynchronizationManager.getSynchronizations().forEach(synchronization -> synchronization.beforeCommit(false));
    }

    private VStorageIndexItemWithAssetEntity source(int provider, String path, String name, String content) throws Exception {
        var bytes = content.getBytes(StandardCharsets.UTF_8);
        doAnswer(call -> new ByteArrayInputStream(bytes)).when(storage).getDocumentContent(provider, path);
        return file(provider, path, name, bytes.length);
    }

    private static VStorageIndexItemWithAssetEntity file(int provider, String path, String name, long size) {
        return new VStorageIndexItemWithAssetEntity().setStorageProviderId(provider)
                .setPathFromRoot(path).setFilename(name).setSizeInBytes(size);
    }
}
