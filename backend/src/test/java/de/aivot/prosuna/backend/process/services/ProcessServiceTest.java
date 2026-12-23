package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.audit.services.AuditLogService;
import de.aivot.prosuna.backend.audit.repositories.AuditLogRepository;
import de.aivot.prosuna.backend.audit.entities.AuditLogEntity;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.entities.ProcessSlugHistoryEntity;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessSlugHistoryRepository;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProcessServiceTest {
    private static final String USER_ID = "user-1";
    private static final String READ_PERMISSION = ProcessPermissionProvider.PROCESS_DEFINITION_READ;
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUpTransactions() {
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> {
            TransactionDefinition definition = invocation.getArgument(0);
            assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, definition.getPropagationBehavior());
            return new SimpleTransactionStatus();
        });
    }

    @Test
    void createShouldNormalizeExplicitSlug() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var process = new ProcessEntity()
                .setInternalTitle("Hundesteuer Antrag")
                .setDepartmentId(10)
                .setSlug("Hundesteuer-Antrag")
                .setVersionCount(0);

        when(repository.saveAndFlush(any(ProcessEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.create(process);

        assertEquals("hundesteuer-antrag", result.getSlug());
        assertEquals(10, result.getDepartmentId());
        verify(repository).saveAndFlush(process);
    }

    @Test
    void createShouldRejectMissingSlug() {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var process = new ProcessEntity()
                .setInternalTitle("Hundesteuer Antrag")
                .setDepartmentId(10)
                .setSlug("")
                .setVersionCount(0);

        assertThrows(ResponseException.class, () -> service.create(process));
        verify(repository, never()).saveAndFlush(any(ProcessEntity.class));
    }

    @Test
    void createShouldRetryOnlyTheInsertWithANewAccessKeyAfterRollback() throws Exception {
        var repository = mock(ProcessRepository.class);
        var history = mock(ProcessSlugHistoryRepository.class);
        var service = new ProcessService(repository, history, mock(PermissionService.class), transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var process = new ProcessEntity().setSlug("Test-Prozess");
        var attemptedKeys = new ArrayList<UUID>();
        when(repository.saveAndFlush(process)).thenAnswer(invocation -> {
            assertNull(process.getId());
            attemptedKeys.add(process.getAccessKey());
            process.setId(42);
            if (attemptedKeys.size() == 1) {
                throw uniqueViolation("processes_access_key_key");
            }
            return process;
        });

        var result = service.create(process);

        assertSame(process, result);
        assertEquals(2, attemptedKeys.size());
        assertNotEquals(attemptedKeys.getFirst(), attemptedKeys.getLast());
        assertEquals("test-prozess", result.getSlug());
        verify(repository).existsBySlug("test-prozess");
        var order = inOrder(repository, transactionManager);
        order.verify(repository).saveAndFlush(process);
        order.verify(transactionManager).rollback(any(TransactionStatus.class));
        order.verify(repository).saveAndFlush(process);
        order.verify(transactionManager).commit(any(TransactionStatus.class));
    }

    @Test
    void createShouldStopAfterRepeatedAccessKeyCollisions() {
        var repository = mock(ProcessRepository.class);
        var service = new ProcessService(repository, mock(ProcessSlugHistoryRepository.class),
                mock(PermissionService.class), transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var process = new ProcessEntity().setSlug("test-prozess");
        var collision = uniqueViolation("processes_access_key_key");
        when(repository.saveAndFlush(process)).thenThrow(collision);

        var failure = assertThrows(ResponseException.class, () -> service.create(process));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatus());
        assertEquals("Der Prozess konnte nicht erstellt werden.", failure.getTitle());
        assertEquals("Bitte versuchen Sie es erneut.", failure.getDetails());
        assertSame(collision, failure.getCause());
        verify(repository, times(5)).saveAndFlush(process);
        verify(transactionManager, times(5)).rollback(any(TransactionStatus.class));
        verify(transactionManager, never()).commit(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"processes_slug_key", "processes_pkey", "processes_department_id_fkey"})
    void createShouldNotRetryOtherConstraintViolations(String constraintName) {
        var repository = mock(ProcessRepository.class);
        var service = new ProcessService(repository, mock(ProcessSlugHistoryRepository.class),
                mock(PermissionService.class), transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var process = new ProcessEntity().setSlug("test-prozess");
        var failure = uniqueViolation(constraintName);
        when(repository.saveAndFlush(process)).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class, () -> service.create(process)));

        verify(repository).saveAndFlush(process);
        verify(transactionManager).rollback(any(TransactionStatus.class));
        verify(transactionManager, never()).commit(any());
    }

    private static DataIntegrityViolationException uniqueViolation(String constraintName) {
        return new DataIntegrityViolationException("duplicate",
                new ConstraintViolationException("duplicate", new SQLException("duplicate", "23505"), constraintName));
    }

    @Test
    void retrieveBySlugOrHistoryShouldResolveHistoricalSlug() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var process = new ProcessEntity()
                .setId(42)
                .setInternalTitle("Hundesteuer Antrag")
                .setDepartmentId(10)
                .setSlug("hundesteuer")
                .setVersionCount(1);

        when(repository.findBySlug("alter-slug"))
                .thenReturn(Optional.empty());
        when(processSlugHistoryRepository.findBySlug("alter-slug"))
                .thenReturn(Optional.of(new ProcessSlugHistoryEntity("alter-slug", 42)));
        when(repository.findById(42))
                .thenReturn(Optional.of(process));

        var result = service.retrieveBySlugOrHistory("ALTER-SLUG");

        assertTrue(result.isPresent());
        assertSame(process, result.get());
    }

    @Test
    void listSlugHistoryShouldReturnEntriesForExistingProcess() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var history = List.of(
                new ProcessSlugHistoryEntity("alter-slug", 42),
                new ProcessSlugHistoryEntity("noch-aelterer-slug", 42)
        );

        when(repository.existsById(42))
                .thenReturn(true);
        when(processSlugHistoryRepository.findAllByProcessIdOrderByCreatedDesc(42))
                .thenReturn(history);

        var result = service.listSlugHistory(42);

        assertSame(history, result);
        verify(processSlugHistoryRepository).findAllByProcessIdOrderByCreatedDesc(42);
    }

    @Test
    void clearSlugHistoryShouldDeleteEntriesForExistingProcess() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));

        when(repository.existsById(42))
                .thenReturn(true);

        service.clearSlugHistory(42);

        verify(processSlugHistoryRepository).deleteAllByProcessId(42);
    }

    @Test
    void isSlugAvailableShouldAllowCurrentProcessSlug() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));

        when(repository.existsBySlugAndIdIsNot("hundesteuer", 42))
                .thenReturn(false);
        when(processSlugHistoryRepository.existsBySlugAndProcessIdIsNot("hundesteuer", 42))
                .thenReturn(false);

        var result = service.isSlugAvailable("Hundesteuer", 42);

        assertTrue(result);
    }

    @Test
    void listAllByAccessibleForUserShouldReturnUnscopedResultForSystemReadPermission() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var pageable = PageRequest.of(0, 10);
        Specification<ProcessEntity> specification = (root, query, criteriaBuilder) -> criteriaBuilder.conjunction();
        var page = Page.<ProcessEntity>empty(pageable);

        when(permissionService.hasSystemPermission(USER_ID, READ_PERMISSION))
                .thenReturn(true);
        when(repository.findAll(specification, pageable))
                .thenReturn(page);

        var result = service.listAllByAccessibleForUser(pageable, USER_ID, specification);

        assertSame(page, result);
        verify(repository).findAll(specification, pageable);
        verify(permissionService, never()).getDepartmentsWithPermission(any(), any());
        verify(repository, never()).getProcessIdsWithPermission(any(), any());
    }

    @Test
    void listAllByAccessibleForUserShouldReturnEmptyPageWhenUserHasNoScopedAccess() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var pageable = PageRequest.of(0, 10);

        when(permissionService.hasSystemPermission(USER_ID, READ_PERMISSION))
                .thenReturn(false);
        when(permissionService.getDepartmentsWithPermission(USER_ID, READ_PERMISSION))
                .thenReturn(List.of());
        when(repository.getProcessIdsWithPermission(USER_ID, READ_PERMISSION))
                .thenReturn(List.of());
        when(repository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(Page.empty(pageable));

        var result = service.listAllByAccessibleForUser(pageable, USER_ID, null);

        assertTrue(result.isEmpty());
        assertEquals(pageable, result.getPageable());
        var specificationCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(repository).findAll(specificationCaptor.capture(), eq(pageable));
        var builder = mock(CriteriaBuilder.class);
        var denied = mock(Predicate.class);
        when(builder.disjunction()).thenReturn(denied);
        assertSame(denied, specificationCaptor.getValue().toPredicate(mock(Root.class), mock(CriteriaQuery.class), builder));
    }

    @Test
    void listAllByAccessibleForUserShouldScopeByDepartmentsAndExplicitProcessAccess() throws Exception {
        var repository = mock(ProcessRepository.class);
        var processSlugHistoryRepository = mock(ProcessSlugHistoryRepository.class);
        var permissionService = mock(PermissionService.class);
        var service = new ProcessService(repository, processSlugHistoryRepository, permissionService, transactionManager, mock(ProcessInstanceRepository.class), mock(ProcessInstanceService.class), mock(AuditService.class));
        var pageable = PageRequest.of(0, 10);
        var page = Page.<ProcessEntity>empty(pageable);

        when(permissionService.hasSystemPermission(USER_ID, READ_PERMISSION))
                .thenReturn(false);
        when(permissionService.getDepartmentsWithPermission(USER_ID, READ_PERMISSION))
                .thenReturn(List.of(10));
        when(repository.getProcessIdsWithPermission(USER_ID, READ_PERMISSION))
                .thenReturn(List.of(21));
        when(repository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(page);

        var result = service.listAllByAccessibleForUser(pageable, USER_ID, null);

        assertSame(page, result);

        var specificationCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(repository).findAll(specificationCaptor.capture(), eq(pageable));
        assertAccessSpecificationMatchesDepartmentsOrProcesses(specificationCaptor.getValue());
    }

    @Test
    void deleteShouldCheckAllHoldsBeforeDeletingAnyInstance() throws Exception {
        var deletion = new DeletionFixture();
        var first = new ProcessInstanceEntity().setId(1L).setProcessId(7);
        var second = new ProcessInstanceEntity().setId(2L).setProcessId(7).setStatus(ProcessInstanceStatus.Locked);
        when(deletion.instanceRepository.findAllByProcessId(7)).thenReturn(List.of(first, second));

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class, () -> deletion.service.delete(7, deletion.user)).getStatus());
        verify(deletion.instanceService, never()).deleteEntity(any());
        verify(deletion.repository, never()).delete(any(ProcessEntity.class));
    }

    @Test
    void deleteShouldAuditEachInstanceBeforeRemovingItAndThenTheLockedProcess() throws Exception {
        var deletion = new DeletionFixture();
        var first = new ProcessInstanceEntity().setId(1L).setProcessId(7);
        var second = new ProcessInstanceEntity().setId(2L).setProcessId(7);
        when(deletion.instanceRepository.findAllByProcessId(7)).thenReturn(List.of(first, second));

        assertSame(deletion.process, deletion.service.delete(7, deletion.user));

        // Each audit entry is written before its instance's stored files are deleted, and the process goes last.
        var order = inOrder(deletion.auditLogRepository, deletion.instanceService, deletion.repository, deletion.instanceRepository);
        order.verify(deletion.auditLogRepository).save(any(AuditLogEntity.class));
        order.verify(deletion.instanceService).deleteEntity(first);
        order.verify(deletion.auditLogRepository).save(any(AuditLogEntity.class));
        order.verify(deletion.instanceService).deleteEntity(second);
        order.verify(deletion.repository).lockById(7);
        order.verify(deletion.instanceRepository).existsByProcessId(7);
        order.verify(deletion.repository).delete(deletion.process);

        var auditLog = ArgumentCaptor.forClass(AuditLogEntity.class);
        verify(deletion.auditLogRepository, times(2)).save(auditLog.capture());
        assertEquals("user-1", auditLog.getAllValues().get(0).getActorId());
        assertEquals("ProcessInstanceEntity", auditLog.getAllValues().get(0).getEntityType());
        assertEquals("1", auditLog.getAllValues().get(0).getEntityRef());
        assertEquals("Der Vorgang mit der ID „1“ für den Prozess „7“ wurde beim Löschen des Prozesses von der Mitarbeiter:in „Erika Musterfrau“ gelöscht.",
                auditLog.getAllValues().get(0).getMessage());
        // One transaction per instance and one for the process, each committed on its own.
        verify(deletion.transactionManager, times(3)).commit(any(TransactionStatus.class));
        assertTrue(deletion.definitions.stream().allMatch(definition ->
                definition.getIsolationLevel() == TransactionDefinition.ISOLATION_READ_COMMITTED));
    }

    @Test
    void deleteShouldReportAPartialDeletionAndKeepTheProcess() throws Exception {
        var deletion = new DeletionFixture();
        var first = new ProcessInstanceEntity().setId(1L).setProcessId(7);
        var second = new ProcessInstanceEntity().setId(2L).setProcessId(7);
        var third = new ProcessInstanceEntity().setId(3L).setProcessId(7);
        when(deletion.instanceRepository.findAllByProcessId(7)).thenReturn(List.of(first, second, third));
        var storageFailure = new IllegalStateException("Storage is unavailable");
        when(deletion.instanceService.deleteEntity(second)).thenThrow(storageFailure);

        var exception = assertThrows(ResponseException.class, () -> deletion.service.delete(7, deletion.user));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        assertEquals("Der Prozess konnte nicht vollständig gelöscht werden. Bereits gelöscht: 1 von 3 Vorgängen. " +
                "Der Prozess und die übrigen Vorgänge sind noch vorhanden. Bitte versuchen Sie es erneut.", exception.getTitle());
        assertSame(storageFailure, exception.getCause());
        // The removed instance keeps its committed audit entry; the failed one rolls back together with its entry.
        verify(deletion.transactionManager, times(1)).commit(any(TransactionStatus.class));
        verify(deletion.transactionManager, times(1)).rollback(any(TransactionStatus.class));
        verify(deletion.instanceService, never()).deleteEntity(third);
        verify(deletion.repository, never()).delete(any(ProcessEntity.class));
    }

    @Test
    void deleteShouldRefuseTheProcessWhenInstancesArrivedDuringTheDeletion() throws Exception {
        var deletion = new DeletionFixture();
        when(deletion.instanceRepository.findAllByProcessId(7)).thenReturn(List.of());
        when(deletion.instanceRepository.existsByProcessId(7)).thenReturn(true);

        var exception = assertThrows(ResponseException.class, () -> deletion.service.delete(7, deletion.user));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        verify(deletion.repository).lockById(7);
        verify(deletion.repository, never()).delete(any(ProcessEntity.class));
        verify(deletion.transactionManager).rollback(any(TransactionStatus.class));
    }

    private static final class DeletionFixture {
        private final ProcessRepository repository = mock(ProcessRepository.class);
        private final ProcessInstanceRepository instanceRepository = mock(ProcessInstanceRepository.class);
        private final ProcessInstanceService instanceService = mock(ProcessInstanceService.class);
        private final AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
        private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        private final List<TransactionDefinition> definitions = new ArrayList<>();
        private final ProcessEntity process = new ProcessEntity().setId(7);
        private final UserEntity user = new UserEntity().setId("user-1").setFullName("Erika Musterfrau");
        private final ProcessService service;

        private DeletionFixture() {
            when(transactionManager.getTransaction(any())).thenAnswer(invocation -> {
                definitions.add(invocation.getArgument(0));
                return new SimpleTransactionStatus();
            });
            when(auditLogRepository.save(any(AuditLogEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(repository.findById(7)).thenReturn(Optional.of(process));
            when(repository.lockById(7)).thenReturn(Optional.of(7));
            var auditService = new AuditService(new AuditLogService(auditLogRepository, mock(UserRepository.class)));
            service = new ProcessService(repository, mock(ProcessSlugHistoryRepository.class), mock(PermissionService.class),
                    transactionManager, instanceRepository, instanceService, auditService);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void assertAccessSpecificationMatchesDepartmentsOrProcesses(Specification specification) {
        Root<ProcessEntity> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder criteriaBuilder = mock(CriteriaBuilder.class);
        Path departmentIdPath = mock(Path.class);
        Path processIdPath = mock(Path.class);
        Predicate departmentPredicate = mock(Predicate.class);
        Predicate processPredicate = mock(Predicate.class);
        Predicate accessPredicate = mock(Predicate.class);

        when(root.get("departmentId")).thenReturn(departmentIdPath);
        when(root.get("id")).thenReturn(processIdPath);
        when(departmentIdPath.in(List.of(10))).thenReturn(departmentPredicate);
        when(processIdPath.in(List.of(21))).thenReturn(processPredicate);
        when(criteriaBuilder.or(any(Predicate[].class))).thenReturn(accessPredicate);

        assertSame(accessPredicate, specification.toPredicate(root, query, criteriaBuilder));

        var predicateCaptor = ArgumentCaptor.forClass(Predicate[].class);
        verify(criteriaBuilder).or(predicateCaptor.capture());
        assertArrayEquals(
                new Predicate[]{departmentPredicate, processPredicate},
                predicateCaptor.getValue()
        );
    }
}
