package de.aivot.prosuna.backend.userRoles.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.userRoles.entities.UserRoleAssignmentEntity;
import de.aivot.prosuna.backend.userRoles.repositories.UserRoleAssignmentRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserRoleAssignmentServiceTest {
    private final UserRoleAssignmentRepository repository = mock(UserRoleAssignmentRepository.class);
    private final UserRoleAssignmentService service = new UserRoleAssignmentService(repository);

    @Test
    void assigningARoleTheMembershipAlreadyHasIsAConflict() {
        when(repository.saveAndFlush(any())).thenThrow(violation("23505", "domain_role_assignments_department_membership_id_team_membe_key"));

        var exception = assertThrows(ResponseException.class, () -> service.create(assignment()));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals("Die Domänenrolle ist dieser Mitgliedschaft bereits zugewiesen.", exception.getTitle());
    }

    @Test
    void otherDatabaseFailuresAreNotReportedAsDuplicates() {
        var failure = violation("23503", "domain_role_assignments_domain_role_id_fkey");
        when(repository.saveAndFlush(any())).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class, () -> service.create(assignment())));
    }

    private static UserRoleAssignmentEntity assignment() {
        return new UserRoleAssignmentEntity()
                .setDepartmentMembershipId(11)
                .setUserRoleId(1);
    }

    private static DataIntegrityViolationException violation(String sqlState, String constraintName) {
        return new DataIntegrityViolationException("database failure",
                new ConstraintViolationException("database failure", new SQLException("database failure", sqlState), constraintName));
    }
}
