package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.config.repositories.UserConfigRepository;
import de.aivot.prosuna.backend.department.repositories.DepartmentMembershipRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.search.repositories.SearchRecentItemRepository;
import de.aivot.prosuna.backend.teams.repositories.TeamMembershipRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserApiKeyRepository;
import de.aivot.prosuna.backend.user.repositories.UserDeputyRepository;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserDeletionStatusTest {
    private final ProcessInstanceTaskRepository tasks = mock(ProcessInstanceTaskRepository.class);
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ImportedUserSystemRoleService roles = mock(ImportedUserSystemRoleService.class);
    private final KeyCloakApiService provider = mock(KeyCloakApiService.class);
    private final UserPurgeService purge = new UserPurgeService(
            users, mock(UserApiKeyRepository.class), mock(UserDeputyRepository.class),
            mock(TeamMembershipRepository.class), mock(DepartmentMembershipRepository.class),
            mock(UserConfigRepository.class), mock(SearchRecentItemRepository.class));
    private final UserEntity account = new UserEntity().setId("staff-member").setFirstName("Ada")
            .setLastName("Beispiel").setEmail("ada@example.test").setEnabled(true)
            .setDeletedInIdp(false).setVerified(true).setSystemRoleId(2);

    private record Assignment(Enum<?> status, boolean blocks) {
        @Override
        public String toString() {
            return (status instanceof ProcessTaskStatus ? "task " : "case ") + status + (blocks ? " is open" : " is finished");
        }
    }

    private static Stream<Assignment> assignments() {
        // Surefire reports a one-based index. Keep this order in sync with the QA report's assignment labels.
        return Stream.of(
                new Assignment(ProcessTaskStatus.Running, true),
                new Assignment(ProcessTaskStatus.Paused, true),
                new Assignment(ProcessTaskStatus.AwaitingPayment, true),
                new Assignment(ProcessTaskStatus.AwaitingCustomer, true),
                new Assignment(ProcessTaskStatus.Completed, false),
                new Assignment(ProcessTaskStatus.Aborted, false),
                new Assignment(ProcessTaskStatus.Failed, false),
                new Assignment(ProcessTaskStatus.Restarted, false),
                new Assignment(ProcessTaskStatus.InProgress, true),
                new Assignment(ProcessTaskStatus.AwaitingStaff, true),
                new Assignment(ProcessTaskStatus.DeadlineExceeded, false),
                new Assignment(ProcessInstanceStatus.Created, true),
                new Assignment(ProcessInstanceStatus.Running, true),
                new Assignment(ProcessInstanceStatus.Paused, true),
                new Assignment(ProcessInstanceStatus.Completed, false),
                new Assignment(ProcessInstanceStatus.Aborted, false),
                new Assignment(ProcessInstanceStatus.Failed, true),
                new Assignment(ProcessInstanceStatus.Locked, true)
        );
    }

    @BeforeEach
    void prepareAccount() throws ResponseException {
        when(roles.getMostPrivilegedSystemRoleId()).thenReturn(1);
        when(users.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    // Only the assigned record is synthetic. The service chooses which statuses to query.
    private void assign(Assignment work) {
        if (work.status instanceof ProcessTaskStatus task) {
            when(tasks.countByAssignedUserIdAndStatusIn(eq(account.getId()), argThat(states -> states.contains(task))))
                    .thenReturn(1L);
        } else {
            when(instances.countByAssignedUserIdAndStatusIn(eq(account.getId()), argThat(states -> states.contains(work.status))))
                    .thenReturn(1L);
        }
    }

    @ParameterizedTest(name = "Manual deletion when a {0}")
    @MethodSource("assignments")
    void manualDeletionRespectsUnfinishedAssignments(Assignment work) throws ResponseException {
        assign(work);
        var service = new UserService(provider, roles, mock(PermissionService.class), instances, tasks, purge, users);

        if (work.blocks) {
            var conflict = assertThrows(ResponseException.class, () -> service.performDelete(account));
            assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
            assertTrue(conflict.getTitle().contains(work.status instanceof ProcessTaskStatus ? "Aufgaben" : "Vorgänge"));
            verifyNoInteractions(provider);
            assertTrue(account.getEnabled());
            assertEquals("ada@example.test", account.getEmail());
        } else {
            assertDoesNotThrow(() -> service.performDelete(account), "Finished work must not prevent account deletion.");
            verify(provider).deleteUser(account.getId());
            assertTrue(account.getDeletedInIdp());
            assertEquals("a******@example.test", account.getEmail());
        }
    }

    @ParameterizedTest(name = "External deletion when a {0}")
    @MethodSource("assignments")
    void synchronizationPreservesNamesUntilHandover(Assignment work) throws ResponseException {
        assign(work);
        var audit = mock(AuditService.class);
        var log = mock(ScopedAuditService.class);
        when(audit.createScopedAuditService(eq(UserSyncService.class), anyString())).thenReturn(log);
        when(log.create()).thenReturn(mock(AuditLogPayload.class, RETURNS_SELF));
        when(users.findAll()).thenReturn(List.of(account));
        when(provider.listUsers()).thenReturn(List.of());
        when(provider.retrieveUser(account.getId())).thenReturn(Optional.empty());

        new UserSyncService(audit, users, provider, roles, purge, new SimpleMeterRegistry()).syncUsers();

        assertFalse(account.getEnabled());
        assertNull(account.getSystemRoleId());
        assertEquals(!work.blocks, account.getDeletedInIdp(), "The deletion flag must reflect unfinished work after synchronization.");
        assertEquals(work.blocks ? "Ada" : "A******", account.getFirstName());
        assertEquals(work.blocks ? "ada@example.test" : "a******@example.test", account.getEmail());
    }
}
