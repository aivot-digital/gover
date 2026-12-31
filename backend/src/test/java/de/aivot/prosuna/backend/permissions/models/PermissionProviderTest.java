package de.aivot.prosuna.backend.permissions.models;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.department.permissions.DepartmentPermissionProvider;
import de.aivot.prosuna.backend.permissions.permissions.PermissionSetPermissionProvider;
import de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.teams.permissions.TeamPermissionProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

class PermissionProviderTest {
    private final JsonMapper objectMapper = JsonMapperTestUtils.createMapper();

    @Test
    void shouldSerializeDomainRoleAssignmentSupportForOptedInProvider() throws Exception {
        var json = objectMapper.valueToTree(new DepartmentPermissionProvider());

        assertTrue(json.get("supportsDomainRoleAssignment").asBoolean());
        assertTrue(StreamSupport
                .stream(json.get("excludedFromDomainRoleAssignment").spliterator(), false)
                .anyMatch(node -> DepartmentPermissionProvider.DEPARTMENT_CREATE.equals(node.asText())));
        assertNotNull(json.get("domainRoleAssignmentHint"));
        assertTrue(json.has("systemRoleAssignmentHint"));
    }

    @Test
    void shouldSerializeDomainRoleAssignmentExclusionsForTeamProvider() {
        var json = objectMapper.valueToTree(new TeamPermissionProvider());

        assertTrue(json.get("supportsDomainRoleAssignment").asBoolean());
        assertTrue(StreamSupport
                .stream(json.get("excludedFromDomainRoleAssignment").spliterator(), false)
                .anyMatch(node -> TeamPermissionProvider.TEAM_CREATE.equals(node.asText())));
        assertNotNull(json.get("domainRoleAssignmentHint"));
        assertTrue(json.has("systemRoleAssignmentHint"));
    }

    @Test
    void shouldExposeProcessStatisticsForDomainRoles() {
        var json = objectMapper.valueToTree(new ProcessPermissionProvider());
        assertTrue(json.get("supportsDomainRoleAssignment").asBoolean());
        var statistics = StreamSupport.stream(json.get("permissions").spliterator(), false)
                .filter(node -> ProcessPermissionProvider.PROCESS_DEFINITION_STATISTICS.equals(node.get("permission").asText()))
                .findFirst().orElseThrow();
        assertTrue(statistics.get("description").asText().contains("„Prozess anzeigen“"));
        assertTrue(StreamSupport.stream(json.get("excludedFromDomainRoleAssignment").spliterator(), false)
                .noneMatch(node -> ProcessPermissionProvider.PROCESS_DEFINITION_STATISTICS.equals(node.asText())));
    }

    @Test
    void shouldExposeInstanceExportForDomainRoles() {
        var json = objectMapper.valueToTree(new ProcessInstancePermissionProvider());
        assertTrue(json.get("supportsDomainRoleAssignment").asBoolean());
        assertTrue(StreamSupport.stream(json.get("permissions").spliterator(), false)
                .anyMatch(node -> ProcessInstancePermissionProvider.PROCESS_INSTANCE_EXPORT.equals(node.get("permission").asText())));
        assertTrue(StreamSupport.stream(json.get("excludedFromDomainRoleAssignment").spliterator(), false)
                .noneMatch(node -> ProcessInstancePermissionProvider.PROCESS_INSTANCE_EXPORT.equals(node.asText())));
    }

    @Test
    void shouldAllowDomainRoleAssignmentOfFailedProcessInstanceRestarts() {
        var json = objectMapper.valueToTree(new ProcessInstancePermissionProvider());

        assertTrue(json.get("supportsDomainRoleAssignment").asBoolean());
        assertTrue(StreamSupport
                .stream(json.get("permissions").spliterator(), false)
                .anyMatch(node -> ProcessInstancePermissionProvider.PROCESS_INSTANCE_RESTART_FAILED.equals(node.get("permission").asText())));
        assertTrue(StreamSupport
                .stream(json.get("excludedFromDomainRoleAssignment").spliterator(), false)
                .noneMatch(node -> ProcessInstancePermissionProvider.PROCESS_INSTANCE_RESTART_FAILED.equals(node.asText())));
    }

    @Test
    void allowsDomainRolesToGrantPauseAndTerminationIndependently() {
        var json = objectMapper.valueToTree(new ProcessInstancePermissionProvider());
        assertTrue(json.get("supportsDomainRoleAssignment").asBoolean());
        for (var key : java.util.List.of(ProcessInstancePermissionProvider.PROCESS_INSTANCE_PAUSE_RESUME,
                ProcessInstancePermissionProvider.PROCESS_INSTANCE_TERMINATE)) {
            assertTrue(StreamSupport.stream(json.get("permissions").spliterator(), false)
                    .anyMatch(node -> key.equals(node.get("permission").asText())));
            assertTrue(StreamSupport.stream(json.get("excludedFromDomainRoleAssignment").spliterator(), false)
                    .noneMatch(node -> key.equals(node.asText())));
        }
    }

    @Test
    void shouldSerializeDomainRoleAssignmentSupportForDefaultProvider() throws Exception {
        var json = objectMapper.valueToTree(new PermissionSetPermissionProvider());

        assertFalse(json.get("supportsDomainRoleAssignment").asBoolean());
        assertTrue(json.get("excludedFromDomainRoleAssignment").isEmpty());
        assertTrue(json.get("domainRoleAssignmentHint").isNull());
        assertTrue(json.get("systemRoleAssignmentHint").isNull());
    }
}
