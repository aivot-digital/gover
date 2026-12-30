package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessTaskAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EDIT_TASK;
import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_REASSIGN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProcessTaskAssignmentOptionServiceTest {
    private static final Long TASK_ID = 7L;
    private static final Long INSTANCE_ID = 99L;
    private static final Integer NODE_ID = 5;
    private static final List<String> NODE_PERMISSIONS = List.of(PROCESS_INSTANCE_EDIT_TASK, PROCESS_INSTANCE_REASSIGN);

    private ProcessAssignmentService assignmentService;
    private AssignmentContextAssigneeResolverService resolver;
    private ProcessNodeService processNodeService;
    private ProcessNodeDefinition<Object> definition;
    private ProcessNodeEntity node;
    private ProcessInstanceTaskEntity task;
    private Object configuration;
    private ProcessTaskAssignmentOptionService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws ResponseException {
        assignmentService = mock(ProcessAssignmentService.class);
        resolver = mock(AssignmentContextAssigneeResolverService.class);
        processNodeService = mock(ProcessNodeService.class);
        definition = mock(ProcessNodeDefinition.class);
        configuration = new Object();
        when(definition.getTaskAssigneePermissions()).thenReturn(NODE_PERMISSIONS);

        var taskRepository = mock(ProcessInstanceTaskRepository.class);
        var definitionService = mock(ProcessNodeDefinitionService.class);
        task = new ProcessInstanceTaskEntity().setId(TASK_ID).setProcessInstanceId(INSTANCE_ID).setProcessNodeId(NODE_ID);
        node = new ProcessNodeEntity().setId(NODE_ID).setProcessId(42).setProcessVersion(3);

        when(assignmentService.taskOptions("actor", TASK_ID)).thenReturn(List.of(
                new ProcessAssignmentOptionDTO("anna", "Anna Muster", null),
                new ProcessAssignmentOptionDTO("bernd", "Bernd Beispiel", null),
                new ProcessAssignmentOptionDTO("clara", "Clara Muster", null)
        ));
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        when(processNodeService.retrieve(NODE_ID)).thenReturn(Optional.of(node));
        when(definitionService.getProcessNodeDefinition(node)).thenReturn(Optional.<ProcessNodeDefinition<?>>of(definition));
        doReturn(new ProcessNodeService.ProcessConfigurationDetails<>(configuration, new DerivedRuntimeElementData()))
                .when(processNodeService).deriveConfiguration(node, definition, null, false);

        service = new ProcessTaskAssignmentOptionService(assignmentService, resolver, taskRepository,
                processNodeService, definitionService);
    }

    @Test
    void taskOptions_ListsMembersOfTheCurrentPersonenkreisFirst() throws ResponseException {
        var context = new AssignmentContextInputElementValue();
        when(definition.getTaskAssignmentContext(configuration)).thenReturn(Optional.of(context));
        when(resolver.filterToAssignmentContext(42, 3, context, NODE_PERMISSIONS,
                Set.of("anna", "bernd", "clara"))).thenReturn(Set.of("clara", "anna"));

        assertEquals(List.of(
                new ProcessTaskAssignmentOptionDTO("anna", "Anna Muster", null, true),
                new ProcessTaskAssignmentOptionDTO("clara", "Clara Muster", null, true),
                new ProcessTaskAssignmentOptionDTO("bernd", "Bernd Beispiel", null, false)
        ), service.taskOptions("actor", TASK_ID));
        // The runtime derivation would run the code of every field, which may call external systems.
        verify(processNodeService, never()).deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any());
    }

    @Test
    void taskOptions_UsesSavedReferencesAndCurrentMembershipWithoutRunningNodeConfiguration() throws ResponseException {
        task.setRuntimeData(Map.of("resolvedAssignmentSelection", Map.of(
                "fieldId", "assignment_context_selection",
                "selection", List.of(Map.of("type", "team", "id", "12")))));
        var context = new AssignmentContextInputElementValue()
                .setDomainAndUserSelection(List.of(new DomainAndUserSelectInputElementValue("team", "12")));
        when(resolver.filterToAssignmentContext(42, 3, context, NODE_PERMISSIONS,
                Set.of("anna", "bernd", "clara"))).thenReturn(Set.of("clara"));

        assertEquals(List.of(
                new ProcessTaskAssignmentOptionDTO("clara", "Clara Muster", null, true),
                new ProcessTaskAssignmentOptionDTO("anna", "Anna Muster", null, false),
                new ProcessTaskAssignmentOptionDTO("bernd", "Bernd Beispiel", null, false)
        ), service.taskOptions("actor", TASK_ID));
        verify(processNodeService, never()).deriveConfiguration(any(), any(), any(), any());
        verify(processNodeService, never()).deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any());
    }

    @Test
    void taskOptions_ListsOptionsUngroupedWithoutPersonenkreis() throws ResponseException {
        when(definition.getTaskAssignmentContext(configuration)).thenReturn(Optional.empty());

        assertEquals(ungroupedOptions(), service.taskOptions("actor", TASK_ID));
        verifyNoInteractions(resolver);
    }

    @Test
    void taskOptions_ListsOptionsUngroupedWhenTheConfigurationCannotBeDerived() throws ResponseException {
        doThrow(ResponseException.internalServerError("Die Konfiguration ist ungültig."))
                .when(processNodeService).deriveConfiguration(node, definition, null, false);

        assertEquals(ungroupedOptions(), service.taskOptions("actor", TASK_ID));
        verifyNoInteractions(resolver);
    }

    private static List<ProcessTaskAssignmentOptionDTO> ungroupedOptions() {
        return List.of(
                new ProcessTaskAssignmentOptionDTO("anna", "Anna Muster", null, false),
                new ProcessTaskAssignmentOptionDTO("bernd", "Bernd Beispiel", null, false),
                new ProcessTaskAssignmentOptionDTO("clara", "Clara Muster", null, false)
        );
    }
}
