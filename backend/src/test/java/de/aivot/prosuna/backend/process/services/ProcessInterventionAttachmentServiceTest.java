package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.models.StoredFile;
import de.aivot.prosuna.backend.storage.services.StorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessInterventionAttachmentServiceTest {
    private final FileUploadMultipartInputService uploads = mock(FileUploadMultipartInputService.class);
    private final ProcessInstanceAttachmentSetService sets = mock(ProcessInstanceAttachmentSetService.class);
    private final ProcessInstanceAttachmentService attachments = mock(ProcessInstanceAttachmentService.class);
    private final StorageService storage = mock(StorageService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final StorageProviderEntity provider = new StorageProviderEntity().setId(3);
    private final ProcessInterventionAttachmentService service =
            new ProcessInterventionAttachmentService(uploads, sets, attachments, storage, transactions);

    @BeforeEach
    void setup() throws Exception {
        var id = new AtomicInteger();
        when(sets.create(any())).thenAnswer(call -> call.<ProcessInstanceAttachmentSetEntity>getArgument(0).setId(id.incrementAndGet()));
        when(attachments.create(any())).thenAnswer(call -> {
            var file = call.<ProcessInstanceAttachmentEntity>getArgument(0);
            return file.setKey(UUID.randomUUID()).setStoredFile(stored("/" + file.getFileName()));
        });
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clear() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    private StoredFile stored(String path) {
        return new StoredFile(provider, path);
    }

    private MultipartFile file(String name) {
        return new MockMultipartFile("files", name, "application/pdf", new byte[]{1, 2});
    }

    @Test
    void storesTheOrderedFilesInOneNewSetPerEvent() throws Exception {
        var files = new MultipartFile[]{file("A.pdf"), file("B.pdf")};
        var details = new HashMap<String, Object>();
        service.store(42L, "user", "Nachweise zur Sperrung", files, details);
        service.store(42L, "user", "Nachweise zur Entsperrung", files, new HashMap<>());
        verify(uploads, times(2)).validateFiles(files);
        var set = ArgumentCaptor.forClass(ProcessInstanceAttachmentSetEntity.class);
        verify(sets, times(2)).create(set.capture());
        var first = set.getAllValues().getFirst();
        assertNotEquals(first.getDataKey(), set.getValue().getDataKey());
        assertEquals("Nachweise zur Sperrung", first.getName());
        assertEquals(42L, first.getProcessInstanceId());
        assertNull(first.getProcessInstanceTaskId());
        assertEquals(1, details.get("attachmentSetId"));
        assertEquals(2, ((List<?>) details.get("attachments")).size());
        var saved = ArgumentCaptor.forClass(ProcessInstanceAttachmentEntity.class);
        verify(attachments, times(4)).create(saved.capture());
        assertEquals(List.of(1, 1, 2, 2), saved.getAllValues().stream().map(ProcessInstanceAttachmentEntity::getAttachmentSetId).toList());
        assertEquals(List.of(1, 2, 1, 2), saved.getAllValues().stream().map(ProcessInstanceAttachmentEntity::getPosition).toList());
        assertTrue(saved.getAllValues().stream().allMatch(item -> "user".equals(item.getUploadedByUserId())));
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
        verifyNoInteractions(storage);
    }

    @Test
    void removesExternalFilesWhenTheEventOrAnotherFileFails() throws Exception {
        service.store(42L, "user", "Nachweise", new MultipartFile[]{file("A.pdf"), file("B.pdf")}, new HashMap<>());
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verify(storage).deleteDocument(stored("/A.pdf"));
        verify(storage).deleteDocument(stored("/B.pdf"));
    }

    @Test
    void rejectsDuplicatesAndRejectedUploadsBeforeCreatingASet() throws Exception {
        var files = new MultipartFile[]{file("A.pdf"), file("a.pdf")};
        assertThrows(ResponseException.class, () -> service.store(42L, "user", "Nachweise", files, new HashMap<>()));
        doThrow(ResponseException.badRequest()).when(uploads).validateFiles(any());
        assertThrows(ResponseException.class, () -> service.store(42L, "user", "Nachweise",
                new MultipartFile[]{file("A.pdf")}, new HashMap<>()));
        verifyNoInteractions(sets, attachments, storage);
    }

    @Test
    void removesTheWriteTargetWhenReadingMetadataFailsAfterTheUpload() throws Exception {
        doAnswer(call -> {
            call.<ProcessInstanceAttachmentEntity>getArgument(0).setStoredFile(stored("/target.pdf"));
            throw ResponseException.internalServerError("Metadaten konnten nicht gelesen werden.");
        }).when(attachments).create(any());
        assertThrows(ResponseException.class, () -> service.store(42L, "user", "Nachweise",
                new MultipartFile[]{file("A.pdf")}, new HashMap<>()));
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verify(storage).deleteDocument(stored("/target.pdf"));
    }
}
