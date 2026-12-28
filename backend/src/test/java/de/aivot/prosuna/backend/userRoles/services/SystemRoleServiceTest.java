package de.aivot.prosuna.backend.userRoles.services;

import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.department.permissions.DepartmentPermissionProvider;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.permissions.PermissionSetPermissionProvider;
import de.aivot.prosuna.backend.user.configs.DefaultUserSystemRoleSystemConfigDefinition;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.userRoles.configs.MostPrivilegedSystemRoleSystemConfigDefinition;
import de.aivot.prosuna.backend.userRoles.entities.SystemRoleEntity;
import de.aivot.prosuna.backend.userRoles.repositories.SystemRoleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SystemRoleServiceTest {
    private static SystemRoleService createService(SystemRoleRepository repository,
                                                   SystemConfigService systemConfigService,
                                                   UserRepository userRepository) {
        return new SystemRoleService(repository, systemConfigService, userRepository, List.of(
                new DepartmentPermissionProvider(),
                new PermissionSetPermissionProvider()
        ));
    }

    private static void mockConfiguredSystemRoles(SystemConfigService systemConfigService,
                                                  int defaultSystemRoleId,
                                                  int mostPrivilegedSystemRoleId) throws ResponseException {
        when(systemConfigService.retrieve(DefaultUserSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(new SystemConfigEntity()
                        .setKey(DefaultUserSystemRoleSystemConfigDefinition.KEY)
                        .setValue(String.valueOf(defaultSystemRoleId))
                        .setPublicConfig(false));
        when(systemConfigService.retrieve(MostPrivilegedSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(new SystemConfigEntity()
                        .setKey(MostPrivilegedSystemRoleSystemConfigDefinition.KEY)
                        .setValue(String.valueOf(mostPrivilegedSystemRoleId))
                        .setPublicConfig(false));
    }

    @Test
    void performDeleteShouldRejectDeletingRoleWithAssignedUsersWithoutReplacement() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var systemConfigService = mock(SystemConfigService.class);
        var userRepository = mock(UserRepository.class);

        mockConfiguredSystemRoles(systemConfigService, 3, 1);
        when(userRepository.existsBySystemRoleId(4)).thenReturn(true);

        var service = createService(repository, systemConfigService, userRepository);
        var entity = new SystemRoleEntity()
                .setId(4)
                .setName("Sachbearbeitung")
                .setPermissions(List.of());

        var exception = assertThrows(ResponseException.class, () -> service.performDelete(entity));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(
                "Bitte wählen Sie eine Ersatz-Systemrolle aus, damit vorhandene Mitarbeiter:innen und Systemeinstellungen migriert werden können.",
                exception.getTitle()
        );
        verify(repository, never()).delete(entity);
    }

    @Test
    void deleteAndMigrateUsersShouldDeleteUnusedNonDefaultRoleWithoutReplacement() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var systemConfigService = mock(SystemConfigService.class);
        var userRepository = mock(UserRepository.class);

        mockConfiguredSystemRoles(systemConfigService, 3, 1);
        when(userRepository.existsBySystemRoleId(4)).thenReturn(false);
        when(userRepository.findAllBySystemRoleIdOrderByFullNameAsc(4)).thenReturn(List.of());

        var service = createService(repository, systemConfigService, userRepository);
        var entity = new SystemRoleEntity()
                .setId(4)
                .setName("Systemadministrator:in")
                .setPermissions(List.of());

        var result = service.deleteAndMigrateUsers(entity, null);

        verify(repository).delete(entity);
        verify(userRepository, never()).reassignSystemRoleId(any(), any());
        verify(systemConfigService, never()).save(eq(DefaultUserSystemRoleSystemConfigDefinition.KEY), any());
        assertEquals(0, result.migratedUsersCount());
        assertEquals(false, result.defaultSystemRoleForAutomaticImportsUpdated());
        assertEquals(false, result.mostPrivilegedSystemRoleUpdated());
        assertNull(result.replacementRole());
        assertNull(result.newDefaultSystemRoleId());
        assertNull(result.newMostPrivilegedSystemRoleId());
        assertEquals(List.of(), result.migratedUsers());
    }

    @Test
    void deleteAndMigrateUsersShouldUpdateUsersAndDefaultRoleWhenDeletingConfiguredDefaultRole() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var systemConfigService = mock(SystemConfigService.class);
        var userRepository = mock(UserRepository.class);

        var defaultSystemRoleConfig = new SystemConfigEntity()
                .setKey(DefaultUserSystemRoleSystemConfigDefinition.KEY)
                .setValue("3")
                .setPublicConfig(false);

        when(systemConfigService.retrieve(DefaultUserSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(defaultSystemRoleConfig);
        when(systemConfigService.retrieve(MostPrivilegedSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(new SystemConfigEntity()
                        .setKey(MostPrivilegedSystemRoleSystemConfigDefinition.KEY)
                        .setValue("1")
                        .setPublicConfig(false));
        when(userRepository.existsBySystemRoleId(3)).thenReturn(true);
        when(userRepository.findAllBySystemRoleIdOrderByFullNameAsc(3)).thenReturn(List.of(
                new UserEntity()
                        .setId("user-1")
                        .setFullName("Erika Musterfrau")
                        .setEmail("erika.musterfrau@example.org"),
                new UserEntity()
                        .setId("user-2")
                        .setFullName("Max Mustermann")
                        .setEmail("max.mustermann@example.org")
        ));
        when(userRepository.reassignSystemRoleId(3, 7)).thenReturn(5);

        var replacementRole = new SystemRoleEntity()
                .setId(7)
                .setName("Sachbearbeitung")
                .setPermissions(List.of());
        when(repository.findById(7)).thenReturn(Optional.of(replacementRole));

        var service = createService(repository, systemConfigService, userRepository);
        var entity = new SystemRoleEntity()
                .setId(3)
                .setName("Mitarbeiter:in")
                .setPermissions(List.of());

        var result = service.deleteAndMigrateUsers(entity, 7);

        verify(userRepository).reassignSystemRoleId(3, 7);
        verify(systemConfigService).save(DefaultUserSystemRoleSystemConfigDefinition.KEY, defaultSystemRoleConfig);
        verify(repository).delete(entity);
        assertEquals(5, result.migratedUsersCount());
        assertEquals(true, result.defaultSystemRoleForAutomaticImportsUpdated());
        assertEquals(false, result.mostPrivilegedSystemRoleUpdated());
        assertEquals(7, result.replacementRole().getId());
        assertEquals(7, result.newDefaultSystemRoleId());
        assertNull(result.newMostPrivilegedSystemRoleId());
        assertEquals(2, result.migratedUsers().size());
        assertEquals("user-1", result.migratedUsers().get(0).id());
        assertEquals("Erika Musterfrau", result.migratedUsers().get(0).fullName());
        assertEquals("erika.musterfrau@example.org", result.migratedUsers().get(0).email());
    }

    @Test
    void deleteAndMigrateUsersShouldUpdateMostPrivilegedSystemRoleWhenDeletingConfiguredRole() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var systemConfigService = mock(SystemConfigService.class);
        var userRepository = mock(UserRepository.class);

        var mostPrivilegedSystemRoleConfig = new SystemConfigEntity()
                .setKey(MostPrivilegedSystemRoleSystemConfigDefinition.KEY)
                .setValue("1")
                .setPublicConfig(false);
        when(systemConfigService.retrieve(DefaultUserSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(new SystemConfigEntity()
                        .setKey(DefaultUserSystemRoleSystemConfigDefinition.KEY)
                        .setValue("3")
                        .setPublicConfig(false));
        when(systemConfigService.retrieve(MostPrivilegedSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(mostPrivilegedSystemRoleConfig);
        when(userRepository.existsBySystemRoleId(1)).thenReturn(false);

        var replacementRole = new SystemRoleEntity()
                .setId(7)
                .setName("Notfalladministration")
                .setPermissions(List.of());
        when(repository.findById(7)).thenReturn(Optional.of(replacementRole));

        var service = createService(repository, systemConfigService, userRepository);
        var entity = new SystemRoleEntity()
                .setId(1)
                .setName("Superadministrator:in")
                .setPermissions(List.of());

        var result = service.deleteAndMigrateUsers(entity, 7);

        verify(systemConfigService).save(
                MostPrivilegedSystemRoleSystemConfigDefinition.KEY,
                mostPrivilegedSystemRoleConfig
        );
        verify(repository).delete(entity);
        assertEquals(false, result.defaultSystemRoleForAutomaticImportsUpdated());
        assertEquals(true, result.mostPrivilegedSystemRoleUpdated());
        assertEquals(7, result.newMostPrivilegedSystemRoleId());
    }

    @Test
    void deleteAndMigrateUsersShouldUpdateBothRoleConfigsWhenTheyReferenceDeletedRole() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var systemConfigService = mock(SystemConfigService.class);
        var userRepository = mock(UserRepository.class);

        var defaultSystemRoleConfig = new SystemConfigEntity()
                .setKey(DefaultUserSystemRoleSystemConfigDefinition.KEY)
                .setValue("3")
                .setPublicConfig(false);
        var mostPrivilegedSystemRoleConfig = new SystemConfigEntity()
                .setKey(MostPrivilegedSystemRoleSystemConfigDefinition.KEY)
                .setValue("3")
                .setPublicConfig(false);
        when(systemConfigService.retrieve(DefaultUserSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(defaultSystemRoleConfig);
        when(systemConfigService.retrieve(MostPrivilegedSystemRoleSystemConfigDefinition.KEY))
                .thenReturn(mostPrivilegedSystemRoleConfig);
        when(userRepository.existsBySystemRoleId(3)).thenReturn(false);

        var replacementRole = new SystemRoleEntity()
                .setId(7)
                .setName("Ersatzrolle")
                .setPermissions(List.of());
        when(repository.findById(7)).thenReturn(Optional.of(replacementRole));

        var service = createService(repository, systemConfigService, userRepository);
        var entity = new SystemRoleEntity()
                .setId(3)
                .setName("Gemeinsame Systemrolle")
                .setPermissions(List.of());

        var result = service.deleteAndMigrateUsers(entity, 7);

        verify(systemConfigService).save(DefaultUserSystemRoleSystemConfigDefinition.KEY, defaultSystemRoleConfig);
        verify(systemConfigService).save(
                MostPrivilegedSystemRoleSystemConfigDefinition.KEY,
                mostPrivilegedSystemRoleConfig
        );
        assertEquals(true, result.defaultSystemRoleForAutomaticImportsUpdated());
        assertEquals(true, result.mostPrivilegedSystemRoleUpdated());
        assertEquals(7, result.newDefaultSystemRoleId());
        assertEquals(7, result.newMostPrivilegedSystemRoleId());
    }

    @Test
    void createShouldRejectPermissionsThatAreUnknown() {
        var repository = mock(SystemRoleRepository.class);
        var service = createService(repository, mock(SystemConfigService.class), mock(UserRepository.class));
        var entity = new SystemRoleEntity()
                .setPermissions(List.of("removed.permission"));

        var exception = assertThrows(ResponseException.class, () -> service.create(entity));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(repository, never()).save(entity);
    }

    @Test
    void createShouldRejectANameThatIsAlreadyUsed() {
        var repository = mock(SystemRoleRepository.class);
        when(repository.existsByName("Prüfung")).thenReturn(true);
        var service = createService(repository, mock(SystemConfigService.class), mock(UserRepository.class));
        var entity = new SystemRoleEntity()
                .setName("Prüfung")
                .setPermissions(List.of());

        var exception = assertThrows(ResponseException.class, () -> service.create(entity));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals("Es gibt bereits eine Systemrolle mit diesem Namen. Bitte wählen Sie einen anderen Namen.", exception.getTitle());
        verify(repository, never()).save(entity);
    }

    @Test
    void updateShouldRejectTheNameOfAnotherRoleButKeepItsOwn() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var service = createService(repository, mock(SystemConfigService.class), mock(UserRepository.class));
        var existingEntity = new SystemRoleEntity()
                .setId(4)
                .setName("Prüfung")
                .setPermissions(List.of());
        when(repository.save(existingEntity)).thenReturn(existingEntity);

        // The role's own name is not a duplicate.
        when(repository.existsByNameAndIdNot("Prüfung", 4)).thenReturn(false);
        service.performUpdate(4, new SystemRoleEntity().setName("Prüfung").setPermissions(List.of()), existingEntity);
        verify(repository).save(existingEntity);

        when(repository.existsByNameAndIdNot("Verwaltung", 4)).thenReturn(true);
        var exception = assertThrows(ResponseException.class, () -> service.performUpdate(
                4, new SystemRoleEntity().setName("Verwaltung").setPermissions(List.of()), existingEntity));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals("Prüfung", existingEntity.getName());
    }

    @Test
    void updateShouldAllowExistingPermissionsThatAreNoLongerKnown() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var service = createService(repository, mock(SystemConfigService.class), mock(UserRepository.class));
        var existingEntity = new SystemRoleEntity()
                .setPermissions(List.of(
                        DepartmentPermissionProvider.DEPARTMENT_READ,
                        "removed.permission"
                ));
        var updatedEntity = new SystemRoleEntity()
                .setName("Updated")
                .setDescription("Updated description")
                .setPermissions(List.of(
                        DepartmentPermissionProvider.DEPARTMENT_READ,
                        "removed.permission"
                ));

        service.performUpdate(1, updatedEntity, existingEntity);

        verify(repository).save(existingEntity);
    }

    @Test
    void updateShouldRejectNewPermissionsThatAreUnknown() {
        var repository = mock(SystemRoleRepository.class);
        var service = createService(repository, mock(SystemConfigService.class), mock(UserRepository.class));
        var existingEntity = new SystemRoleEntity()
                .setPermissions(List.of(DepartmentPermissionProvider.DEPARTMENT_READ));
        var updatedEntity = new SystemRoleEntity()
                .setPermissions(List.of(
                        DepartmentPermissionProvider.DEPARTMENT_READ,
                        "removed.permission"
                ));

        var exception = assertThrows(ResponseException.class, () -> service.performUpdate(1, updatedEntity, existingEntity));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(repository, never()).save(existingEntity);
    }

    @Test
    void updateShouldAllowRemovingPermissionsThatAreNoLongerKnown() throws ResponseException {
        var repository = mock(SystemRoleRepository.class);
        var service = createService(repository, mock(SystemConfigService.class), mock(UserRepository.class));
        var existingEntity = new SystemRoleEntity()
                .setPermissions(List.of(
                        DepartmentPermissionProvider.DEPARTMENT_READ,
                        "removed.permission"
                ));
        var updatedEntity = new SystemRoleEntity()
                .setName("Updated")
                .setDescription("Updated description")
                .setPermissions(List.of(DepartmentPermissionProvider.DEPARTMENT_READ));

        service.performUpdate(1, updatedEntity, existingEntity);

        verify(repository).save(existingEntity);
    }
}
