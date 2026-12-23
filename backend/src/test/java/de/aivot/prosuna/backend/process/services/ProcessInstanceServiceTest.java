package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.CaseNumberType;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProcessInstanceServiceTest {
    private ProcessInstanceRepository repository;
    private CaseNumberGeneratorService generator;
    private PlatformTransactionManager transactionManager;
    private ProcessInstanceService service;
    private ProcessVersionEntity version;
    private ProcessInstanceEntity instance;
    private ZoneId originalZone;

    @BeforeEach
    void setUp() throws ResponseException {
        originalZone = ApplicationTimeZone.getZoneId();
        ApplicationTimeZone.configure(ZoneId.of("Europe/Berlin"));
        repository = mock(ProcessInstanceRepository.class);
        generator = mock(CaseNumberGeneratorService.class);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> {
            TransactionDefinition definition = invocation.getArgument(0);
            assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, definition.getPropagationBehavior());
            return new SimpleTransactionStatus();
        });
        var versions = mock(ProcessVersionRepository.class);
        version = new ProcessVersionEntity()
                .setProcessId(7)
                .setProcessVersion(1)
                .setCaseNumberType(CaseNumberType.CROCKFORD_BASE32);
        when(versions.findById(any(ProcessVersionEntityId.class))).thenReturn(Optional.of(version));
        service = new ProcessInstanceService(repository,
                mock(ProcessInstanceAttachmentRepository.class), mock(ProcessInstanceAttachmentSetRepository.class),
                mock(ProcessInstanceAttachmentService.class), versions, generator, transactionManager);
        instance = new ProcessInstanceEntity().setProcessId(7).setInitialProcessVersion(1);
        when(generator.generateCaseNumber(CaseNumberType.CROCKFORD_BASE32, null)).thenReturn("7K0M-9X1Q-4R8T");
    }

    @AfterEach
    void tearDown() {
        ApplicationTimeZone.configure(originalZone);
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Locked", "Aborted"})
    void deleteRechecksForAHoldAfterAcquiringTheInstanceLock(ProcessInstanceStatus status) {
        instance.setId(42L).setStatus(ProcessInstanceStatus.Running);
        when(repository.lockAccessById(42L)).thenReturn(Optional.of(42L));
        when(repository.existsByIdAndStatus(42L, ProcessInstanceStatus.Locked)).thenReturn(status == ProcessInstanceStatus.Locked);
        when(repository.existsByIdAndStatusAndKeepUntilAfter(eq(42L), eq(ProcessInstanceStatus.Aborted), any()))
                .thenReturn(status == ProcessInstanceStatus.Aborted);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> service.deleteEntity(instance)).getStatus());
        verify(repository, never()).delete(any(ProcessInstanceEntity.class));
    }

    @Test
    void create_FixesTheDeadlineInCalendarDaysFromTheStartAcrossDaylightSavingTime() throws ResponseException {
        version.setInstanceDeadlineDays(10);
        // 11:00 in Berlin before the switch to summer time on 2026-03-29.
        instance.setStarted(Instant.parse("2026-03-20T10:00:00Z")).setDeadline(Instant.parse("2030-01-01T00:00:00Z"));
        when(repository.saveAndFlush(instance)).thenReturn(instance);

        var result = service.create(instance);

        // Ten calendar days later at the same local time, now one hour closer to UTC.
        assertEquals(Instant.parse("2026-03-30T09:00:00Z"), result.getDeadline());
    }

    @Test
    void create_LeavesInstancesWithoutDeadlineWhenTheVersionHasNone() throws ResponseException {
        instance.setStarted(Instant.parse("2026-03-20T10:00:00Z")).setDeadline(Instant.parse("2030-01-01T00:00:00Z"));
        when(repository.saveAndFlush(instance)).thenReturn(instance);

        var result = service.create(instance);

        assertNull(result.getDeadline());
    }

    @Test
    void performUpdate_KeepsTheDeadlineFixedAtCreation() throws ResponseException {
        var deadline = Instant.parse("2026-03-30T09:00:00Z");
        var existing = new ProcessInstanceEntity().setId(42L).setDeadline(deadline);
        var update = new ProcessInstanceEntity().setDeadline(Instant.parse("2030-01-01T00:00:00Z"));
        when(repository.save(existing)).thenReturn(existing);

        var result = service.performUpdate(42L, update, existing);

        assertEquals(deadline, result.getDeadline());
    }

    @ParameterizedTest
    @EnumSource(CaseNumberType.class)
    void create_RetriesWhenTheGeneratedCaseNumberCollides(CaseNumberType type) throws ResponseException {
        var template = type == CaseNumberType.TEMPLATE ? "AZ-%YYYY-%I(4)" : null;
        version.setCaseNumberType(type).setCaseNumberTemplate(template);
        when(generator.generateCaseNumber(type, template)).thenReturn("AZ-2026-0001", "AZ-2026-0002");
        when(repository.saveAndFlush(instance))
                .thenThrow(uniqueViolation("process_instances_case_number_key"))
                .thenReturn(instance);

        var result = service.create(instance);

        verify(generator, times(2)).generateCaseNumber(type, template);
        verify(repository, times(2)).saveAndFlush(instance);
        verify(repository, never()).existsByCaseNumber(any());
        assertEquals("AZ-2026-0002", result.getCaseNumber());
        assertNotNull(result.getAccessKey());
        assertRollbackPrecedesRetry();
    }

    @Test
    void create_RetriesWithANewAccessKeyAndResetsTheFailedInsertId() throws ResponseException {
        var attemptedKeys = new ArrayList<String>();
        when(repository.saveAndFlush(instance)).thenAnswer(invocation -> {
            assertNull(instance.getId());
            attemptedKeys.add(instance.getAccessKey());
            instance.setId(42L);
            if (attemptedKeys.size() == 1) {
                throw uniqueViolation("process_instances_access_key_key");
            }
            return instance;
        });

        var result = service.create(instance);

        assertSame(instance, result);
        assertEquals(2, attemptedKeys.size());
        assertNotEquals(attemptedKeys.getFirst(), attemptedKeys.getLast());
        assertRollbackPrecedesRetry();
    }

    @ParameterizedTest
    @ValueSource(strings = {"process_instances_case_number_key", "process_instances_access_key_key"})
    void create_StopsAfterRepeatedIdentifierCollisions(String constraintName) {
        when(repository.saveAndFlush(instance)).thenThrow(uniqueViolation(constraintName));

        var failure = assertThrows(ResponseException.class, () -> service.create(instance));

        if (constraintName.equals("process_instances_case_number_key")) {
            assertEquals(HttpStatus.CONFLICT, failure.getStatus());
            assertEquals("Es konnte keine eindeutige Vorgangskennung erzeugt werden. Bitte versuchen Sie es erneut.", failure.getTitle());
        } else {
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatus());
            assertEquals("Der Vorgang konnte nicht erstellt werden.", failure.getTitle());
            assertEquals("Bitte versuchen Sie es erneut.", failure.getDetails());
        }
        verify(repository, times(5)).saveAndFlush(instance);
        verify(transactionManager, times(5)).rollback(any(TransactionStatus.class));
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void create_RejectsADuplicateInboundReferenceWithoutRetry() {
        instance.setInboundReference("external-reference");
        when(repository.saveAndFlush(instance)).thenThrow(uniqueViolation("process_instances_inbound_reference_unique"));

        var failure = assertThrows(ResponseException.class, () -> service.create(instance));

        assertEquals(HttpStatus.CONFLICT, failure.getStatus());
        assertEquals("Für diese externe Eingangsreferenz existiert bereits ein Vorgang.", failure.getTitle());
        verify(repository).saveAndFlush(instance);
        verify(repository, never()).existsByInboundReference(any());
        verify(transactionManager).rollback(any(TransactionStatus.class));
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void create_DoesNotRetryOrExposeOtherDatabaseFailures() {
        var databaseFailure = new DataIntegrityViolationException("private database details",
                new ConstraintViolationException("foreign key", new SQLException("foreign key", "23503"),
                        "process_instances_process_id_fkey"));
        when(repository.saveAndFlush(instance)).thenThrow(databaseFailure);

        var failure = assertThrows(ResponseException.class, () -> service.create(instance));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatus());
        assertEquals("Der Vorgang konnte nicht gespeichert werden.", failure.getTitle());
        assertEquals("Beim Speichern ist ein technischer Fehler aufgetreten.", failure.getDetails());
        assertSame(databaseFailure, failure.getCause());
        verify(repository).saveAndFlush(instance);
        verify(transactionManager).rollback(any(TransactionStatus.class));
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void create_UsesTheExplicitUuidSetting() throws ResponseException {
        version.setCaseNumberType(CaseNumberType.UUID_V4);
        when(generator.generateCaseNumber(CaseNumberType.UUID_V4, null)).thenReturn("generated-uuid");
        when(repository.saveAndFlush(instance)).thenReturn(instance);

        var result = service.create(instance);

        verify(generator).generateCaseNumber(CaseNumberType.UUID_V4, null);
        verify(repository).saveAndFlush(instance);
        assertEquals("generated-uuid", result.getCaseNumber());
    }

    @Test
    void deleteEntity_RemovesAttachmentsBeforeTheirSetsAndInstance() throws ResponseException {
        var attachmentRepository = mock(ProcessInstanceAttachmentRepository.class);
        var setRepository = mock(ProcessInstanceAttachmentSetRepository.class);
        var attachmentService = mock(ProcessInstanceAttachmentService.class);
        var deletedInstance = new ProcessInstanceEntity().setId(42L);
        when(repository.lockAccessById(42L)).thenReturn(Optional.of(42L));
        var attachment = new ProcessInstanceAttachmentEntity();
        var set = new ProcessInstanceAttachmentSetEntity();
        when(attachmentRepository.findAllByProcessInstanceId(42L)).thenReturn(List.of(attachment));
        when(setRepository.findAllByProcessInstanceId(42L)).thenReturn(List.of(set));
        var deletingService = new ProcessInstanceService(repository, attachmentRepository, setRepository,
                attachmentService, mock(ProcessVersionRepository.class), generator, transactionManager);

        deletingService.deleteEntity(deletedInstance);

        var order = inOrder(attachmentRepository, attachmentService, setRepository, repository);
        order.verify(attachmentRepository).findAllByProcessInstanceId(42L);
        order.verify(attachmentService).deleteEntity(attachment);
        order.verify(setRepository).deleteAll(List.of(set));
        order.verify(setRepository).flush();
        order.verify(repository).delete(deletedInstance);
    }

    @Test
    void deleteEntity_StopsBeforeDeletingSetsAndInstanceWhenAttachmentStorageFails() throws ResponseException {
        var attachmentRepository = mock(ProcessInstanceAttachmentRepository.class);
        var setRepository = mock(ProcessInstanceAttachmentSetRepository.class);
        var attachmentService = mock(ProcessInstanceAttachmentService.class);
        var deletedInstance = new ProcessInstanceEntity().setId(42L);
        when(repository.lockAccessById(42L)).thenReturn(Optional.of(42L));
        var attachment = new ProcessInstanceAttachmentEntity();
        when(attachmentRepository.findAllByProcessInstanceId(42L)).thenReturn(List.of(attachment));
        doThrow(ResponseException.internalServerError("Speicherfehler"))
                .when(attachmentService).deleteEntity(attachment);
        var deletionTransactionManager = mock(PlatformTransactionManager.class);
        when(deletionTransactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var deletingService = new ProcessInstanceService(repository, attachmentRepository, setRepository,
                attachmentService, mock(ProcessVersionRepository.class), generator, deletionTransactionManager);
        var proxyFactory = new ProxyFactory(deletingService);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(new TransactionInterceptor(deletionTransactionManager,
                new AnnotationTransactionAttributeSource()));
        var transactionalService = (ProcessInstanceService) proxyFactory.getProxy();

        assertThrows(ResponseException.class, () -> transactionalService.deleteEntity(deletedInstance));

        verify(setRepository, never()).deleteAll(any());
        verify(repository, never()).delete(deletedInstance);
        verify(deletionTransactionManager).rollback(any(TransactionStatus.class));
        verify(deletionTransactionManager, never()).commit(any(TransactionStatus.class));
    }

    private void assertRollbackPrecedesRetry() {
        var order = inOrder(repository, transactionManager);
        order.verify(repository).saveAndFlush(instance);
        order.verify(transactionManager).rollback(any(TransactionStatus.class));
        order.verify(repository).saveAndFlush(instance);
        order.verify(transactionManager).commit(any(TransactionStatus.class));
    }

    private static DataIntegrityViolationException uniqueViolation(String constraintName) {
        return new DataIntegrityViolationException("duplicate",
                new ConstraintViolationException("duplicate", new SQLException("duplicate", "23505"), constraintName));
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Locked", "Aborted"})
    void endingTestSessionDeletesItsLockedAndRetainedInstances(ProcessInstanceStatus status) throws Exception {
        instance.setId(42L).setCreatedForTestClaimId(8).setStatus(status).setKeepUntil(Instant.now().plusSeconds(86400));
        when(repository.findAllByCreatedForTestClaimId(8)).thenReturn(List.of(instance));
        when(repository.lockAccessById(42L)).thenReturn(Optional.of(42L));
        when(repository.findById(42L)).thenReturn(Optional.of(instance));
        var claims = mock(ProcessTestClaimRepository.class);
        var claim = new ProcessTestClaimEntity().setId(8);
        new ProcessTestClaimService(claims, repository, service).performDelete(claim);
        var order = inOrder(repository, claims);
        order.verify(repository).lockAccessById(42L);
        order.verify(repository).delete(instance);
        order.verify(claims).delete(claim);
    }

    @Test
    void testCleanupCannotDeleteRealInstancesOrInstancesOfAnotherSession() {
        when(repository.lockAccessById(42L)).thenReturn(Optional.of(42L));
        when(repository.findById(42L)).thenReturn(Optional.of(instance.setId(42L)));
        assertThrows(ResponseException.class, () -> service.deleteForTestClaim(42L, 8));
        instance.setCreatedForTestClaimId(9);
        assertThrows(ResponseException.class, () -> service.deleteForTestClaim(42L, 8));
        verify(repository, never()).delete(any(ProcessInstanceEntity.class));
    }
}
