package de.aivot.prosuna.backend.department.controllers;

import de.aivot.prosuna.backend.audit.enums.AuditAction;
import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.permissions.DepartmentPermissionProvider;
import de.aivot.prosuna.backend.department.repositories.DepartmentRepository;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DepartmentControllerTest {
    private static final int DEPARTMENT_ID = 42;
    private static final int SUB_DEPARTMENT_ID = 43;

    private final DepartmentService departmentService = mock(DepartmentService.class);
    private final DepartmentRepository departmentRepository = mock(DepartmentRepository.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final UserService userService = mock(UserService.class);
    private final ScopedAuditService scopedAuditService = mock(ScopedAuditService.class);
    private final DepartmentController controller = new DepartmentController(
            auditService(scopedAuditService),
            departmentService,
            departmentRepository,
            permissionService,
            userService
    );

    @BeforeEach
    void setup() throws ResponseException {
        when(userService.fromJWT(null)).thenReturn(Optional.of(
                new UserEntity().setId("staff").setFirstName("Kim").setLastName("Muster")
        ));
        when(scopedAuditService.create()).thenAnswer(invocation -> AuditLogPayload.create(scopedAuditService));
        when(departmentRepository.findById(DEPARTMENT_ID)).thenReturn(Optional.of(department()));
    }

    @Test
    void deleteLogsTheDeletionAndTheMoveOfEachSubDepartment() throws ResponseException {
        var subDepartmentBefore = subDepartment().setParentDepartmentId(DEPARTMENT_ID);
        var subDepartmentAfter = subDepartment().setImprint("Geerbtes Impressum");
        when(departmentRepository.findAllByParentDepartmentId(DEPARTMENT_ID)).thenReturn(List.of(subDepartmentBefore));
        when(departmentRepository.findById(SUB_DEPARTMENT_ID)).thenReturn(Optional.of(subDepartmentAfter));

        controller.delete(null, DEPARTMENT_ID);

        verify(departmentService).delete(DEPARTMENT_ID);
        var entries = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(scopedAuditService, times(2)).addAuditEntry(entries.capture());

        var deletion = entries.getAllValues().get(0);
        assertEquals(AuditAction.Delete.name(), deletion.getTriggerType());
        assertEquals(String.valueOf(DEPARTMENT_ID), deletion.getEntityRef());

        var move = entries.getAllValues().get(1);
        assertEquals(AuditAction.Update.name(), move.getTriggerType());
        assertEquals(String.valueOf(SUB_DEPARTMENT_ID), move.getEntityRef());
        assertTrue(move.getMessage().contains("auf die höchste Ebene verschoben"));
        assertTrue(move.getMessage().contains("Beschaffung"));
        assertTrue(move.getDiff().containsKey("parentDepartmentId"));
        assertTrue(move.getDiff().containsKey("imprint"));
    }

    @Test
    void deleteLogsNothingWhenTheDeletionIsRejected() throws ResponseException {
        var rejection = ResponseException.conflict("Die Organisationseinheit verwaltet noch Prozesse.");
        when(departmentRepository.findAllByParentDepartmentId(DEPARTMENT_ID)).thenReturn(List.of(subDepartment()));
        when(departmentService.delete(DEPARTMENT_ID)).thenThrow(rejection);

        assertSame(rejection, assertThrows(ResponseException.class, () -> controller.delete(null, DEPARTMENT_ID)));

        verify(scopedAuditService, never()).addAuditEntry(any());
    }

    @Test
    void deleteRequiresThePermissionForTheDepartment() throws ResponseException {
        doThrow(ResponseException.forbidden()).when(permissionService)
                .requireDepartmentPermission("staff", DEPARTMENT_ID, DepartmentPermissionProvider.DEPARTMENT_DELETE);

        var exception = assertThrows(ResponseException.class, () -> controller.delete(null, DEPARTMENT_ID));

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
        verify(departmentService, never()).delete(any());
        verify(scopedAuditService, never()).addAuditEntry(any());
    }

    @Test
    void deletionCheckReturnsTheNumberOfAllManagedProcesses() throws ResponseException {
        when(departmentRepository.existsById(DEPARTMENT_ID)).thenReturn(true);
        when(departmentService.countManagedProcesses(DEPARTMENT_ID)).thenReturn(3L);

        var response = controller.checkDeletion(null, DEPARTMENT_ID);

        assertEquals(3L, response.managedProcessCount());
        verify(permissionService)
                .requireDepartmentPermission("staff", DEPARTMENT_ID, DepartmentPermissionProvider.DEPARTMENT_DELETE);
    }

    @Test
    void deletionCheckIsLimitedToAccountsThatMayDeleteTheDepartment() throws ResponseException {
        // A grant for another department or a system permission is resolved by the permission service; a missing
        // grant for this department must keep the count private.
        doThrow(ResponseException.forbidden()).when(permissionService)
                .requireDepartmentPermission("staff", DEPARTMENT_ID, DepartmentPermissionProvider.DEPARTMENT_DELETE);

        var exception = assertThrows(ResponseException.class, () -> controller.checkDeletion(null, DEPARTMENT_ID));

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
        verify(departmentService, never()).countManagedProcesses(any());
    }

    @Test
    void deletionCheckReportsAMissingDepartment() {
        when(departmentRepository.existsById(DEPARTMENT_ID)).thenReturn(false);

        var exception = assertThrows(ResponseException.class, () -> controller.checkDeletion(null, DEPARTMENT_ID));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
    }

    private static DepartmentEntity department() {
        return new DepartmentEntity()
                .setId(DEPARTMENT_ID)
                .setName("Beschaffung")
                .setDepth(0);
    }

    private static DepartmentEntity subDepartment() {
        return new DepartmentEntity()
                .setId(SUB_DEPARTMENT_ID)
                .setName("Einkauf")
                .setDepth(1);
    }

    private static AuditService auditService(ScopedAuditService scopedAuditService) {
        var auditService = mock(AuditService.class);
        when(auditService.createScopedAuditService(DepartmentController.class, "Organisationseinheiten")).thenReturn(scopedAuditService);
        return auditService;
    }
}
