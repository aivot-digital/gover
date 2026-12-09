package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.models.KeycloakUser;
import de.aivot.prosuna.backend.user.permissions.UserPermissionProvider;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserServiceTest {
    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void importUserFromKeycloakShouldAssignResolvedSystemRole() throws ResponseException {
        var keycloakApiService = mock(KeyCloakApiService.class);
        var importedUserSystemRoleService = mock(ImportedUserSystemRoleService.class);
        var permissionService = mock(PermissionService.class);
        var processInstanceTaskRepository = mock(ProcessInstanceTaskRepository.class);
        var userRepository = mock(UserRepository.class);

        when(keycloakApiService.retrieveUser("user-1"))
                .thenReturn(Optional.of(new KeycloakUser()
                        .setId("user-1")
                        .setEmail("user@example.org")
                        .setFirstName("Max")
                        .setLastName("Mustermann")
                        .setEnabled(true)
                        .setEmailVerified(true)));
        when(importedUserSystemRoleService.resolveSystemRoleId("user@example.org", null))
                .thenReturn(new ImportedUserSystemRoleService.ImportedUserSystemRoleResolution(3, false));
        when(userRepository.save(any(UserEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var service = new UserService(
                keycloakApiService,
                importedUserSystemRoleService,
                permissionService,
                mock(ProcessInstanceRepository.class),
                processInstanceTaskRepository,
                mock(UserPurgeService.class),
                userRepository
        );

        var importedUser = service.importUserFromKeycloak("user-1");

        assertTrue(importedUser.isPresent());
        assertEquals(3, importedUser.get().getSystemRoleId());
        assertEquals("user@example.org", importedUser.get().getEmail());
    }

    @Test
    void performUpdateShouldKeepAdministrativeFieldsWithoutUserUpdatePermission() throws ResponseException {
        var fixture = createUpdateFixture(false);

        var result = fixture.service().performUpdate("user-2", fixture.update(), fixture.existing());

        assertTrue(result.getEnabled());
        assertEquals(1, result.getSystemRoleId());
        verify(fixture.permissionService())
                .hasSystemPermission(fixture.jwt(), UserPermissionProvider.USER_UPDATE);
    }

    @Test
    void performUpdateShouldChangeAdministrativeFieldsWithUserUpdatePermission() throws ResponseException {
        var fixture = createUpdateFixture(true);

        var result = fixture.service().performUpdate("user-2", fixture.update(), fixture.existing());

        assertFalse(result.getEnabled());
        assertEquals(2, result.getSystemRoleId());
        verify(fixture.permissionService())
                .hasSystemPermission(fixture.jwt(), UserPermissionProvider.USER_UPDATE);
    }

    @Test
    void performDeletePurgesTheAccountBeforeDeletingItInKeycloak() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("user-2", 2));

        fixture.service().performDelete(fixture.user());

        var order = inOrder(fixture.userPurgeService(), fixture.keycloakApiService());
        order.verify(fixture.userPurgeService()).purge(fixture.user());
        order.verify(fixture.keycloakApiService()).deleteUser("user-2");
    }

    @Test
    void performDeleteRejectsAccountsWithOpenTasks() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("user-2", 2));
        when(fixture.processInstanceTaskRepository().countByAssignedUserIdAndStatusIn(anyString(), anyCollection()))
                .thenReturn(1L);

        assertNothingDeleted(fixture, "Das Konto kann nicht gelöscht werden, da noch nicht abgeschlossene Aufgaben zugewiesen sind.");
    }

    @Test
    void performDeleteRejectsAccountsWithOpenCases() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("user-2", 2));
        when(fixture.processInstanceRepository().countByAssignedUserIdAndStatusIn(anyString(), anyCollection()))
                .thenReturn(1L);

        assertNothingDeleted(fixture, "Das Konto kann nicht gelöscht werden, da noch nicht abgeschlossene Vorgänge zugewiesen sind.");
    }

    @Test
    void performDeleteRejectsExampleRecords() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("00000000-0000-0000-0000-000000000001", 2));

        assertNothingDeleted(fixture, "Beispieldatensätze können nicht gelöscht werden.");
    }

    @Test
    void performDeleteRejectsTheLastActiveAccountWithTheMostPrivilegedRole() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("user-2", 1));

        assertNothingDeleted(fixture, "Das Konto kann nicht gelöscht werden, da es das letzte aktive Konto mit der Systemrolle mit der höchsten Berechtigungsstufe ist.");
    }

    @Test
    void performDeleteAllowsTheMostPrivilegedRoleWhenAnotherActiveAccountHasIt() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("user-2", 1));
        when(fixture.userRepository().existsBySystemRoleIdAndIdNotAndEnabledTrueAndDeletedInIdpFalse(1, "user-2"))
                .thenReturn(true);

        fixture.service().performDelete(fixture.user());

        verify(fixture.userPurgeService()).purge(fixture.user());
        verify(fixture.keycloakApiService()).deleteUser("user-2");
    }

    @Test
    void deleteRollsBackThePurgeWhenKeycloakFails() throws Exception {
        var fixture = createDeleteFixture(activeUser("user-2", 2));
        var keycloakFailure = ResponseException.internalServerError("Das Konto konnte beim Identitätsanbieter nicht gelöscht werden.");
        doThrow(keycloakFailure).when(fixture.keycloakApiService()).deleteUser("user-2");

        var exception = assertThrows(ResponseException.class, () -> fixture.service().performDelete(fixture.user()));

        assertSame(keycloakFailure, exception);
        // ResponseException is checked, so without this rule the transaction would commit the purge.
        var transactional = UserService.class.getMethod("delete", String.class).getAnnotation(Transactional.class);
        assertArrayEquals(new Class<?>[]{ResponseException.class}, transactional.rollbackFor());
    }

    @Test
    void fromJwtRejectsDeletedAndDisabledAccounts() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("user-1", 2));
        var jwt = new Jwt("token-value", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"), Map.of("sub", "user-1"));

        when(fixture.userRepository().findById("user-1")).thenReturn(Optional.of(activeUser("user-1", 2)));
        assertTrue(fixture.service().fromJWT(jwt).isPresent());

        when(fixture.userRepository().findById("user-1")).thenReturn(Optional.of(activeUser("user-1", 2).setDeletedInIdp(true)));
        assertTrue(fixture.service().fromJWT(jwt).isEmpty());

        when(fixture.userRepository().findById("user-1")).thenReturn(Optional.of(activeUser("user-1", 2).setEnabled(false)));
        assertTrue(fixture.service().fromJWT(jwt).isEmpty());

        verifyNoInteractions(fixture.keycloakApiService());
    }

    @Test
    void fromJwtImportsButRejectsAccountsDisabledInKeycloak() throws ResponseException {
        var fixture = createDeleteFixture(activeUser("user-1", 2));
        var jwt = new Jwt("token-value", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"), Map.of("sub", "user-1"));
        var keycloakUser = new KeycloakUser()
                .setId("user-1")
                .setEmail("user@example.org")
                .setEmailVerified(true);

        when(fixture.userRepository().findById("user-1")).thenReturn(Optional.empty());
        when(fixture.importedUserSystemRoleService().resolveSystemRoleId("user@example.org", null))
                .thenReturn(new ImportedUserSystemRoleService.ImportedUserSystemRoleResolution(3, false));

        when(fixture.keycloakApiService().retrieveUser("user-1")).thenReturn(Optional.of(keycloakUser.setEnabled(false)));
        assertTrue(fixture.service().fromJWT(jwt).isEmpty());
        verify(fixture.userRepository()).save(any(UserEntity.class));

        when(fixture.keycloakApiService().retrieveUser("user-1")).thenReturn(Optional.of(keycloakUser.setEnabled(true)));
        assertTrue(fixture.service().fromJWT(jwt).isPresent());
    }

    private static void assertNothingDeleted(DeleteFixture fixture, String expectedMessage) throws ResponseException {
        var exception = assertThrows(ResponseException.class, () -> fixture.service().performDelete(fixture.user()));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(expectedMessage, exception.getTitle());
        verify(fixture.userPurgeService(), never()).purge(any());
        verify(fixture.keycloakApiService(), never()).deleteUser(any());
    }

    private static UserEntity activeUser(String id, Integer systemRoleId) {
        return new UserEntity()
                .setId(id)
                .setEmail("user@example.org")
                .setFirstName("Max")
                .setLastName("Mustermann")
                .setEnabled(true)
                .setVerified(true)
                .setDeletedInIdp(false)
                .setSystemRoleId(systemRoleId);
    }

    private DeleteFixture createDeleteFixture(UserEntity user) throws ResponseException {
        var keycloakApiService = mock(KeyCloakApiService.class);
        var importedUserSystemRoleService = mock(ImportedUserSystemRoleService.class);
        var processInstanceRepository = mock(ProcessInstanceRepository.class);
        var processInstanceTaskRepository = mock(ProcessInstanceTaskRepository.class);
        var userPurgeService = mock(UserPurgeService.class);
        var userRepository = mock(UserRepository.class);

        when(importedUserSystemRoleService.getMostPrivilegedSystemRoleId()).thenReturn(1);

        return new DeleteFixture(
                new UserService(
                        keycloakApiService,
                        importedUserSystemRoleService,
                        mock(PermissionService.class),
                        processInstanceRepository,
                        processInstanceTaskRepository,
                        userPurgeService,
                        userRepository
                ),
                user,
                keycloakApiService,
                processInstanceRepository,
                processInstanceTaskRepository,
                userPurgeService,
                userRepository,
                importedUserSystemRoleService
        );
    }

    private record DeleteFixture(
            UserService service,
            UserEntity user,
            KeyCloakApiService keycloakApiService,
            ProcessInstanceRepository processInstanceRepository,
            ProcessInstanceTaskRepository processInstanceTaskRepository,
            UserPurgeService userPurgeService,
            UserRepository userRepository,
            ImportedUserSystemRoleService importedUserSystemRoleService
    ) {
    }

    private UpdateFixture createUpdateFixture(boolean hasUserUpdatePermission) throws ResponseException {
        var keycloakApiService = mock(KeyCloakApiService.class);
        var importedUserSystemRoleService = mock(ImportedUserSystemRoleService.class);
        var permissionService = mock(PermissionService.class);
        var processInstanceTaskRepository = mock(ProcessInstanceTaskRepository.class);
        var userRepository = mock(UserRepository.class);
        var jwt = new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", "user-1")
        );
        var authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);

        var existing = new UserEntity()
                .setId("user-2")
                .setEmail("old@example.org")
                .setFirstName("Old")
                .setLastName("Name")
                .setEnabled(true)
                .setVerified(true)
                .setDeletedInIdp(false)
                .setSystemRoleId(1);
        var update = new UserEntity()
                .setId("user-2")
                .setEmail("new@example.org")
                .setFirstName("New")
                .setLastName("Name")
                .setEnabled(false)
                .setVerified(true)
                .setDeletedInIdp(false)
                .setSystemRoleId(2);

        when(permissionService.hasSystemPermission(jwt, UserPermissionProvider.USER_UPDATE))
                .thenReturn(hasUserUpdatePermission);
        when(keycloakApiService.updateUser(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1));
        when(userRepository.save(any(UserEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        return new UpdateFixture(
                new UserService(
                        keycloakApiService,
                        importedUserSystemRoleService,
                        permissionService,
                        mock(ProcessInstanceRepository.class),
                        processInstanceTaskRepository,
                        mock(UserPurgeService.class),
                        userRepository
                ),
                permissionService,
                jwt,
                existing,
                update
        );
    }

    private record UpdateFixture(
            UserService service,
            PermissionService permissionService,
            Jwt jwt,
            UserEntity existing,
            UserEntity update
    ) {
    }
}
