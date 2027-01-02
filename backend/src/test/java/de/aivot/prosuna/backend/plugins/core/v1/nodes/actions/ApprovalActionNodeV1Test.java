package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.communication.services.IdentityCommunicationAvailabilityService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.ProcessExecutionSummaryContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.MultiCheckboxInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.MultiCheckboxInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.UiStructureReferenceElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeProcessDataReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.IfFlowControlNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.plugins.form.v1.nodes.FormTriggerNodeV1;
import de.aivot.prosuna.backend.process.controllers.ProcessController;
import de.aivot.prosuna.backend.process.entities.ProcessEdgeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.repositories.VPotentialProcessInstanceAccessRepository;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.ProcessDefinitionCountService;
import de.aivot.prosuna.backend.process.services.ProcessEdgeService;
import de.aivot.prosuna.backend.process.services.ProcessExportService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAccessControlPresetService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodePortResolutionCache;
import de.aivot.prosuna.backend.process.services.ProcessNodePortResolver;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.ProcessVersionDraftGuard;
import de.aivot.prosuna.backend.process.services.ProcessVersionService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.Page;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static de.aivot.prosuna.backend.TestData.authored;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ApprovalActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;

    private TestAssignmentContextAssigneeResolverService assigneeResolverService;
    private ApprovalActionNodeV1 node;
    private ProcessNodeRepository nodes;
    private ProcessEdgeRepository edges;
    private ProcessInstanceTaskRepository tasks;
    private PermissionService permissions;

    @BeforeEach
    void setUp() {
        assigneeResolverService = new TestAssignmentContextAssigneeResolverService();
        nodes = mock(ProcessNodeRepository.class);
        edges = mock(ProcessEdgeRepository.class);
        tasks = mock(ProcessInstanceTaskRepository.class);
        permissions = mock(PermissionService.class);
        var form = mock(FormTriggerNodeV1.class);
        when(form.getKey()).thenReturn("de.aivot.form.form");
        when(form.getMajorVersion()).thenReturn(1);
        when(form.getType()).thenReturn(ProcessNodeType.Trigger);
        var nodeDefinitions = new ProcessNodeDefinitionService(List.of(form, new IfFlowControlNodeV1(null, null)));
        node = new ApprovalActionNodeV1(
                assigneeResolverService,
                new ElementDataTransformService(),
                derivationService(),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new ApprovalReviewHistory(nodes, edges, tasks, permissions, nodeDefinitions)
        );
    }

    @Test
    void offersTheManualPhaseDeadline() {
        var config = new ApprovalActionNodeV1Config();
        assertEquals(List.of("approval"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
        assertEquals(List.of("approved", "rejected"), node.getPorts(config).stream().map(port -> port.key()).toList());
    }

    @Test
    void init_AssignsResolvedUser() throws Exception {
        assigneeResolverService.result = Optional.of("user-1");

        var processData = new ProcessExecutionData()
                .addProcessData(Map.of("approvalValue", "Freizugebender Inhalt"))
                .addProcessMetadata(Map.of("instanceId", PROCESS_INSTANCE_ID));

        var result = node.init(new ProcessNodeExecutionInitContext(
                logger(),
                processNode(dataModeConfiguration()),
                processInstance("process-owner"),
                task(77L, Map.of(), Map.of("approvalValue", "Freizugebender Inhalt")),
                null,
                processData,
                nodeConfiguration(dataModeConfiguration())
        ));
        assertEquals("approval", result.getNewDeadlineKey());

        var taskAssigned = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, result);
        assertEquals("user-1", taskAssigned.getAssignedUserId());
        assertEquals(Map.of("approvalValue", "Freizugebender Inhalt"), taskAssigned.getProcessData());
        assertEquals(Map.of(), taskAssigned.getNodeData());
        assertTrue(!taskAssigned.getProcessData().containsKey("$"));
        assertEquals(PROCESS_ID, assigneeResolverService.processId);
        assertEquals(PROCESS_VERSION, assigneeResolverService.processVersion);
        assertEquals(PROCESS_INSTANCE_ID, assigneeResolverService.processInstanceId);
        assertEquals(77L, assigneeResolverService.previousProcessInstanceTaskId);
        assertEquals("process-owner", assigneeResolverService.processInstanceAssignedUserId);
        assertEquals(assignmentContext(), assigneeResolverService.assignmentContext);
        assertEquals(List.of("process_instance.edit_task"), assigneeResolverService.requiredPermissions);
    }

    @Test
    void init_RejectsAssignmentContextWithoutSelection() {
        var processData = new ProcessExecutionData()
                .addProcessData(Map.of("approvalValue", "Freizugebender Inhalt"));

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidAssignment.class,
                () -> node.init(new ProcessNodeExecutionInitContext(
                        logger(),
                        processNode(configurationWithPreferenceOnlyAssignmentContext()),
                        processInstance("process-owner"),
                        task(77L, Map.of(), Map.of("approvalValue", "Freizugebender Inhalt")),
                        null,
                        processData,
                        nodeConfiguration(configurationWithPreferenceOnlyAssignmentContext())
                ))
        );
        assertEquals(
                "Für „Freigabe“ konnte keine zuständige Person ermittelt werden. Prüfen Sie, ob Personen im Personenkreis den Vorgang anzeigen und die Aufgabe bearbeiten dürfen.",
                exception.getMessage()
        );
    }

    @Test
    void getStaffTaskView_RendersConfiguredDataSummaryUi() throws Exception {
        var processData = Map.<String, Object>of(
                "approvalValue", "Freizugebender Inhalt", "approvalRemark", "Anderer Wert im Vorgang"
        );

        var context = new ProcessNodeExecutionContextUIStaff<>(
                logger(),
                processNode(dataModeConfiguration()),
                processInstance("process-owner"),
                task(77L, Map.of("approvalRemark", "<p>Schon geprüft</p>"), processData),
                null,
                user("staff-1"),
                nodeConfiguration(dataModeConfiguration()),
                currentProcessData(processData)
        );

        var view = node.getStaffTaskView(context);
        var layout = (GroupLayoutElement) view.layout();
        var dataSummary = layout.findChild("approval-data-root", GroupLayoutElement.class).orElseThrow();
        var remarkField = layout.findChild("approvalRemark", RichTextInputElement.class).orElseThrow();
        assertTrue(dataSummary.findChild("approvalValue", TextInputElement.class).isPresent());
        assertNotSame(context.getConfigurationOfExecutingNode().dataContent, dataSummary);
        assertEquals(6.0, remarkField.getWeight());
        assertTrue(layout.findChild("approval-actions-spacer").isPresent());

        var data = view.data();
        assertEquals("Freizugebender Inhalt", data.getLiteral("approvalValue"));
        assertNull(data.getLiteral("approvalRemark"));
        assertEquals(
                List.of(
                        new TaskViewEvent("Freigabe erteilen", "approve"),
                        new TaskViewEvent("Freigabe ablehnen", "reject")
                ),
                view.events()
        );
    }

    @Test
    void getStaffTaskView_LoadsSavedDraftSnapshotFromRuntimeData() throws Exception {
        var processData = Map.<String, Object>of("approvalValue", "Freizugebender Inhalt");

        var context = new ProcessNodeExecutionContextUIStaff(
                logger(),
                processNode(dataModeConfiguration()),
                processInstance("process-owner"),
                task(
                        77L,
                        Map.of(
                                ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY,
                                authored(
                                        "approvalValue", "Freizugebender Inhalt",
                                        "approvalRemark", "<p>Schon geprüft</p>"
                                )
                        ),
                        Map.of(),
                        processData
                ),
                null,
                user("staff-1"),
                nodeConfiguration(dataModeConfiguration()),
                currentProcessData(processData)
        );

        var data = node.getStaffTaskView(context).data();
        assertEquals("Freizugebender Inhalt", data.getLiteral("approvalValue"));
        assertEquals("<p>Schon geprüft</p>", data.getLiteral("approvalRemark"));
    }

    @Test
    void getStaffTaskViewData_DoesNotTreatOtherRuntimeDataAsASavedDraft() throws Exception {
        var configuration = dataModeConfiguration();
        var processData = Map.<String, Object>of("approvalValue", "Current process value");
        var context = new ProcessNodeExecutionContextUIStaff(
                logger(), processNode(configuration), processInstance("process-owner"),
                task(77L, Map.of("approvalValue", "Not a draft", "internalState", "waiting"), Map.of(), processData),
                null, user("staff-1"), nodeConfiguration(configuration), currentProcessData(processData)
        );

        var data = node.getStaffTaskView(context).data();
        assertEquals("Current process value", data.getLiteral("approvalValue"));
        assertFalse(data.containsKey("internalState"));
    }

    @ParameterizedTest
    @CsvSource({
            "approve, approved, erteilt, <p><strong>50 %</strong> erfüllt</p>",
            "approve, approved, erteilt, <p>50 %% erfüllt</p>",
            "reject, rejected, abgelehnt, <p><strong>50 %</strong> erfüllt</p>",
            "reject, rejected, abgelehnt, <p>50 %% erfüllt</p>",
            "reject, rejected, abgelehnt,"
    })
    void onEventFromStaffTaskView_CompletesTaskViaSelectedPort(String event, String expectedDecision,
                                                             String decisionLabel, String remark) throws Exception {
        var processData = Map.<String, Object>of(
                "approvalValue", "Freizugebender Inhalt",
                "unrelatedValue", "bleibt erhalten"
        );
        var update = authored("approvalValue", "Geprüfter Inhalt");
        if (remark != null) {
            update.putLiteral("approvalRemark", remark);
        }

        var events = new ArrayList<ProcessInstanceEventEntity>();
        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(events::add),
                        processNode(dataModeConfiguration()),
                        processInstance("process-owner"),
                        task(77L, Map.of(), processData),
                        null,
                        user("staff-1"),
                        nodeConfiguration(dataModeConfiguration()),
                        currentProcessData(processData)
                ),
                update,
                event
        );

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());
        assertEquals(expectedDecision, completed.getViaPort());
        assertEquals(expectedDecision, completed.getNodeData().get("decision"));
        assertEquals(remark, completed.getNodeData().get("remark"));
        assertEquals("staff-1", completed.getNodeData().get("processedByUserId"));
        assertInstanceOf(Instant.class, completed.getNodeData().get("processedAt"));
        assertEquals(node.getOutputs().stream().map(output -> output.key()).toList(),
                List.copyOf(completed.getNodeData().keySet()));
        assertEquals(remark, ((Map<?, ?>) completed.getNodeData().get("unmapped")).get("approvalRemark"));
        assertEquals(1, events.size());
        assertEquals("Die Freigabe wurde durch „Staff User“ " + decisionLabel + "."
                        + (remark == null ? "" : " Der folgende Vermerk wurde angegeben: " + remark),
                events.getFirst().getMessage());
        assertEquals(
                Map.of(
                        "approvalValue", "Geprüfter Inhalt",
                        "unrelatedValue", "bleibt erhalten"
                ),
                completed.getProcessData()
        );
    }

    @Test
    void onEventResolvesVisibilityAgainstCurrentProcessData() throws Exception {
        var configuration = dataModeConfiguration();
        var config = nodeConfiguration(configuration);
        var field = config.dataContent.findChild("approvalValue", TextInputElement.class).orElseThrow();
        field.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of("equals",
                new NoCodeProcessDataReference("status"), NoCodeStaticValue.of("bereit"))));
        var processData = Map.<String, Object>of("status", "bereit", "approvalValue", "Vorher");
        var context = new ProcessNodeExecutionContextUIStaff<>(logger(), processNode(configuration),
                processInstance("process-owner"), task(77L, Map.of(), processData), null, user("staff-1"),
                config, currentProcessData(processData));

        var result = node.onEventFromStaffTaskView(context, authored("approvalValue", "Geprüft"), "approve").orElseThrow();

        assertEquals(Map.of("status", "bereit", "approvalValue", "Geprüft"), result.getProcessData());
    }

    @Test
    void configurationOffersTheReviewModesInDisplayOrder() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(PROCESS_ID), new ProcessVersionEntity().setProcessVersion(PROCESS_VERSION),
                processNode(new AuthoredElementValues())
        ));

        var mode = layout.findChild(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID, SelectInputElement.class).orElseThrow();
        assertEquals("Was soll zur Prüfung angezeigt werden?", mode.getLabel());
        assertEquals(List.of("previousNodes", "data", "custom"), mode.getOptions().stream()
                .map(SelectInputElementOption::getValue).toList());
        assertEquals(List.of("Auszug aus dem Vorgangsverlauf", "Datenansicht", "Eigener Text"), mode.getOptions().stream()
                .map(SelectInputElementOption::getLabel).toList());

        var configuration = authored("criteria", "Unterlagen prüfen", "assignmentContext", assignmentContext());
        var derived = derivationService().derive(new ElementDerivationRequest(layout, configuration), InputModeEvaluationContext.Authoring);
        assertFalse(derived.hasAnyError());
        assertEquals("previousNodes", derived.getEffectiveValues().get(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID));
    }

    @Test
    void configurationOffersOnlyUpstreamDataKeysAndValidatesSelectionInBothPhases() throws Exception {
        var approval = processNode(new AuthoredElementValues());
        var upstream = reviewNode(77, "check", "Unterlagen prüfen");
        var earlier = reviewNode(76, "receive", "Unterlagen erhalten");
        var unrelated = reviewNode(78, "other", "Anderer Schritt");
        when(edges.findAllByProcessIdAndProcessVersion(PROCESS_ID, PROCESS_VERSION)).thenReturn(List.of(
                edge(76, 77), edge(77, NODE_ID), edge(NODE_ID, 76)
        ));
        when(nodes.findAllByProcessIdAndProcessVersion(PROCESS_ID, PROCESS_VERSION))
                .thenReturn(List.of(approval, upstream, earlier, unrelated));
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(PROCESS_ID), new ProcessVersionEntity().setProcessVersion(PROCESS_VERSION), approval
        ));
        var selection = layout.findChild("previousNodes", MultiCheckboxInputElement.class).orElseThrow();
        assertTrue(selection.getHint().startsWith("Ohne Auswahl zeigt die Aufgabe die jüngste verfügbare Zusammenfassung"));
        assertEquals(List.of("receive", "check"), selection.getOptions().stream()
                .map(MultiCheckboxInputElementOption::getValue).toList());
        var group = layout.findChild("assignmentContext", AssignmentContextPreset.class).orElseThrow();
        var assignment = group.findChild(AssignmentContextPreset.selectionId(group.getId()),
                DomainAndUserSelectInputElement.class).orElseThrow();
        assertEquals(List.of("process_instance.edit_task", "process_instance.read"),
                assignment.getProcessAccessConstraint().getRequiredPermissions());
        var configuration = historyModeConfiguration(List.of("check"));
        var derivation = derivationService();
        for (var phase : List.of(InputModeEvaluationContext.Authoring, InputModeEvaluationContext.Runtime)) {
            assertFalse(derivation.derive(new ElementDerivationRequest(layout, configuration), phase).hasAnyError());
            assertFalse(derivation.derive(new ElementDerivationRequest(layout, historyModeConfiguration(List.of())), phase).hasAnyError());
            assertTrue(derivation.derive(new ElementDerivationRequest(layout, historyModeConfiguration(List.of("other"))), phase).hasAnyError());
        }
        assertEquals(List.of("check"), node.cleanConfigurationForExport(configuration.clone()).getLiteral("previousNodes"));
        assertFalse(node.cleanConfigurationForExport(configuration.clone()).containsKey("assignmentContext"));
    }

    @Test
    void configurationWithoutContentModeStillUsesTheDataView() throws Exception {
        var configuration = dataModeConfiguration();
        configuration.remove("contentMode");
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(PROCESS_ID), new ProcessVersionEntity().setProcessVersion(PROCESS_VERSION),
                processNode(configuration)
        ));

        var derived = derivationService().derive(new ElementDerivationRequest(layout, configuration), InputModeEvaluationContext.Runtime);

        assertFalse(derived.hasAnyError());
        assertEquals("data", derived.getEffectiveValues().get("contentMode"));
        assertInstanceOf(GroupLayoutElement.class, derived.getEffectiveValues().get("dataContent"));
    }

    @Test
    void copyingAProcessVersionPreservesAnImplicitDataView() throws Exception {
        var sourceConfiguration = dataModeConfiguration();
        sourceConfiguration.remove(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID);
        var sourceNode = processNode(sourceConfiguration);
        when(nodes.findAllByProcessIdAndProcessVersion(PROCESS_ID, PROCESS_VERSION)).thenReturn(List.of(sourceNode));
        when(nodes.saveAndFlush(any(ProcessNodeEntity.class)))
                .thenAnswer(invocation -> invocation.<ProcessNodeEntity>getArgument(0).setId(NODE_ID + 1));

        var process = new ProcessEntity().setId(PROCESS_ID);
        var sourceVersionId = ProcessVersionEntityId.of(PROCESS_ID, PROCESS_VERSION);
        var sourceVersion = new ProcessVersionEntity().setProcessVersion(PROCESS_VERSION).setStatus(ProcessVersionStatus.Published);
        var processes = mock(ProcessRepository.class);
        var versions = mock(ProcessVersionRepository.class);
        var processService = mock(ProcessService.class);
        var versionService = mock(ProcessVersionService.class);
        when(processes.findById(PROCESS_ID)).thenReturn(Optional.of(process));
        when(versions.maxVersionForProcessDefinition(PROCESS_ID)).thenReturn(Optional.of(PROCESS_VERSION));
        when(processService.retrieve(PROCESS_ID)).thenReturn(Optional.of(process));
        when(versionService.retrieve(sourceVersionId)).thenReturn(Optional.of(sourceVersion));
        when(versionService.create(any(ProcessVersionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var userService = mock(UserService.class);
        when(userService.fromJWT(null)).thenReturn(Optional.of(user("staff-1")));
        var presets = mock(ProcessInstanceAccessControlPresetService.class);
        when(presets.performList(any(), any(), any())).thenReturn(Page.empty());
        var providers = new ProcessNodeDefinitionService(List.of(node));
        var mapper = JsonMapperTestUtils.createMapper();
        var nodeService = new ProcessNodeService(
                nodes, providers, derivationService(), userService, processes, versions, edges,
                new ProsunaConfig(), mock(IdentityCommunicationAvailabilityService.class), permissions, mock(ProcessNodePortResolver.class),
                new ProcessNodePortResolutionCache(mapper), mock(ProcessVersionDraftGuard.class)
        );
        var controller = new ProcessController(
                mock(AuditService.class), userService, processService, mock(DepartmentService.class), permissions,
                mock(ProcessExportService.class), versions, versionService, nodeService, mock(ProcessEdgeService.class),
                presets, providers, mapper, mock(ProcessDefinitionCountService.class)
        );

        var draft = controller.newVersionFromExisting(null, PROCESS_ID, PROCESS_VERSION);

        var savedNode = ArgumentCaptor.forClass(ProcessNodeEntity.class);
        verify(nodes).saveAndFlush(savedNode.capture());
        assertEquals(draft.getProcessVersion(), savedNode.getValue().getProcessVersion());
        when(versions.findById(ProcessVersionEntityId.of(PROCESS_ID, draft.getProcessVersion()))).thenReturn(Optional.of(draft));

        var copiedConfig = nodeService.deriveConfiguration(savedNode.getValue(), node, user("staff-1"), false).configuration();
        assertEquals("data", copiedConfig.contentMode);
        assertEquals("approvalValue", copiedConfig.dataContent.findChild("approvalValue", TextInputElement.class)
                .orElseThrow().getDestinationKey());
    }

    @Test
    void uiStructureReferencesOnlyUseTheDataViewWhileItIsShown() throws Exception {
        var sourceConfiguration = dataModeConfiguration();
        sourceConfiguration.remove(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID);
        var source = processNode(sourceConfiguration).setId(NODE_ID + 1).setDataKey("source");
        var target = processNode(dataModeConfiguration("target_root", reference("reference", "source")));

        var derived = deriveReferencingNode(source, target);
        assertNull(derived.getElementStates().get(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID).getError());
        assertTrue(((GroupLayoutElement) derived.getEffectiveValues().get(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID))
                .findChild("approvalValue").isPresent());

        // The stored data view stays in the configuration when another mode is selected.
        sourceConfiguration.putLiteral(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID, "previousNodes");

        derived = deriveReferencingNode(source, target);
        assertEquals("Element „reference“: Unter dem Datenschlüssel „source“ wurde keine UI-Definition gefunden. Wählen Sie die Quelle neu aus.",
                derived.getElementStates().get(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID).getError());
        assertTrue(((GroupLayoutElement) derived.getEffectiveValues().get(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID))
                .findChild("approvalValue").isEmpty());
    }

    @Test
    void uiStructureReferencesOfNodesInALoopAreReportedAsCycle() throws Exception {
        var source = processNode(dataModeConfiguration("source_root", reference("to_target", "approvalNode")))
                .setId(NODE_ID + 1).setDataKey("source");
        var target = processNode(dataModeConfiguration("target_root", reference("to_source", "source")));

        var error = deriveReferencingNode(source, target)
                .getElementStates().get(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID).getError();

        assertTrue(error.contains("Die UI-Definition verweist auf sich selbst."), error);
    }

    private DerivedRuntimeElementData deriveReferencingNode(ProcessNodeEntity source, ProcessNodeEntity target) throws Exception {
        when(nodes.findAllByProcessIdAndProcessVersion(PROCESS_ID, PROCESS_VERSION)).thenReturn(List.of(source, target));
        when(edges.findAllByProcessIdAndProcessVersion(PROCESS_ID, PROCESS_VERSION)).thenReturn(List.of(
                edge(source.getId(), target.getId()).setId(1), edge(target.getId(), source.getId()).setId(2)));
        var processes = mock(ProcessRepository.class);
        when(processes.findById(PROCESS_ID)).thenReturn(Optional.of(new ProcessEntity().setId(PROCESS_ID)));
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(ProcessVersionEntityId.of(PROCESS_ID, PROCESS_VERSION)))
                .thenReturn(Optional.of(new ProcessVersionEntity().setProcessVersion(PROCESS_VERSION)));

        return new ProcessNodeService(
                nodes, new ProcessNodeDefinitionService(List.of(node)), derivationService(), mock(UserService.class),
                processes, versions, edges, new ProsunaConfig(), mock(IdentityCommunicationAvailabilityService.class),
                permissions, mock(ProcessNodePortResolver.class),
                new ProcessNodePortResolutionCache(JsonMapperTestUtils.createMapper()), mock(ProcessVersionDraftGuard.class)
        ).deriveConfiguration(target, node, null, false).derivedRuntimeElementData();
    }

    private static UiStructureReferenceElement reference(String id, String sourceDataKey) {
        var reference = new UiStructureReferenceElement()
                .setSourceNodeDataKey(sourceDataKey)
                .setSourceFieldId(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID);
        reference.setId(id);
        return reference;
    }

    @Test
    void importPrefillsTheModeWithoutOverwritingAnExplicitSelection() {
        var contentModeId = ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID;
        var legacyDataView = dataModeConfiguration();
        legacyDataView.remove(contentModeId);
        assertEquals("data", node.prefillConfigurationOnImport(legacyDataView).getLiteral(contentModeId));

        var withoutDataView = new AuthoredElementValues();
        assertEquals("previousNodes", node.prefillConfigurationOnImport(withoutDataView).getLiteral(contentModeId));

        var customWithInactiveDataView = dataModeConfiguration().putLiteral(contentModeId, "custom");
        assertEquals("custom", node.prefillConfigurationOnImport(customWithInactiveDataView).getLiteral(contentModeId));
    }

    @Test
    void historyModeUsesTheLatestExecutionOnTheActualPathAndKeepsReviewedNames() throws Exception {
        when(nodes.findAllByProcessId(PROCESS_ID)).thenReturn(List.of(
                reviewNode(77, "check", "Unterlagen prüfen"),
                reviewNode(78, "other", "Anderer Schritt")
        ));
        when(tasks.findAllByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(List.of(
                predecessor(1L, 77, null, "Ältere Prüfung"),
                predecessor(2L, 77, 1L, "**Gespeicherte Prüfung**"),
                predecessor(3L, 78, 1L, "Zusammenfassung eines anderen Pfads")
        ));
        var context = historyContext(List.of("check", "other"));

        var view = node.getStaffTaskView(context);
        var layout = (GroupLayoutElement) view.layout();
        assertEquals("Zusammenfassungen zur Prüfung", layout.findChild("approval-content-headline",
                HeadlineContentElement.class).orElseThrow().getContent());
        var decisionHeadline = layout.findChild("approval-decision-headline", HeadlineContentElement.class).orElseThrow();
        assertEquals("Freigabeentscheidung", decisionHeadline.getContent());
        assertEquals("approvalRemark", layout.getChildren().get(layout.getChildren().indexOf(decisionHeadline) + 1).getId());
        var summary = layout.findChild("approval-history-0", ProcessExecutionSummaryContentElement.class).orElseThrow();
        assertEquals("Unterlagen prüfen", summary.getTitle());
        assertNull(summary.getHistoryHref());
        assertEquals("**Gespeicherte Prüfung**", summary.getMarkdown());
        var unvisited = layout.findChild("approval-history-1", ProcessExecutionSummaryContentElement.class).orElseThrow();
        assertEquals("Anderer Schritt", unvisited.getTitle());
        assertNull(unvisited.getHistoryHref());
        assertEquals("Für diesen Schritt ist im bisherigen Prozesspfad keine Ausführung verfügbar.", unvisited.getMarkdown());

        var result = node.onEventFromStaffTaskView(context, new AuthoredElementValues(), "approve").orElseThrow();
        assertEquals(Map.of("reviewedNodes", List.of("Unterlagen prüfen")),
                result.getRuntimeData().get(ExecutionSummaryMarkdown.RUNTIME_KEY));

        var defaultView = node.getStaffTaskView(historyContext(List.of()));
        var defaultLayout = (GroupLayoutElement) defaultView.layout();
        assertEquals("**Gespeicherte Prüfung**",
                defaultLayout.findChild("approval-history-0", ProcessExecutionSummaryContentElement.class).orElseThrow().getMarkdown());
        assertTrue(defaultLayout.findChild("approval-history-1").isEmpty());
    }

    @Test
    void historyModeShowsSelectedExecutionsInPathOrderWithDirectLinks() throws Exception {
        when(permissions.hasProcessPermission("staff-1", PROCESS_ID, "process_definition.read")).thenReturn(true);
        when(nodes.findAllByProcessId(PROCESS_ID)).thenReturn(List.of(
                reviewNode(77, "check", "Unterlagen prüfen"),
                reviewNode(76, "receive", "Unterlagen erhalten"),
                reviewNode(78, "other", "Anderer Schritt")
        ));
        when(tasks.findAllByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(List.of(
                predecessor(2L, 77, 1L, "**Gespeicherte Prüfung**"),
                predecessor(1L, 76, null, null)
        ));

        var layout = (GroupLayoutElement) node.getStaffTaskView(historyContext(List.of("check", "other", "receive"))).layout();

        var summaries = layout.getChildren().stream().filter(ProcessExecutionSummaryContentElement.class::isInstance)
                .map(ProcessExecutionSummaryContentElement.class::cast).toList();
        assertEquals(List.of("Unterlagen erhalten", "Unterlagen prüfen", "Anderer Schritt"),
                summaries.stream().map(ProcessExecutionSummaryContentElement::getTitle).toList());
        assertEquals("/staff/process-instances/99/history?taskId=1", summaries.getFirst().getHistoryHref());
        assertEquals("Für diese Ausführung liegt keine Zusammenfassung vor.", summaries.getFirst().getMarkdown());
        var review = summaries.get(1);
        assertEquals("/staff/process-instances/99/history?taskId=2", review.getHistoryHref());
        assertNull(summaries.getLast().getHistoryHref());

        var mapper = JsonMapperTestUtils.createMapper();
        var payload = mapper.writeValueAsString(review);
        var decoded = mapper.readValue(payload, BaseElement.class);
        assertEquals(review, decoded);
        verify(tasks).findAllByProcessInstanceId(PROCESS_INSTANCE_ID);
        verifyNoMoreInteractions(tasks);
    }

    @Test
    void historyModeChecksReadPermissionOfTheCurrentInstanceBeforeLoadingHistory() throws Exception {
        doThrow(ResponseException.forbidden()).when(permissions)
                .requireProcessInstancePermission("staff-1", PROCESS_INSTANCE_ID, "process_instance.read");
        var context = historyContext(List.of("check"));

        assertThrows(ResponseException.class, () -> node.getStaffTaskView(context));
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context, new AuthoredElementValues(), "approve"));
        verifyNoInteractions(nodes, tasks);

        assigneeResolverService.result = Optional.of("staff-1");
        node.init(new ProcessNodeExecutionInitContext<>(logger(), context.getThisNode(), context.getThisProcessInstance(),
                context.getThisTask(), null, context.getCurrentProcessExecutionData(), context.getConfigurationOfExecutingNode()));
        assertEquals(List.of("process_instance.edit_task"), assigneeResolverService.requiredPermissions);
    }

    @Test
    void historyModeWithoutSelectionSkipsPredecessorsWithoutASummary() throws Exception {
        when(nodes.findAllByProcessId(PROCESS_ID)).thenReturn(List.of(reviewNode(77, "check", "Unterlagen prüfen")));
        when(tasks.findAllByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(List.of(
                predecessor(1L, 77, null, "**Prüfung mit Zusammenfassung**"),
                predecessor(2L, 77, 1L, null)
        ));

        var view = node.getStaffTaskView(historyContext(List.of()));

        assertEquals("**Prüfung mit Zusammenfassung**", ((GroupLayoutElement) view.layout())
                .findChild("approval-history-0", ProcessExecutionSummaryContentElement.class).orElseThrow().getMarkdown());

        var explicitSelection = node.getStaffTaskView(historyContext(List.of("check")));
        assertEquals("Für diese Ausführung liegt keine Zusammenfassung vor.", ((GroupLayoutElement) explicitSelection.layout())
                .findChild("approval-history-0", ProcessExecutionSummaryContentElement.class).orElseThrow().getMarkdown());
    }

    @Test
    void historyModeSkipsFlowControlOnlyWhenNoStepsAreSelected() throws Exception {
        var form = reviewNode(76, "form", "Formulareingang")
                .setProcessNodeDefinitionKey("de.aivot.form.form").setProcessNodeDefinitionVersion(1);
        var condition = reviewNode(77, "condition", "Bedingung prüfen")
                .setProcessNodeDefinitionKey("de.aivot.core.if").setProcessNodeDefinitionVersion(1);
        when(nodes.findAllByProcessId(PROCESS_ID)).thenReturn(List.of(form, condition));
        when(tasks.findAllByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(List.of(
                predecessor(1L, 76, null, "Das Formular wurde übermittelt."),
                predecessor(2L, 77, 1L, "Für die Fortsetzung wurde der Ausgang „Bedingung erfüllt“ gewählt.")
        ));
        when(permissions.hasProcessPermission("staff-1", PROCESS_ID, "process_definition.read")).thenReturn(true);

        var context = historyContext(List.of());
        var layout = (GroupLayoutElement) node.getStaffTaskView(context).layout();

        var summary = layout.findChild("approval-history-0", ProcessExecutionSummaryContentElement.class).orElseThrow();
        assertEquals("Formulareingang", summary.getTitle());
        assertEquals("Das Formular wurde übermittelt.", summary.getMarkdown());
        assertEquals("/staff/process-instances/99/history?taskId=1", summary.getHistoryHref());
        var result = node.onEventFromStaffTaskView(context, new AuthoredElementValues(), "approve").orElseThrow();
        assertEquals(Map.of("reviewedNodes", List.of("Formulareingang")),
                result.getRuntimeData().get(ExecutionSummaryMarkdown.RUNTIME_KEY));

        when(edges.findAllByProcessIdAndProcessVersion(PROCESS_ID, PROCESS_VERSION))
                .thenReturn(List.of(edge(76, 77), edge(77, NODE_ID)));
        when(nodes.findAllByProcessIdAndProcessVersion(PROCESS_ID, PROCESS_VERSION)).thenReturn(List.of(form, condition));
        var explicit = historyContext(List.of("condition"));
        var configurationLayout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(PROCESS_ID), new ProcessVersionEntity().setProcessVersion(PROCESS_VERSION), explicit.getThisNode()
        ));
        assertTrue(configurationLayout.findChild("previousNodes", MultiCheckboxInputElement.class).orElseThrow().getOptions()
                .stream().anyMatch(option -> option.getValue().equals("condition")));

        var explicitLayout = (GroupLayoutElement) node.getStaffTaskView(explicit).layout();
        assertEquals("Bedingung prüfen", explicitLayout.findChild("approval-history-0", ProcessExecutionSummaryContentElement.class)
                .orElseThrow().getTitle());
    }

    @Test
    void unknownEventDoesNotAccessHistoryOrRecordADecision() throws Exception {
        var context = historyContext(List.of("check"));

        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context, new AuthoredElementValues(), "cancel"));
        verifyNoInteractions(permissions, tasks);
    }

    @Test
    void onEventFromStaffTaskView_CustomContentKeepsProcessDataUnchanged() throws Exception {
        var configuration = customContentConfiguration();
        var processData = Map.<String, Object>of("status", "offen");

        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(),
                        processNode(configuration),
                        processInstance("process-owner"),
                        task(77L, Map.of(), processData),
                        null,
                        user("staff-1"),
                        nodeConfiguration(configuration),
                        currentProcessData(processData)
                ),
                authored("approvalRemark", "<p>Passt</p>"),
                "approve"
        ).orElseThrow();

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result);
        assertEquals(processData, completed.getProcessData());
        assertFalse(completed.getProcessData().containsKey("approvalRemark"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void listRowsKeepTheirOtherDataWhenARowIsRemoved(String event) throws Exception {
        var configuration = dataModeConfiguration("list-root", ListRowTestSupport.membersList());
        var processData = ListRowTestSupport.PROCESS_DATA;
        var context = new ProcessNodeExecutionContextUIStaff<>(logger(), processNode(configuration), processInstance("process-owner"),
                task(77L, Map.of(), processData), null, user("staff-1"), nodeConfiguration(configuration), currentProcessData(processData));

        var result = node.onEventFromStaffTaskView(context,
                ListRowTestSupport.withoutFirstRow(node.getStaffTaskView(context).data()), event).orElseThrow();

        assertEquals(ListRowTestSupport.MEMBERS_WITHOUT_ADA, result.getProcessData().get("members"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void conflictingRowsOfTwoListsForTheSameDataAreRejected(String event) throws Exception {
        var lists = new GroupLayoutElement();
        lists.setId("lists");
        lists.setChildren(List.of(ListRowTestSupport.membersList(), ListRowTestSupport.rolesList()));
        var configuration = dataModeConfiguration("list-root", lists);
        var processData = ListRowTestSupport.PROCESS_DATA;
        var context = new ProcessNodeExecutionContextUIStaff<>(logger(), processNode(configuration), processInstance("process-owner"),
                task(77L, Map.of(), processData), null, user("staff-1"), nodeConfiguration(configuration), currentProcessData(processData));
        var inputs = ListRowTestSupport.withAnotherRole(node.getStaffTaskView(context).data());

        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context, inputs, event));
    }

    private static AuthoredElementValues dataModeConfiguration() {
        var valueField = new TextInputElement();
        valueField.setId("approvalValue");
        valueField.setLabel("Wert");
        valueField.setDestinationKey("approvalValue");
        return dataModeConfiguration("approval-data-root", valueField);
    }

    private static AuthoredElementValues dataModeConfiguration(String rootId, BaseFormElement content) {
        var contentRoot = new GroupLayoutElement();
        contentRoot.setId(rootId);
        contentRoot.setChildren(List.of(content));

        return authored(
                "criteria", "<p>Bitte fachlich prüfen.</p>",
                "contentMode", "data",
                "dataContent", contentRoot,
                "assignmentContext", assignmentContext()
        );
    }

    private static AuthoredElementValues customContentConfiguration() {
        return authored(
                "criteria", "<p>Bitte fachlich prüfen.</p>",
                "contentMode", "custom",
                "customContent", "<p>Bitte in Drittsystem prüfen.</p>",
                "assignmentContext", assignmentContext()
        );
    }

    private static AssignmentContextInputElementValue assignmentContext() {
        return new AssignmentContextInputElementValue()
                .setDomainAndUserSelection(List.of(new DomainAndUserSelectInputElementValue("user", "user-1")));
    }

    private static AuthoredElementValues historyModeConfiguration(List<String> selectedKeys) {
        return authored("contentMode", "previousNodes", "previousNodes", selectedKeys,
                "criteria", "Unterlagen prüfen", "assignmentContext", assignmentContext());
    }

    private static ProcessNodeExecutionContextUIStaff<ApprovalActionNodeV1Config> historyContext(List<String> selectedKeys)
            throws ElementDataConversionException {
        var configuration = historyModeConfiguration(selectedKeys);
        return new ProcessNodeExecutionContextUIStaff<>(logger(), processNode(configuration), processInstance("process-owner"),
                task(2L, Map.of(), Map.of()), null, user("staff-1"),
                nodeConfiguration(configuration), new ProcessExecutionData());
    }

    private static ProcessNodeEntity reviewNode(int id, String key, String name) {
        return new ProcessNodeEntity().setId(id).setProcessId(PROCESS_ID).setProcessVersion(PROCESS_VERSION)
                .setDataKey(key).setName(name);
    }

    private static ProcessEdgeEntity edge(int from, int to) {
        return new ProcessEdgeEntity().setFromNodeId(from).setToNodeId(to);
    }

    private static ProcessInstanceTaskEntity predecessor(long id, int nodeId, Long previousId, String summary) {
        return task(null, Map.of(), Map.of()).setId(id).setProcessNodeId(nodeId).setStatus(ProcessTaskStatus.Completed)
                .setPreviousProcessInstanceTaskId(previousId).setExecutionSummaryMarkdown(summary);
    }

    private static ElementDerivationService derivationService() {
        return new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                new AssetSelectionValidationService(Mockito.mock(AssetRepository.class))
        );
    }

    private static AuthoredElementValues configurationWithPreferenceOnlyAssignmentContext() {
        return authored(
                "criteria", "<p>Bitte fachlich prüfen.</p>",
                "contentMode", "custom",
                "customContent", "<p>Bitte in Drittsystem prüfen.</p>",
                "assignmentContext", new AssignmentContextInputElementValue()
                        .setDomainAndUserSelection(null)
                        .setGeneralAssigneePreference(AssignmentContextInputElementValue.GENERAL_ASSIGNEE_PREFERENCE_PREVIOUS_PROCESS_STEP_ASSIGNEE)
        );
    }

    private static ApprovalActionNodeV1Config nodeConfiguration(AuthoredElementValues configuration)
            throws ElementDataConversionException {
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("criteria", configuration.getLiteral("criteria"));
        effectiveValues.put("contentMode", configuration.getLiteral("contentMode"));
        effectiveValues.put("dataContent", configuration.getLiteral("dataContent"));
        effectiveValues.put("customContent", configuration.getLiteral("customContent"));
        var assignment = (AssignmentContextInputElementValue) configuration.getLiteral("assignmentContext");
        effectiveValues.put(AssignmentContextPreset.selectionId("assignmentContext"), assignment.getDomainAndUserSelection());
        effectiveValues.put(AssignmentContextPreset.generalId("assignmentContext"), assignment.getGeneralAssigneePreference());
        effectiveValues.put("previousNodes", configuration.getLiteral("previousNodes"));
        return ElementPOJOMapper.mapToPOJO(effectiveValues, ApprovalActionNodeV1Config.class);
    }

    private static ProcessExecutionData currentProcessData(Map<String, Object> processData) {
        return new ProcessExecutionData().addProcessData(processData);
    }

    private static ProcessNodeEntity processNode(AuthoredElementValues configuration) {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("Freigabe")
                .setDataKey("approvalNode")
                .setProcessNodeDefinitionKey("de.aivot.core.approval")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(configuration)
                .setOutputMappings(Map.of());
    }

    private static ProcessInstanceEntity processInstance(String assignedUserId) {
        var now = Instant.now();

        return new ProcessInstanceEntity()
                .setId(PROCESS_INSTANCE_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessId(PROCESS_ID)
                .setInitialProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessInstanceStatus.Running)
                .setAssignedUserId(assignedUserId)
                .setAssignedFileNumbers(List.of())
                .setIdentities(new IdentityDataMap())
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(Map.of())
                .setInitialNodeId(1);
    }

    private static ProcessInstanceTaskEntity task(
            Long previousProcessInstanceTaskId,
            Map<String, Object> nodeData,
            Map<String, Object> processData
    ) {
        return task(previousProcessInstanceTaskId, Map.of(), nodeData, processData);
    }

    private static ProcessInstanceTaskEntity task(
            Long previousProcessInstanceTaskId,
            Map<String, Object> runtimeData,
            Map<String, Object> nodeData,
            Map<String, Object> processData
    ) {
        var now = Instant.now();

        return new ProcessInstanceTaskEntity()
                .setId(TASK_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessInstanceId(PROCESS_INSTANCE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setProcessNodeId(NODE_ID)
                .setPreviousProcessInstanceTaskId(previousProcessInstanceTaskId)
                .setPreviousProcessNodePortKey(null)
                .setStatus(ProcessTaskStatus.Running)
                .setStarted(now)
                .setUpdated(now)
                .setRuntimeData(runtimeData)
                .setNodeData(nodeData)
                .setProcessData(processData);
    }

    private static UserEntity user(String userId) {
        return new UserEntity()
                .setId(userId)
                .setEmail("staff@example.org")
                .setFullName("Staff User")
                .setFirstName("Staff")
                .setLastName("User")
                .setEnabled(true)
                .setVerified(true)
                .setDeletedInIdp(false);
    }

    private static ProcessNodeExecutionLogger logger() {
        return logger(event -> {});
    }

    private static ProcessNodeExecutionLogger logger(Consumer<ProcessInstanceEventEntity> record) {
        return new ProcessNodeExecutionLogger(
                PROCESS_INSTANCE_ID,
                TASK_ID,
                null,
                null,
                proxy(ProcessInstanceHistoryEventRepository.class, (methodName, args) -> switch (methodName) {
                    case "save" -> {
                        record.accept((ProcessInstanceEventEntity) args[0]);
                        yield args[0];
                    }
                    default -> unsupported(methodName);
                })
        );
    }

    private static class TestAssignmentContextAssigneeResolverService extends AssignmentContextAssigneeResolverService {
        private Optional<String> result = Optional.empty();
        private Integer processId;
        private Integer processVersion;
        private Long processInstanceId;
        private Long previousProcessInstanceTaskId;
        private String processInstanceAssignedUserId;
        private AssignmentContextInputElementValue assignmentContext;
        private List<String> requiredPermissions;

        private TestAssignmentContextAssigneeResolverService() {
            super(
                    proxy(VPotentialProcessInstanceAccessRepository.class, (methodName, args) -> unsupported(methodName)),
                    proxy(ProcessInstanceTaskRepository.class, (methodName, args) -> unsupported(methodName)),
                    null
            );
        }

        @Override
        public Optional<String> resolveAssignee(
                Integer processId,
                Integer processVersion,
                Long processInstanceId,
                Integer currentProcessNodeId,
                Long currentProcessInstanceTaskId,
                Long previousProcessInstanceTaskId,
                String processInstanceAssignedUserId,
                AssignmentContextInputElementValue assignmentContext,
                List<String> requiredPermissions
        ) {
            this.processId = processId;
            this.processVersion = processVersion;
            this.processInstanceId = processInstanceId;
            this.previousProcessInstanceTaskId = previousProcessInstanceTaskId;
            this.processInstanceAssignedUserId = processInstanceAssignedUserId;
            this.assignmentContext = assignmentContext;
            this.requiredPermissions = requiredPermissions;
            return result;
        }
    }

    @FunctionalInterface
    private interface MethodHandler {
        Object invoke(String methodName, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, MethodHandler handler) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> {
                    var methodName = method.getName();
                    return switch (methodName) {
                        case "toString" -> type.getSimpleName() + "TestProxy";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> handler.invoke(methodName, args);
                    };
                }
        );
    }

    private static Object unsupported(String methodName) {
        throw new UnsupportedOperationException("Unexpected repository method call in test: " + methodName);
    }
}
