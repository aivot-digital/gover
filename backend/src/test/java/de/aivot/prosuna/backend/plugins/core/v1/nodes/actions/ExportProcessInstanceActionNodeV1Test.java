package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.*;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.instanceexport.ExportScope;
import de.aivot.prosuna.backend.process.services.instanceexport.ProcessInstanceExportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExportProcessInstanceActionNodeV1Test {
    private final ProcessInstanceExportService exports = mock();
    private final ProcessInstanceAttachmentService files = mock();
    private final ProcessInstanceAttachmentSetService sets = mock();
    private final ProcessInstanceTaskRepository tasks = mock();
    private final ProcessNodeRepository nodes = mock();
    private final ProcessEdgeRepository edges = mock();
    private final ExportProcessInstanceActionNodeV1 action = new ExportProcessInstanceActionNodeV1(exports, files, sets, tasks, nodes, edges);
    private final ProcessNodeEntity node = new ProcessNodeEntity().setId(3).setProcessId(1).setProcessVersion(2).setDataKey("export");
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(17L);
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(42L).setProcessNodeId(3).setProcessInstanceId(17L);
    private final ExportProcessInstanceActionNodeV1Config config = new ExportProcessInstanceActionNodeV1Config();
    private final ProcessNodeExecutionInitContext<ExportProcessInstanceActionNodeV1Config> context = new ProcessNodeExecutionInitContext<>(
            mock(), node, instance, task, null, new ProcessExecutionData().addProcessData(Map.of("a", "kept")), config);

    @Test
    void editorUsesPreviousDataKeysAcrossCyclesAndChecksStaleReferences() throws Exception {
        var before = new ProcessNodeEntity().setId(2).setDataKey("approval");
        when(nodes.findAllByProcessIdAndProcessVersion(1, 2)).thenReturn(List.of(before, node, new ProcessNodeEntity().setId(4)));
        when(edges.findAllByProcessIdAndProcessVersion(1, 2)).thenReturn(List.of(
                new ProcessEdgeEntity().setFromNodeId(2).setToNodeId(3), new ProcessEdgeEntity().setFromNodeId(3).setToNodeId(2)));
        var layout = action.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(null, mock(), mock(), node));
        var options = layout.findChild("firstDataKey", SelectInputElement.class).orElseThrow().getOptions();
        assertEquals(1, options.size());
        assertEquals("approval", options.getFirst().getValue());
        assertEquals("Pdf", action.cleanConfigurationForExport(action.getInitialConfiguration()).getLiteral("scope"));
        assertEquals("output", action.getPorts(config).getFirst().key());
        config.scope = "Pdf";
        config.firstDataKey = "deleted";
        var authoring = new ProcessNodeConfigurationValidationContext<>(node, config, mock(DerivedRuntimeElementData.class), ProcessNodeConfigurationValidationPhase.Authoring);
        assertTrue(action.validateConfiguration(authoring).containsKey("firstDataKey"));
        config.firstDataKey = "approval";
        assertNull(action.validateConfiguration(authoring));
        var runtime = new ProcessNodeConfigurationValidationContext<>(node, config, mock(DerivedRuntimeElementData.class), ProcessNodeConfigurationValidationPhase.Runtime);
        assertNull(action.validateConfiguration(runtime));
        config.scope = null;
        assertTrue(action.validateConfiguration(runtime).containsKey("scope"));
        config.scope = "unknown";
        assertTrue(action.validateConfiguration(runtime).containsKey("scope"));
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> action.init(context));
    }

    @ParameterizedTest
    @EnumSource(ExportScope.class)
    void createsOneAttachmentAndKeepsProcessData(ExportScope scope) throws Exception {
        config.scope = scope.name();
        var key = UUID.randomUUID();
        var result = new ProcessInstanceExportService.Result("Result.pdf", new byte[]{1, 2}, Instant.EPOCH, 4);
        when(exports.forAction(context, scope, null, null)).thenReturn(result);
        when(files.getMaxFileSizeInBytes()).thenReturn(2L);
        when(sets.create(any())).thenAnswer(call -> call.<ProcessInstanceAttachmentSetEntity>getArgument(0).setId(12));
        when(files.create(any())).thenAnswer(call -> call.<ProcessInstanceAttachmentEntity>getArgument(0).setKey(key));
        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, action.init(context));
        assertEquals("output", completed.getViaPort());
        assertEquals(Map.of("a", "kept"), completed.getProcessData());
        assertEquals(action.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()), completed.getNodeData().keySet());
        assertEquals(scope.mimeType(), completed.getNodeData().get("mimeType"));
        assertEquals(key.toString(), completed.getNodeData().get("attachmentKey"));
        assertEquals(4, completed.getNodeData().get("taskCount"));
        task.setNodeData(completed.getNodeData());
        var summary = action.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                config, node, instance, task, null, null, null, completed.getViaPort()));
        assertTrue(summary.contains("[Result\\.pdf](/api/process-instance-attachments/" + key + "/file/?download=false)"));
        assertFalse(summary.contains("Export herunterladen"));
        assertEquals("export", action.getMetadata(node, config, ProcessNodeDefinitionMetadata.empty()).forwardedAttachmentSets().getFirst().dataKey());
        verify(sets).create(argThat(s -> s.getProcessInstanceId() == 17 && s.getProcessInstanceTaskId() == 42
                && s.getDataKey().equals("export") && s.getName().equals(result.fileName())));
        verify(files).create(argThat(f -> f.getAttachmentSetId() == 12 && Arrays.equals(f.getFileBytes(), result.bytes())));
    }

    @Test
    void reusesPersistedExportOfFailedAttemptOnly() throws Exception {
        config.scope = "Pdf";
        task.setRestartForTaskId(41L);
        var key = UUID.randomUUID();
        var previous = new ProcessInstanceTaskEntity().setId(41L).setProcessInstanceId(17L).setProcessNodeId(3)
                .setStarted(Instant.EPOCH).setNodeData(Map.of("taskCount", 3, "attachmentKey", key.toString(), "scope", "Pdf"));
        when(tasks.findById(41L)).thenReturn(Optional.of(previous));
        when(sets.retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(17L, 41L, "export"))
                .thenReturn(Optional.of(new ProcessInstanceAttachmentSetEntity().setId(9)));
        var file = ProcessInstanceAttachmentEntity.of("Earlier.pdf", 1, 17L, 41L, new byte[]{1})
                .setKey(key).setSizeInBytes(1L);
        var other = ProcessInstanceAttachmentEntity.of("Other.pdf", 1, 17L, 41L, new byte[]{1})
                .setKey(UUID.randomUUID()).setSizeInBytes(1L);
        when(files.findAllByAttachmentSetId(9)).thenReturn(List.of(other, file));
        assertEquals(file.getKey().toString(), action.init(context).getNodeData().get("attachmentKey"));
        config.scope = "Instance";
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> action.init(context));
        config.scope = "Pdf";
        file.setProcessInstanceTaskId(123L);
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> action.init(context));
        verifyNoInteractions(exports);
        verify(files, never()).create(any());
    }

    @Test
    void rejectsOversizedResultBeforeCreatingAnAttachmentSet() throws Exception {
        config.scope = "Instance";
        when(exports.forAction(context, ExportScope.Instance, null, null)).thenReturn(
                new ProcessInstanceExportService.Result("Archiv.zip", new byte[3], Instant.EPOCH, 2));
        when(files.getMaxFileSizeInBytes()).thenReturn(2L);
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> action.init(context));
        verify(sets, never()).create(any());
        verify(files, never()).create(any());
    }

    @Test
    void reportsFailuresBeforeCreatingAnAttachment() throws Exception {
        config.scope = "Pdf";
        when(exports.forAction(context, ExportScope.Pdf, null, null)).thenThrow(ResponseException.internalServerError());
        assertThrows(ProcessNodeExecutionExceptionIO.class, () -> action.init(context));
        verifyNoInteractions(files);
    }
}
