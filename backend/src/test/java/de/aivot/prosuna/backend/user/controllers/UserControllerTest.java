package de.aivot.prosuna.backend.user.controllers;

import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.permissions.UserPermissionProvider;
import de.aivot.prosuna.backend.user.services.KeyCloakApiService;
import de.aivot.prosuna.backend.user.services.UserProvisioningService;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserControllerTest {
    private final UserService userService = mock(UserService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final ScopedAuditService scopedAuditService = mock(ScopedAuditService.class);
    private final UserController controller = new UserController(
            auditService(scopedAuditService),
            userService,
            mock(UserProvisioningService.class),
            mock(KeyCloakApiService.class),
            permissionService
    );

    @BeforeEach
    void setup() throws ResponseException {
        when(userService.fromJWT(null)).thenReturn(Optional.of(new UserEntity().setId("staff")));
        when(scopedAuditService.create()).thenAnswer(invocation -> AuditLogPayload.create(scopedAuditService));
    }

    @Test
    void deleteRequiresUserDeleteAlsoForTheOwnAccount() throws ResponseException {
        doThrow(ResponseException.forbidden()).when(permissionService)
                .requireSystemPermission("staff", UserPermissionProvider.USER_DELETE);

        var exception = assertThrows(ResponseException.class, () -> controller.delete(null, "staff"));

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
        verify(userService, never()).delete(any());
        verify(scopedAuditService, never()).addAuditEntry(any());
    }

    @Test
    void deleteLogsTheMaskedDataOfTheDeletedAccount() throws ResponseException {
        var deletedUser = new UserEntity()
                .setId("user-2")
                .setEmail("max@example.org")
                .setFirstName("Max")
                .setLastName("Mustermann");
        deletedUser.clearPersonalData();
        when(userService.delete("user-2")).thenReturn(deletedUser);

        controller.delete(null, "user-2");

        verify(permissionService).requireSystemPermission("staff", UserPermissionProvider.USER_DELETE);
        var entry = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(scopedAuditService).addAuditEntry(entry.capture());
        assertEquals("m******@example.org", entry.getValue().getMetadata().get("email"));
        assertEquals("M******", entry.getValue().getMetadata().get("firstName"));
        assertEquals("M******", entry.getValue().getMetadata().get("lastName"));
        assertFalse(entry.getValue().getMessage().contains("max@example.org"));
    }

    private static AuditService auditService(ScopedAuditService scopedAuditService) {
        var auditService = mock(AuditService.class);
        when(auditService.createScopedAuditService(UserController.class, "Mitarbeiter:innen")).thenReturn(scopedAuditService);
        return auditService;
    }

    @Test
    void updateKeepsTheConflictOfAnOutdatedLockVersion() throws ResponseException {
        var conflict = ResponseException.conflict(LockVersioned.CONFLICT_MESSAGE);
        when(userService.update(eq("staff"), any())).thenThrow(conflict);

        assertSame(conflict, assertThrows(ResponseException.class, () -> controller.update(null, "staff", new UserEntity())));
    }

    @Test
    void updatePassesAConcurrentCommitToTheConflictHandler() throws ResponseException {
        var conflict = new ObjectOptimisticLockingFailureException(UserEntity.class, "staff");
        when(userService.update(eq("staff"), any())).thenThrow(conflict);

        assertSame(conflict, assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> controller.update(null, "staff", new UserEntity())));
    }

    @Test
    void updatePassesASerializationFailureToTheConflictHandler() throws ResponseException {
        var conflict = new CannotAcquireLockException("could not serialize access due to concurrent update");
        when(userService.update(eq("staff"), any())).thenThrow(conflict);

        assertSame(conflict, assertThrows(CannotAcquireLockException.class,
                () -> controller.update(null, "staff", new UserEntity())));
    }

    @Test
    void updateReportsOtherFailuresAsBadRequest() throws ResponseException {
        when(userService.update(eq("staff"), any())).thenThrow(ResponseException.notFound());

        var exception = assertThrows(ResponseException.class, () -> controller.update(null, "staff", new UserEntity()));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
    }
}
