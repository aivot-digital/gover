package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.content.ProcessAttachmentDisplayContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.IsoTimestampUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimpleSignatureActionNodeV1Test {
    private static final UUID FILE_KEY = UUID.randomUUID();
    private static final Map<String, Object> PROCESS_DATA = Map.of("case", "open");

    private final AssignmentContextAssigneeResolverService assigneeResolver = mock(AssignmentContextAssigneeResolverService.class);
    private final ProcessInstanceAttachmentSetService attachmentSets = mock(ProcessInstanceAttachmentSetService.class);
    private final ProcessInstanceAttachmentService attachments = mock(ProcessInstanceAttachmentService.class);
    private final StorageService storage = mock(StorageService.class);
    private final SimpleSignatureActionNodeV1 node = new SimpleSignatureActionNodeV1(assigneeResolver,
            new SimpleSignatureSupport(attachmentSets, attachments, storage));
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(3L).setAssignedUserId("owner");
    private final ProcessNodeEntity processNode = new ProcessNodeEntity().setId(4).setProcessId(1).setProcessVersion(2);
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(5L)
            .setPreviousProcessNodeId(8).setPreviousProcessInstanceTaskId(80L);
    private final ProcessExecutionData executionData = new ProcessExecutionData().addProcessData(PROCESS_DATA);
    private final AssignmentContextInputElementValue assignment = new AssignmentContextInputElementValue()
            .setDomainAndUserSelection(List.of(new DomainAndUserSelectInputElementValue("user", "assigned-user")));
    private final SimpleSignatureActionNodeV1Config configuration = new SimpleSignatureActionNodeV1Config();
    private final ProcessNodeExecutionLogger logger = mock(ProcessNodeExecutionLogger.class);
    private final UserEntity signer = new UserEntity().setId("actual-signer").setFullName("Ada Beispiel");

    @BeforeEach
    void configure() throws Exception {
        configuration.assignmentContext = assignment;
        configuration.attachmentSetDataKeys = List.of("contract");
        var attachmentSet = new ProcessInstanceAttachmentSetEntity().setId(7);
        var file = new ProcessInstanceAttachmentEntity().setKey(FILE_KEY).setFileName("Vertrag.pdf")
                .setProcessInstanceId(3L).setStorageProviderId(2).setStoragePathFromRoot("contract.pdf");
        when(assigneeResolver.resolveAssignee(1, 2, 3L, 4, 5L, 80L, "owner",
                assignment, List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)))
                .thenReturn(Optional.of("assigned-user"));
        when(attachmentSets.findAllByProcessInstanceIdAndDataKey(3L, "contract")).thenReturn(List.of(attachmentSet));
        when(attachments.findAllByAttachmentSetId(7)).thenReturn(List.of(file));
        when(attachments.retrieve(FILE_KEY)).thenReturn(Optional.of(file));
        when(storage.getDocumentContent(2, "contract.pdf")).thenAnswer(invocation -> fileBytes("abc"));
    }

    @Test
    void bindsTheResolvedSelectionToTheStaffTaskAndRestrictsSuggestionsToTaskEditors() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(1), new ProcessVersionEntity().setProcessVersion(2), processNode));
        var selection = layout.findChild("assignmentContext_selection", DomainAndUserSelectInputElement.class).orElseThrow();
        var access = selection.getProcessAccessConstraint();
        assertEquals(1, access.getProcessId());
        assertEquals(2, access.getProcessVersion());
        assertEquals(List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK), access.getRequiredPermissions());

        var values = new EffectiveElementValues();
        values.put(selection.getId(), assignment.getDomainAndUserSelection());
        var mapped = ElementPOJOMapper.mapToPOJO(values, node.getNodeConfigurationClass());
        var resolved = node.getTaskAssignmentContext(mapped).orElseThrow();
        assertEquals(selection.getId(), resolved.getSelectionFieldId());
        assertEquals(assignment.getDomainAndUserSelection(), resolved.getDomainAndUserSelection());
    }

    @Test
    void exposesExactFileAndRecordsTheActingStaffMember() throws Exception {
        var assigned = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, node.init(initContext()));
        assertEquals("assigned-user", assigned.getAssignedUserId());
        assertEquals("processing", assigned.getNewDeadlineKey());
        assertEquals(PROCESS_DATA, assigned.getProcessData());
        task.setNodeData(assigned.getNodeData()).setProcessData(assigned.getProcessData());

        var view = node.getStaffTaskView(staffContext());
        assertEquals("Dokumente elektronisch signieren", view.events().getFirst().label());
        var display = assertInstanceOf(GroupLayoutElement.class, view.layout())
                .findChild("signature-files", ProcessAttachmentDisplayContentElement.class).orElseThrow();
        assertEquals(List.of(new ProcessAttachmentDisplayContentElement.Attachment(FILE_KEY, "Vertrag.pdf")), display.getTaskAttachments());
        var declaration = view.layout().findChild("signature-declaration", RichTextContentElement.class).orElseThrow();
        assertTrue(declaration.getContent().contains(SimpleSignatureSupport.DECLARATION));
        assertTrue(view.data().isEmpty());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.onEventFromStaffTaskView(staffContext(), new AuthoredElementValues(), "sign").orElseThrow());

        assertEquals(node.getPorts(configuration).getFirst().key(), completed.getViaPort());
        assertEquals(PROCESS_DATA, completed.getProcessData());
        assertEquals(node.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()), completed.getNodeData().keySet());
        var document = SimpleSignatureSupport.entries(completed.getNodeData(), "documents").getFirst();
        assertEquals(FILE_KEY.toString(), document.get("attachmentKey"));
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", document.get("sha256"));
        var signature = SimpleSignatureSupport.entries(completed.getNodeData(), "signatures").getFirst();
        assertEquals("actual-signer", signature.get("userId"));
        assertEquals("Ada Beispiel", signature.get("name"));
        assertEquals(SimpleSignatureSupport.DECLARATION, signature.get("declaration"));
        var signedAt = (String) signature.get("signedAt");
        assertEquals(IsoTimestampUtils.toOffsetString(OffsetDateTime.parse(signedAt).toInstant()), signedAt);
    }

    @Test
    void showsTheRecordedDeclarationAfterSigning() throws Exception {
        var pending = new LinkedHashMap<>(node.init(initContext()).getNodeData());
        pending.put("signingDeclaration", "Ich unterzeichne den Vertrag in der angezeigten Fassung.");
        task.setNodeData(pending);
        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.onEventFromStaffTaskView(staffContext(), new AuthoredElementValues(), "sign").orElseThrow());
        task.setNodeData(completed.getNodeData()).setStatus(ProcessTaskStatus.Completed);

        var recordedDeclaration = SimpleSignatureSupport.entries(completed.getNodeData(), "signatures").getFirst().get("declaration");
        var declaration = node.getStaffTaskView(staffContext()).layout()
                .findChild("signature-declaration", RichTextContentElement.class).orElseThrow();
        assertTrue(declaration.getContent().endsWith("\n\n> " + recordedDeclaration), declaration::getContent);
    }

    @Test
    void keepsTheDeclarationForTasksThatWereStartedBeforeTheCopyChange() throws Exception {
        var pending = new LinkedHashMap<>(node.init(initContext()).getNodeData());
        pending.remove("signingDeclaration");
        task.setNodeData(pending);
        var declaration = node.getStaffTaskView(staffContext()).layout()
                .findChild("signature-declaration", RichTextContentElement.class).orElseThrow();

        var result = node.onEventFromStaffTaskView(staffContext(), new AuthoredElementValues(), "sign").orElseThrow();
        var signed = SimpleSignatureSupport.entries(result.getNodeData(), "signatures").getFirst().get("declaration");

        assertEquals("Ich unterzeichne die hier aufgeführten Anlagen mit einer einfachen elektronischen Signatur.", signed);
        assertTrue(declaration.getContent().contains((String) signed));
    }

    @Test
    void rejectsUnavailableOrChangedFilesAndUnknownEvents() throws Exception {
        task.setNodeData(node.init(initContext()).getNodeData());
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(staffContext(), new AuthoredElementValues(), "other"));

        when(storage.getDocumentContent(2, "contract.pdf")).thenAnswer(invocation -> fileBytes("different"));
        var changed = assertThrows(ProcessNodeExecutionExceptionTaskInvalidated.class,
                () -> node.onEventFromStaffTaskView(staffContext(), new AuthoredElementValues(), "sign"));
        assertTrue(changed.getMessage().contains("wurde geändert"));
        assertTrue(changed.getHistoryMessage().contains("Vertrag.pdf"));
        assertFalse(changed.getMessage().contains("Vertrag.pdf"));

        when(attachments.retrieve(FILE_KEY)).thenReturn(Optional.empty());
        var missing = assertThrows(ProcessNodeExecutionExceptionTaskInvalidated.class,
                () -> node.onEventFromStaffTaskView(staffContext(), new AuthoredElementValues(), "sign"));
        assertTrue(missing.getMessage().contains("nicht mehr verfügbar"));
        assertTrue(missing.getHistoryMessage().contains("führen Sie die Aufgabe erneut aus"));
        assertEquals(List.of(), SimpleSignatureSupport.entries(task.getNodeData(), "signatures"));
    }

    @Test
    void transientStorageFailureDoesNotInvalidateThePreparedSigningTask() throws Exception {
        task.setNodeData(node.init(initContext()).getNodeData());
        when(storage.getDocumentContent(2, "contract.pdf")).thenThrow(ResponseException.internalServerError());

        assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.onEventFromStaffTaskView(staffContext(), new AuthoredElementValues(), "sign"));
        assertEquals(List.of(), SimpleSignatureSupport.entries(task.getNodeData(), "signatures"));
    }

    @Test
    void rejectsMissingAssignmentAndMissingOrUnreadableDocuments() throws Exception {
        when(storage.getDocumentContent(2, "contract.pdf")).thenThrow(ResponseException.notFound());
        assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(initContext()));

        configuration.attachmentSetDataKeys = List.of("empty-set");
        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(initContext()));
        configuration.attachmentSetDataKeys = List.of();
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext()));

        when(assigneeResolver.resolveAssignee(1, 2, 3L, 4, 5L, 80L, "owner",
                assignment, List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)))
                .thenReturn(Optional.empty());
        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> node.init(initContext()));
        configuration.assignmentContext = null;
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext()));
        assertEquals(node.getPorts(configuration), node.getPorts(new SimpleSignatureActionNodeV1Config()));
    }

    @Test
    void removesTheAssignmentOnExportAndKeepsTheAttachmentSelection() {
        var authored = new AuthoredElementValues();
        var id = SimpleSignatureActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID;
        authored.putLiteral(id, Map.of());
        authored.putLiteral(AssignmentContextPreset.selectionId(id), assignment.getDomainAndUserSelection());
        authored.putLiteral(AssignmentContextPreset.generalId(id), "uninvolvedUser");
        authored.putLiteral(AssignmentContextPreset.repeatId(id), "previousIterationAssignee");
        authored.putLiteral("attachmentSetDataKeys", List.of("contract"));
        var exported = node.cleanConfigurationForExport(authored);
        assertEquals(1, exported.size());
        assertEquals(List.of("contract"), exported.getLiteral("attachmentSetDataKeys"));
    }

    private ProcessNodeExecutionInitContext<SimpleSignatureActionNodeV1Config> initContext() {
        return new ProcessNodeExecutionInitContext<>(logger, processNode, instance, task, null, executionData, configuration);
    }

    private ProcessNodeExecutionContextUIStaff<SimpleSignatureActionNodeV1Config> staffContext() {
        return new ProcessNodeExecutionContextUIStaff<>(logger, processNode, instance, task, null, signer, configuration, executionData);
    }

    private static ByteArrayInputStream fileBytes(String content) {
        return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
    }
}
