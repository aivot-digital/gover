package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.models.KeycloakUser;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.ImportedUserSystemRoleService;
import de.aivot.prosuna.backend.user.services.KeyCloakApiService;
import de.aivot.prosuna.backend.user.services.UserSyncService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserSyncServiceTest {
    @Test
    void syncUsersShouldPersistRoleAssignmentEvenIfOnlySystemRoleChanged() throws ResponseException {
        var auditService = mock(AuditService.class);
        var scopedAuditService = mock(ScopedAuditService.class);
        var auditLogPayload = mock(AuditLogPayload.class);
        when(auditService.createScopedAuditService(UserSyncService.class, "Mitarbeiter:innen")).thenReturn(scopedAuditService);
        when(scopedAuditService.create()).thenReturn(auditLogPayload);
        when(auditLogPayload.withSystem()).thenReturn(auditLogPayload);
        when(auditLogPayload.setTriggerType(anyString())).thenReturn(auditLogPayload);
        when(auditLogPayload.setMessage(anyString())).thenReturn(auditLogPayload);
        when(auditLogPayload.setMetadata(anyMap())).thenReturn(auditLogPayload);

        var userRepository = mock(UserRepository.class);
        var keycloakApiService = mock(KeyCloakApiService.class);
        var importedUserSystemRoleService = mock(ImportedUserSystemRoleService.class);

        var existingUser = new UserEntity()
                .setId("user-1")
                .setEmail("user@example.org")
                .setFirstName("Max")
                .setLastName("Mustermann")
                .setEnabled(true)
                .setVerified(true)
                .setDeletedInIdp(false)
                .setSystemRoleId(null);

        var keycloakUser = new KeycloakUser()
                .setId("user-1")
                .setEmail("user@example.org")
                .setFirstName("Max")
                .setLastName("Mustermann")
                .setEnabled(true)
                .setEmailVerified(true);

        when(importedUserSystemRoleService.getDefaultSystemRoleId()).thenReturn(3);
        when(importedUserSystemRoleService.getMostPrivilegedSystemRoleId()).thenReturn(1);
        when(importedUserSystemRoleService.hasActiveUserWithMostPrivilegedRole(1)).thenReturn(true);
        when(importedUserSystemRoleService.resolveSystemRoleId("user@example.org", null, 3, 1, true))
                .thenReturn(new ImportedUserSystemRoleService.ImportedUserSystemRoleResolution(3, false));

        when(userRepository.findAll()).thenReturn(List.of(existingUser));
        when(userRepository.findById("user-1")).thenReturn(Optional.of(existingUser));
        when(keycloakApiService.listUsers()).thenReturn(List.of(keycloakUser));
        when(userRepository.save(any(UserEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var meterRegistry = new SimpleMeterRegistry();
        var service = new UserSyncService(
                auditService,
                userRepository,
                keycloakApiService,
                importedUserSystemRoleService,
                mock(UserPurgeService.class),
                meterRegistry
        );

        service.syncUsers();

        assertEquals(1, meterRegistry.counter("prosuna.sync.runs", "type", "user", "outcome", "success").count());

        var captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userRepository).save(captor.capture());
        assertEquals(3, captor.getValue().getSystemRoleId());
        assertEquals("user-1", captor.getValue().getId());
    }

    @Test
    void syncUsersShouldPurgeOnlyAccountsKeycloakConfirmsAsDeleted() throws ResponseException {
        var auditService = mock(AuditService.class);
        var scopedAuditService = mock(ScopedAuditService.class);
        var auditLogPayload = mock(AuditLogPayload.class, RETURNS_SELF);
        when(auditService.createScopedAuditService(UserSyncService.class, "Mitarbeiter:innen")).thenReturn(scopedAuditService);
        when(scopedAuditService.create()).thenReturn(auditLogPayload);

        var userRepository = mock(UserRepository.class);
        var keycloakApiService = mock(KeyCloakApiService.class);
        var importedUserSystemRoleService = mock(ImportedUserSystemRoleService.class);
        var userPurgeService = mock(UserPurgeService.class);

        var removedUser = new UserEntity()
                .setId("user-1")
                .setEmail("user@example.org")
                .setEnabled(true)
                .setDeletedInIdp(false);
        var alreadyPurgedUser = new UserEntity()
                .setId("user-2")
                .setEmail("e******@example.org")
                .setEnabled(false)
                .setDeletedInIdp(true);
        // Beyond the capped user list, but still present in Keycloak.
        var unlistedUser = new UserEntity()
                .setId("user-3")
                .setEmail("unlisted@example.org")
                .setEnabled(true)
                .setDeletedInIdp(false);

        when(importedUserSystemRoleService.getDefaultSystemRoleId()).thenReturn(3);
        when(importedUserSystemRoleService.getMostPrivilegedSystemRoleId()).thenReturn(1);
        when(userRepository.findAll()).thenReturn(List.of(removedUser, alreadyPurgedUser, unlistedUser));
        when(keycloakApiService.listUsers()).thenReturn(List.of());
        when(keycloakApiService.retrieveUser("user-1")).thenReturn(Optional.empty());
        when(keycloakApiService.retrieveUser("user-3")).thenReturn(Optional.of(new KeycloakUser().setId("user-3")));
        doAnswer(invocation -> {
            invocation.<UserEntity>getArgument(0).clearPersonalData();
            return null;
        }).when(userPurgeService).purge(any());

        new UserSyncService(
                auditService,
                userRepository,
                keycloakApiService,
                importedUserSystemRoleService,
                userPurgeService,
                new SimpleMeterRegistry()
        ).syncUsers();

        verify(userPurgeService).purge(removedUser);
        verify(userPurgeService, never()).purge(alreadyPurgedUser);
        verify(userPurgeService, never()).purge(unlistedUser);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(auditLogPayload).setMetadata(metadata.capture());
        var syncedUsers = (List<?>) metadata.getValue().get("syncedUsers");
        assertEquals(1, syncedUsers.size());
        assertEquals("u******@example.org", ((Map<?, ?>) syncedUsers.getFirst()).get("email"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void syncUsersShouldPurgeAccountsDeletedInKeycloakOnlyWithoutOpenWork(boolean openTasks) throws ResponseException {
        var auditService = mock(AuditService.class);
        var scopedAuditService = mock(ScopedAuditService.class);
        var auditLogPayload = mock(AuditLogPayload.class, RETURNS_SELF);
        when(auditService.createScopedAuditService(UserSyncService.class, "Mitarbeiter:innen")).thenReturn(scopedAuditService);
        when(scopedAuditService.create()).thenReturn(auditLogPayload);

        var userRepository = mock(UserRepository.class);
        var keycloakApiService = mock(KeyCloakApiService.class);
        var userPurgeService = mock(UserPurgeService.class);

        var removedUser = new UserEntity()
                .setId("user-1")
                .setEmail("user@example.org")
                .setEnabled(true)
                .setDeletedInIdp(false);

        when(userRepository.findAll()).thenReturn(List.of(removedUser));
        when(keycloakApiService.listUsers()).thenReturn(List.of());
        when(keycloakApiService.retrieveUser("user-1")).thenReturn(Optional.empty());
        when(userPurgeService.hasOpenTasks("user-1")).thenReturn(openTasks);
        when(userPurgeService.hasOpenInstances("user-1")).thenReturn(!openTasks);
        when(userPurgeService.revokeAccess(removedUser)).thenReturn(true, false);

        var service = new UserSyncService(
                auditService,
                userRepository,
                keycloakApiService,
                mock(ImportedUserSystemRoleService.class),
                userPurgeService,
                new SimpleMeterRegistry()
        );

        service.syncUsers();
        service.syncUsers();

        verify(userPurgeService, times(2)).revokeAccess(removedUser);
        verify(userPurgeService, never()).purge(any());

        // Only the run that revoked the access is logged, without the email address.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(auditLogPayload).setMetadata(metadata.capture());
        assertEquals(1, metadata.getValue().get("accessRevokedCount"));
        assertEquals(0, metadata.getValue().get("deletedInIdpCount"));
        assertEquals(
                List.of(Map.of("userId", "user-1", "enabled", false, "deletedInIdp", false, "action", "access_revoked")),
                metadata.getValue().get("syncedUsers")
        );

        when(userPurgeService.hasOpenTasks("user-1")).thenReturn(false);
        when(userPurgeService.hasOpenInstances("user-1")).thenReturn(false);
        service.syncUsers();

        verify(userPurgeService).purge(removedUser);
    }

    // An account that is not marked as deleted yet lost its access and waits for its open work to be reassigned.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void syncUsersShouldRestoreDeletedAccountsOnlyIfKeycloakStillHasThem(boolean deletedInIdp) throws ResponseException {
        var auditService = mock(AuditService.class);
        var scopedAuditService = mock(ScopedAuditService.class);
        when(auditService.createScopedAuditService(UserSyncService.class, "Mitarbeiter:innen")).thenReturn(scopedAuditService);
        when(scopedAuditService.create()).thenReturn(mock(AuditLogPayload.class, RETURNS_SELF));

        var userRepository = mock(UserRepository.class);
        var keycloakApiService = mock(KeyCloakApiService.class);
        var importedUserSystemRoleService = mock(ImportedUserSystemRoleService.class);
        var userPurgeService = mock(UserPurgeService.class);

        // Deleted after the sync loaded the Keycloak list, which still contains it.
        var deletedUser = new UserEntity()
                .setId("user-1")
                .setEmail("u******@example.org")
                .setEnabled(false)
                .setDeletedInIdp(deletedInIdp);
        // Marked as deleted earlier, but still present in Keycloak.
        var returnedUser = new UserEntity()
                .setId("user-2")
                .setEmail("r******@example.org")
                .setEnabled(false)
                .setDeletedInIdp(deletedInIdp);
        // Only disabled in Keycloak, so it needs no extra request.
        var disabledUser = new UserEntity()
                .setId("user-3")
                .setEmail("disabled@example.org")
                .setEnabled(false)
                .setVerified(true)
                .setDeletedInIdp(false)
                .setSystemRoleId(3);

        when(userRepository.findAll()).thenReturn(List.of());
        when(userRepository.findById("user-1")).thenReturn(Optional.of(deletedUser));
        when(userRepository.findById("user-2")).thenReturn(Optional.of(returnedUser));
        when(userRepository.findById("user-3")).thenReturn(Optional.of(disabledUser));
        when(keycloakApiService.listUsers()).thenReturn(List.of(
                new KeycloakUser().setId("user-1").setEmail("user@example.org").setEnabled(true).setEmailVerified(true),
                new KeycloakUser().setId("user-2").setEmail("returned@example.org").setEnabled(true).setEmailVerified(true),
                new KeycloakUser().setId("user-3").setEmail("disabled@example.org").setEnabled(false).setEmailVerified(true)
        ));
        when(keycloakApiService.retrieveUser("user-1")).thenReturn(Optional.empty());
        when(keycloakApiService.retrieveUser("user-2")).thenReturn(Optional.of(new KeycloakUser().setId("user-2")));
        when(importedUserSystemRoleService.resolveSystemRoleId(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(new ImportedUserSystemRoleService.ImportedUserSystemRoleResolution(3, false));
        when(userRepository.save(any(UserEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        new UserSyncService(
                auditService,
                userRepository,
                keycloakApiService,
                importedUserSystemRoleService,
                userPurgeService,
                new SimpleMeterRegistry()
        ).syncUsers();

        verify(userRepository, never()).save(deletedUser);
        assertEquals(false, deletedUser.getEnabled());
        assertEquals(deletedInIdp, deletedUser.getDeletedInIdp());
        assertEquals("u******@example.org", deletedUser.getEmail());
        assertNull(deletedUser.getSystemRoleId());
        verify(userRepository).save(returnedUser);
        assertEquals(true, returnedUser.getEnabled());
        assertEquals(3, returnedUser.getSystemRoleId());
        assertEquals(false, returnedUser.getDeletedInIdp());
        assertEquals("returned@example.org", returnedUser.getEmail());
        verify(keycloakApiService, never()).retrieveUser("user-3");
        verify(userPurgeService, never()).purge(any());
    }
}
