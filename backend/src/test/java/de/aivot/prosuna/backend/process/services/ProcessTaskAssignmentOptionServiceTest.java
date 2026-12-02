package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessTaskAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EDIT_TASK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProcessTaskAssignmentOptionServiceTest {
    private static final Long TASK_ID = 7L;
    private static final Long INSTANCE_ID = 99L;
    private static final Integer NODE_ID = 5;

    private ProcessAssignmentService assignmentService;
    private AssignmentContextAssigneeResolverService resolver;
    private ProcessNodeService processNodeService;
    private ProcessDataService processDataService;
    private ProcessNodeDefinition<Object> definition;
    private ProcessNodeEntity node;
    private Object configuration;
    private ProcessTaskAssignmentOptionService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws ResponseException {
        assignmentService = mock(ProcessAssignmentService.class);
        resolver = mock(AssignmentContextAssigneeResolverService.class);
        processNodeService = mock(ProcessNodeService.class);
        processDataService = mock(ProcessDataService.class);
        definition = mock(ProcessNodeDefinition.class);
        configuration = new Object();

        var taskRepository = mock(ProcessInstanceTaskRepository.class);
        var instanceRepository = mock(ProcessInstanceRepository.class);
        var definitionService = mock(ProcessNodeDefinitionService.class);
        var task = new ProcessInstanceTaskEntity().setId(TASK_ID).setProcessInstanceId(INSTANCE_ID).setProcessNodeId(NODE_ID);
        var instance = new ProcessInstanceEntity().setId(INSTANCE_ID);
        node = new ProcessNodeEntity().setId(NODE_ID).setProcessId(42).setProcessVersion(3);

        when(assignmentService.taskOptions("actor", TASK_ID)).thenReturn(List.of(
                new ProcessAssignmentOptionDTO("anna", "Anna Muster", null),
                new ProcessAssignmentOptionDTO("bernd", "Bernd Beispiel", null),
                new ProcessAssignmentOptionDTO("clara", "Clara Muster", null)
        ));
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        when(instanceRepository.findById(INSTANCE_ID)).thenReturn(Optional.of(instance));
        when(processNodeService.retrieve(NODE_ID)).thenReturn(Optional.of(node));
        when(definitionService.getProcessNodeDefinition(node)).thenReturn(Optional.<ProcessNodeDefinition<?>>of(definition));
        when(processDataService.foldProcessInstanceData(instance, null, task)).thenReturn(new ProcessExecutionData());
        doReturn(new ProcessNodeService.ProcessConfigurationDetails<>(configuration, new DerivedRuntimeElementData()))
                .when(processNodeService).deriveRuntimeConfiguration(eq(node), eq(definition), eq(null), eq(false), any());

        service = new ProcessTaskAssignmentOptionService(assignmentService, resolver, taskRepository, instanceRepository,
                processNodeService, definitionService, processDataService);
    }

    @Test
    void taskOptions_ListsMembersOfTheCurrentPersonenkreisFirst() throws ResponseException {
        var context = new AssignmentContextInputElementValue();
        when(definition.getTaskAssignmentContext(configuration)).thenReturn(Optional.of(context));
        when(resolver.filterToAssignmentContext(42, 3, context, List.of(PROCESS_INSTANCE_EDIT_TASK),
                Set.of("anna", "bernd", "clara"))).thenReturn(Set.of("clara", "anna"));

        assertEquals(List.of(
                new ProcessTaskAssignmentOptionDTO("anna", "Anna Muster", null, true),
                new ProcessTaskAssignmentOptionDTO("clara", "Clara Muster", null, true),
                new ProcessTaskAssignmentOptionDTO("bernd", "Bernd Beispiel", null, false)
        ), service.taskOptions("actor", TASK_ID));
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
                .when(processNodeService).deriveRuntimeConfiguration(eq(node), eq(definition), eq(null), eq(false), any());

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
