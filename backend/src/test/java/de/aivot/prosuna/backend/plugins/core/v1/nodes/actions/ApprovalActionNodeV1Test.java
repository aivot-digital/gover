package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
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
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.VPotentialProcessInstanceAccessRepository;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.mockito.Mockito;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static de.aivot.prosuna.backend.TestData.authored;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApprovalActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;

    private TestAssignmentContextAssigneeResolverService assigneeResolverService;
    private ApprovalActionNodeV1 node;

    @BeforeEach
    void setUp() {
        assigneeResolverService = new TestAssignmentContextAssigneeResolverService();
        node = new ApprovalActionNodeV1(
                assigneeResolverService,
                new ElementDataTransformService(),
                derivationService(),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper())
        );
    }

    @Test
    void offersTheManualPhaseDeadline() {
        var config = new ApprovalActionNodeV1.ApprovalConfiguration();
        assertEquals(List.of("approval"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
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
                "Für „Freigabe“ konnte keine zuständige Person ermittelt werden. Prüfen Sie den Personenkreis und die Berechtigungen zum Bearbeiten der Aufgabe.",
                exception.getMessage()
        );
    }

    @Test
    void getStaffTaskView_RendersConfiguredDataSummaryUi() throws Exception {
        var processData = Map.<String, Object>of("approvalValue", "Freizugebender Inhalt");

        var context = new ProcessNodeExecutionContextUIStaff(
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
            "approve, approved, <p>Passt</p>",
            "reject, rejected,"
    })
    void onEventFromStaffTaskView_CompletesTaskViaSelectedPort(String event, String expectedDecision, String remark) throws Exception {
        var processData = Map.<String, Object>of(
                "approvalValue", "Freizugebender Inhalt",
                "unrelatedValue", "bleibt erhalten"
        );
        var update = authored("approvalValue", "Geprüfter Inhalt");
        if (remark != null) {
            update.putLiteral("approvalRemark", remark);
        }

        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(),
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
        assertEquals(
                Map.of(
                        "approvalValue", "Geprüfter Inhalt",
                        "unrelatedValue", "bleibt erhalten"
                ),
                completed.getProcessData()
        );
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

    private static AuthoredElementValues dataModeConfiguration() {
        var contentRoot = new GroupLayoutElement();
        contentRoot.setId("approval-data-root");

        var valueField = new TextInputElement();
        valueField.setId("approvalValue");
        valueField.setLabel("Wert");
        valueField.setDestinationKey("approvalValue");
        contentRoot.setChildren(List.of(valueField));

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

    private static ElementDerivationService derivationService() {
        return new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of()),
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

    private static ApprovalActionNodeV1.ApprovalConfiguration nodeConfiguration(AuthoredElementValues configuration)
            throws ElementDataConversionException {
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("criteria", configuration.getLiteral("criteria"));
        effectiveValues.put("contentMode", configuration.getLiteral("contentMode"));
        effectiveValues.put("dataContent", configuration.getLiteral("dataContent"));
        effectiveValues.put("customContent", configuration.getLiteral("customContent"));
        effectiveValues.put("assignmentContext", configuration.getLiteral("assignmentContext"));
        return ElementPOJOMapper.mapToPOJO(effectiveValues, ApprovalActionNodeV1.ApprovalConfiguration.class);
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
                .setFirstName("Staff")
                .setLastName("User")
                .setEnabled(true)
                .setVerified(true)
                .setDeletedInIdp(false);
    }

    private static ProcessNodeExecutionLogger logger() {
        return new ProcessNodeExecutionLogger(
                PROCESS_INSTANCE_ID,
                TASK_ID,
                null,
                null,
                proxy(ProcessInstanceHistoryEventRepository.class, (methodName, args) -> switch (methodName) {
                    case "save" -> args[0];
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
