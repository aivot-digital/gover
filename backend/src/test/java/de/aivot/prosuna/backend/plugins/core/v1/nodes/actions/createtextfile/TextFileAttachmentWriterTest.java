package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile;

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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TextFileAttachmentWriterTest {
    private final ProcessInstanceAttachmentSetService sets = mock(ProcessInstanceAttachmentSetService.class);
    private final ProcessInstanceAttachmentSetRepository setRepository = mock(ProcessInstanceAttachmentSetRepository.class);
    private final ProcessInstanceAttachmentService attachments = mock(ProcessInstanceAttachmentService.class);
    private final StorageService storage = mock(StorageService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final TextFileAttachmentWriter writer = new TextFileAttachmentWriter(sets, setRepository, attachments, storage, transactions);
    private final ProcessInstanceTaskEntity task = task(5L);
    private final byte[] bytes = "Gebühr".getBytes(StandardCharsets.UTF_8);
    private final List<ProcessInstanceAttachmentSetEntity> createdSets = new ArrayList<>();
    private final List<ProcessInstanceAttachmentEntity> createdAttachments = new ArrayList<>();

    @BeforeEach
    void startTaskTransaction() throws Exception {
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
            assertArrayEquals(bytes, attachment.getFileBytes());
            attachment.setKey(UUID.randomUUID());
            attachment.setStoredFile(new StoredFile(new StorageProviderEntity().setId(20), "/stored/" + attachment.getKey()));
            createdAttachments.add(attachment);
            return attachment;
        });
    }

    @AfterEach
    void endTaskTransaction() {
        TransactionSynchronizationManager.clear();
    }

    @Test
    void createsOneAttachmentInANewSetForEachExecution() throws Exception {
        var result = writer.write(task, "export", "Buchungsexport", "buchungen.csv", bytes);
        var next = task(6L);
        writer.write(next, "export", "Buchungsexport", "buchungen.csv", bytes);
        task.setStatus(ProcessTaskStatus.Completed);
        next.setStatus(ProcessTaskStatus.Completed);
        beforeCommit();

        assertEquals(List.of(5L, 6L), createdSets.stream().map(ProcessInstanceAttachmentSetEntity::getProcessInstanceTaskId).toList());
        var firstSet = createdSets.getFirst();
        assertEquals("export", firstSet.getDataKey());
        assertEquals("Buchungsexport", firstSet.getName());
        assertEquals(task.getProcessInstanceId(), firstSet.getProcessInstanceId());
        assertEquals(List.of(1, 2), createdAttachments.stream().map(ProcessInstanceAttachmentEntity::getAttachmentSetId).toList());
        var firstFile = createdAttachments.getFirst();
        assertEquals(1, firstFile.getPosition());
        assertEquals(5L, firstFile.getProcessInstanceTaskId());
        assertEquals("buchungen.csv", result.getName());
        assertEquals(bytes.length, result.getSize());
        assertEquals(FileUploadMultipartInputService.buildAttachmentUri(firstFile.getKey()), result.getUri());
        verifyNoInteractions(setRepository);
        verify(attachments, never()).deleteRemovedUploadsOfTask(any(), any());
    }

    @Test
    void refusesToCreateASetOutsideAWritableTaskTransaction() {
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class,
                () -> writer.write(task, "export", "Buchungsexport", "buchungen.csv", bytes));
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        TransactionSynchronizationManager.setActualTransactionActive(false);
        assertThrows(ProcessNodeExecutionExceptionBrokenImplementation.class,
                () -> writer.write(task, "export", "Buchungsexport", "buchungen.csv", bytes));
        verifyNoInteractions(sets, attachments);
    }

    @Test
    void refusesOversizedFilesBeforeCreatingASet() throws Exception {
        when(attachments.getMaxFileSizeInBytes()).thenReturn(2L);
        assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> writer.write(task, "export", "Buchungsexport", "buchungen.csv", bytes));
        verifyNoInteractions(sets);
        verify(attachments, never()).create(any());
    }

    @Test
    void aFailedWriteLeavesNoEmptySetForARestart() throws Exception {
        doThrow(ResponseException.internalServerError()).doAnswer(call -> {
            ProcessInstanceAttachmentEntity attachment = call.getArgument(0);
            return attachment.setKey(UUID.randomUUID());
        }).when(attachments).create(any());

        assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> writer.write(task, "export", "Buchungsexport", "buchungen.csv", bytes));
        task.setStatus(ProcessTaskStatus.Failed);
        beforeCommit();
        verify(setRepository).delete(createdSets.getFirst());

        var restarted = task(6L).setRestartForTaskId(5L);
        var item = writer.write(restarted, "export", "Buchungsexport", "buchungen.csv", bytes);
        assertEquals("buchungen.csv", item.getName());
        assertEquals(restarted.getId(), createdSets.getLast().getProcessInstanceTaskId());
    }

    @Test
    void cleansTheAttachmentAndRestoresTaskDataIfCompletionFailsAfterWriting() throws Exception {
        var result = writer.write(task, "export", "Buchungsexport", "buchungen.csv", bytes);
        when(attachments.findAllUploadsOfTaskIncludingRemoved(5L, List.of(1))).thenReturn(createdAttachments);
        task.setNodeData(Map.of("files", List.of(result)))
                .setProcessData(Map.of("files", List.of(result)))
                .setExecutionSummaryMarkdown("Die Datei wurde erstellt.")
                .setStatus(ProcessTaskStatus.Failed);
        beforeCommit();

        assertEquals(Map.of(), task.getNodeData());
        assertEquals(Map.of("previous", "value"), task.getProcessData());
        assertNull(task.getExecutionSummaryMarkdown());
        var cleanup = inOrder(attachments);
        cleanup.verify(attachments).updateRemovedUploadsOfTask(5L, List.of(1), Set.of(), Map.of());
        cleanup.verify(attachments).deleteRemovedUploadsOfTask(task, null);
    }

    @Test
    void databaseRollbackRemovesTheFileFromStorage() throws Exception {
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        writer.write(task, "export", "Buchungsexport", "buchungen.csv", bytes);
        TransactionSynchronizationManager.getSynchronizations().forEach(
                synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(storage).deleteDocument(createdAttachments.getFirst().getStoredFile());
    }

    private static ProcessInstanceTaskEntity task(long id) {
        return new ProcessInstanceTaskEntity().setId(id).setProcessInstanceId(8L).setStatus(ProcessTaskStatus.Running)
                .setNodeData(Map.of()).setProcessData(Map.of("previous", "value"));
    }

    private void beforeCommit() {
        TransactionSynchronizationManager.getSynchronizations().forEach(synchronization -> synchronization.beforeCommit(false));
    }
}
