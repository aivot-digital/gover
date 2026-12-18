package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineConfiguration;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.DataTypeValidationControlNodeV1;
import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessEdgeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAccessControlPresetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.CaseNumberType;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.enums.ProcessRetentionTimeUnit;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceAccessControlPresetFilter;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.services.ProcessEdgeService;
import de.aivot.prosuna.backend.process.services.ProcessDefinitionCountService;
import de.aivot.prosuna.backend.process.services.ProcessExportService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAccessControlPresetService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.ProcessVersionService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProcessControllerTest {
    @Test
    void rejectsInvalidImportedVersionSettingsBeforeCreatingTheProcess() throws Exception {
        var userService = mock(UserService.class);
        when(userService.fromJWT(null)).thenReturn(Optional.of(new UserEntity().setId("user-1")));
        var departmentService = mock(DepartmentService.class);
        when(departmentService.retrieve(10)).thenReturn(Optional.of(new DepartmentEntity().setId(10)));
        var processService = mock(ProcessService.class);
        var versionService = mock(ProcessVersionService.class);
        var version = new ProcessVersionEntity().setCaseNumberType(CaseNumberType.TEMPLATE)
                .setCaseNumberTemplate("VG-%YYY-%I(4)");
        var rejection = ResponseException.badRequest("Ungültige Formatvorlage");
        doThrow(rejection).when(versionService).validateConfiguration(version);
        var controller = new ProcessController(
                mock(AuditService.class), userService, processService, departmentService, mock(PermissionService.class),
                mock(ProcessExportService.class), mock(ProcessVersionRepository.class), versionService,
                mock(ProcessNodeService.class), mock(ProcessEdgeService.class), mock(ProcessInstanceAccessControlPresetService.class),
                mock(ProcessNodeDefinitionService.class), new JsonMapper(), mock(ProcessDefinitionCountService.class)
        );
        var export = new ProcessExportService.ProcessExport("5.0.0", "1", Instant.EPOCH, "Test",
                new ProcessEntity().setDepartmentId(10), version, List.of(), List.of());

        assertEquals(rejection, assertThrows(ResponseException.class, () -> controller.importProc(null, export)));
        verify(processService, never()).create(any());
    }

    @Test
    void rejectsDynamicValidationRulesBeforeCreatingAnImportedProcess() throws Exception {
        var userService = mock(UserService.class);
        when(userService.fromJWT(null)).thenReturn(Optional.of(new UserEntity().setId("user-1")));
        var departmentService = mock(DepartmentService.class);
        when(departmentService.retrieve(10)).thenReturn(Optional.of(new DepartmentEntity().setId(10)));
        var processService = mock(ProcessService.class);
        var nodeService = mock(ProcessNodeService.class);
        var definition = new DataTypeValidationControlNodeV1();
        var controller = new ProcessController(
                mock(AuditService.class), userService, processService, departmentService, mock(PermissionService.class),
                mock(ProcessExportService.class), mock(ProcessVersionRepository.class), mock(ProcessVersionService.class),
                nodeService, mock(ProcessEdgeService.class), mock(ProcessInstanceAccessControlPresetService.class),
                new ProcessNodeDefinitionService(List.of(definition)), new JsonMapper(), mock(ProcessDefinitionCountService.class)
        );
        var configuration = new AuthoredElementValues();
        configuration.put("rules", new LowCodeAuthoredInputValue("$.rules"));
        var node = new ProcessNodeEntity().setId(5).setName("Personendaten prüfen").setDataKey("personenpruefung")
                .setProcessNodeDefinitionKey(definition.getKey()).setProcessNodeDefinitionVersion(1).setConfiguration(configuration);
        var export = new ProcessExportService.ProcessExport("5.0.0", "1", Instant.EPOCH, "Test",
                new ProcessEntity().setDepartmentId(10), new ProcessVersionEntity(), List.of(node), List.of());

        var error = assertThrows(ResponseException.class, () -> controller.importProc(null, export));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals("Die Liste der Prüfregeln im Prozesselement „Personendaten prüfen“ (Datenschlüssel „personenpruefung“) "
                + "wird dynamisch erzeugt. Verwenden Sie für neue Einstellungen feste Werte.", error.getMessage());
        verify(processService, never()).create(any());
        verify(nodeService, never()).create(any());
    }

    @Test
    void newVersionFromExistingShouldCopyProcessInstanceAccessControlPresetsToDraftVersion() throws Exception {
        var auditService = mock(AuditService.class);
        when(auditService.createScopedAuditService(ProcessController.class, "Prozesse"))
                .thenReturn(mock(ScopedAuditService.class));

        var userService = mock(UserService.class);
        var processDefinitionService = mock(ProcessService.class);
        var departmentService = mock(DepartmentService.class);
        var permissionService = mock(PermissionService.class);
        var processExportService = mock(ProcessExportService.class);
        var processDefinitionVersionRepository = mock(ProcessVersionRepository.class);
        var processDefinitionVersionService = mock(ProcessVersionService.class);
        var processDefinitionNodeService = mock(ProcessNodeService.class);
        var processDefinitionEdgeService = mock(ProcessEdgeService.class);
        var processInstanceAccessControlPresetService = mock(ProcessInstanceAccessControlPresetService.class);
        var processNodeProviderService = mock(ProcessNodeDefinitionService.class);

        var controller = new ProcessController(
                auditService,
                userService,
                processDefinitionService,
                departmentService,
                permissionService,
                processExportService,
                processDefinitionVersionRepository,
                processDefinitionVersionService,
                processDefinitionNodeService,
                processDefinitionEdgeService,
                processInstanceAccessControlPresetService,
                processNodeProviderService,
                new JsonMapper(),
                mock(ProcessDefinitionCountService.class)
        );

        var user = new UserEntity()
                .setId("user-1")
                .setEmail("user@example.com")
                .setFirstName("Test")
                .setLastName("User")
                .setEnabled(true)
                .setVerified(true)
                .setDeletedInIdp(false);
        var process = new ProcessEntity(
                42,
                "Hundesteuer Antrag",
                10,
                UUID.randomUUID(),
                "hundesteuer-antrag",
                2,
                null,
                2,
                Instant.now(),
                Instant.now()
        );
        var originalProcessVersion = new ProcessVersionEntity(
                42,
                2,
                ProcessVersionStatus.Published,
                "Hundesteuer Antrag",
                null,
                null,
                Instant.now(),
                Instant.now(),
                Instant.now(),
                null
        ).setThemeId(77)
                .setRetentionTimeValue(6)
                .setRetentionTimeUnit(ProcessRetentionTimeUnit.Months)
                .setInstanceDeadlineDays(21);

        var departmentPreset = new ProcessInstanceAccessControlPresetEntity()
                .setId(1)
                .setSourceDepartmentId(100)
                .setTargetProcessId(42)
                .setTargetProcessVersion(2)
                .setPermissions(List.of("task:edit", "task:read"));
        var teamPreset = new ProcessInstanceAccessControlPresetEntity()
                .setId(2)
                .setSourceTeamId(200)
                .setTargetProcessId(42)
                .setTargetProcessVersion(2)
                .setPermissions(List.of("task:edit"));

        when(userService.fromJWT(null))
                .thenReturn(Optional.of(user));
        when(processDefinitionService.retrieve(42))
                .thenReturn(Optional.of(process));
        when(processDefinitionVersionRepository.existsByProcessIdAndStatus(42, ProcessVersionStatus.Drafted))
                .thenReturn(false);
        when(processDefinitionVersionService.retrieve(ProcessVersionEntityId.of(42, 2)))
                .thenReturn(Optional.of(originalProcessVersion));
        when(processDefinitionVersionRepository.maxVersionForProcessDefinition(42))
                .thenReturn(Optional.of(2));
        var originalNode = new ProcessNodeEntity().setId(5).setProcessId(42).setProcessVersion(2)
                .setConfiguration(new AuthoredElementValues()).setOutputMappings(Map.of())
                .setDeadlines(Map.of("processing", new ProcessNodeDeadlineConfiguration(3, true)));
        when(processDefinitionNodeService.findAllByProcessIdAndProcessVersion(42, 2))
                .thenReturn(List.of(originalNode));
        when(processDefinitionNodeService.copyToProcessVersion(originalNode, 3))
                .thenReturn(new ProcessNodeEntity().setId(6));
        when(processDefinitionVersionService.create(any(ProcessVersionEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(processInstanceAccessControlPresetService.performList(any(Pageable.class), any(), any()))
                .thenReturn(new PageImpl<>(List.of(departmentPreset, teamPreset)));
        when(processInstanceAccessControlPresetService.create(any(ProcessInstanceAccessControlPresetEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        // Connections are copied as stored; obsolete ports are corrected in the draft before publication.
        when(processDefinitionEdgeService.findAllByProcessIdAndProcessVersion(42, 2))
                .thenReturn(List.of(new ProcessEdgeEntity(9, 42, 2, 5, 5, "obsolete_port")));

        var result = controller.newVersionFromExisting(null, 42, 2);

        assertEquals(3, result.getProcessVersion());
        assertEquals(77, result.getThemeId());
        assertEquals(6, result.getRetentionTimeValue());
        assertEquals(ProcessRetentionTimeUnit.Months, result.getRetentionTimeUnit());
        assertEquals(21, result.getInstanceDeadlineDays());
        verify(processDefinitionNodeService).copyToProcessVersion(originalNode, 3);
        verify(permissionService)
                .requireProcessPermission("user-1", 42, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);
        var edgeCaptor = ArgumentCaptor.forClass(ProcessEdgeEntity.class);
        verify(processDefinitionEdgeService).copy(edgeCaptor.capture());
        verify(processDefinitionEdgeService, never()).create(any(ProcessEdgeEntity.class));
        assertEquals(3, edgeCaptor.getValue().getProcessVersion());
        assertEquals(6, edgeCaptor.getValue().getFromNodeId());
        assertEquals(6, edgeCaptor.getValue().getToNodeId());
        assertEquals("obsolete_port", edgeCaptor.getValue().getViaPort());

        var filterCaptor = ArgumentCaptor.forClass(ProcessInstanceAccessControlPresetFilter.class);
        verify(processInstanceAccessControlPresetService)
                .performList(any(Pageable.class), any(), filterCaptor.capture());
        assertEquals(42, filterCaptor.getValue().getTargetProcessId());
        assertEquals(2, filterCaptor.getValue().getTargetProcessVersion());

        var presetCaptor = ArgumentCaptor.forClass(ProcessInstanceAccessControlPresetEntity.class);
        verify(processInstanceAccessControlPresetService, times(2))
                .create(presetCaptor.capture());

        var createdPresets = presetCaptor.getAllValues();
        assertEquals(100, createdPresets.get(0).getSourceDepartmentId());
        assertEquals(42, createdPresets.get(0).getTargetProcessId());
        assertEquals(3, createdPresets.get(0).getTargetProcessVersion());
        assertEquals(List.of("task:edit", "task:read"), createdPresets.get(0).getPermissions());

        assertEquals(200, createdPresets.get(1).getSourceTeamId());
        assertEquals(42, createdPresets.get(1).getTargetProcessId());
        assertEquals(3, createdPresets.get(1).getTargetProcessVersion());
        assertEquals(List.of("task:edit"), createdPresets.get(1).getPermissions());
    }

    @Test
    void moveRequiresUpdateOnTheManagingDepartment() throws Exception {
        var move = new MoveFixture();

        move.controller.move(null, 42, 20);

        verify(move.permissionService).requireDepartmentPermission("user-1", 10, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);
        verify(move.permissionService).requireDepartmentPermission("user-1", 20, ProcessPermissionProvider.PROCESS_DEFINITION_CREATE);
        verify(move.processService).update(42, move.process);
        assertEquals(20, move.process.getDepartmentId());
    }

    @Test
    void moveRejectsDelegatesWithoutUpdateOnTheManagingDepartment() throws Exception {
        var move = new MoveFixture();
        doThrow(ResponseException.forbidden()).when(move.permissionService)
                .requireDepartmentPermission("user-1", 10, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE);

        assertThrows(ResponseException.class, () -> move.controller.move(null, 42, 20));

        verify(move.processService, never()).update(any(), any());
        assertEquals(10, move.process.getDepartmentId());
    }

    private static class MoveFixture {
        private final ProcessService processService = mock(ProcessService.class);
        private final PermissionService permissionService = mock(PermissionService.class);
        private final ProcessEntity process = new ProcessEntity(42, "Hundesteuer Antrag", 10, UUID.randomUUID(),
                "hundesteuer-antrag", 2, null, 2, Instant.now(), Instant.now());
        private final ProcessController controller;

        private MoveFixture() throws Exception {
            var userService = mock(UserService.class);
            when(userService.fromJWT(null)).thenReturn(Optional.of(new UserEntity().setId("user-1")));
            when(processService.retrieve(42)).thenReturn(Optional.of(process));
            when(processService.update(42, process)).thenReturn(process);
            controller = new ProcessController(
                    mock(AuditService.class, RETURNS_DEEP_STUBS),
                    userService,
                    processService,
                    mock(DepartmentService.class),
                    permissionService,
                    mock(ProcessExportService.class),
                    mock(ProcessVersionRepository.class),
                    mock(ProcessVersionService.class),
                    mock(ProcessNodeService.class),
                    mock(ProcessEdgeService.class),
                    mock(ProcessInstanceAccessControlPresetService.class),
                    mock(ProcessNodeDefinitionService.class),
                    new JsonMapper(),
                    mock(ProcessDefinitionCountService.class)
            );
        }
    }
}
