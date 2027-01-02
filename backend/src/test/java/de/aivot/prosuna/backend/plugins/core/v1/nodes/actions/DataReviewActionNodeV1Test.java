package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.enums.TableColumnDataType;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CheckboxInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ChipInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateRangeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateTimeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.MapPointInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NumberInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElementColumn;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TimeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameHistoryEntry;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameStatus;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameTone;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.mail.services.ProcessTaskMailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperand;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessEdgeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerView;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.ProcessNodePortResolution;
import de.aivot.prosuna.backend.process.models.ProcessNodeStaffView;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.TaskAssignmentSelection;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.repositories.VPotentialProcessInstanceAccessRepository;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessAssignmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.process.workers.ProcessNodeExecutionResultHandler;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewActionNodeV1.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Runs the review with the real derivation, so that visibility, validation and locked inputs behave as in the task views. */
class DataReviewActionNodeV1Test {
    private static final String IDENTITY_ID = "applicant";
    private static final String REVISION = "data-review-revision";

    private final AssignmentContextAssigneeResolverService assigneeResolver = mock(AssignmentContextAssigneeResolverService.class);
    private final ProcessInstanceHistoryEventRepository events = mock(ProcessInstanceHistoryEventRepository.class);
    private final ProcessAssignmentService assignmentService = mock(ProcessAssignmentService.class);
    private final ProsunaConfig prosunaConfig = mock(ProsunaConfig.class);
    private final ProcessInstanceAttachmentService attachmentService = mock(ProcessInstanceAttachmentService.class);
    private final ProcessInstanceAttachmentSetService attachmentSetService = mock(ProcessInstanceAttachmentSetService.class);

    private final ProcessNodeEntity nodeEntity = new ProcessNodeEntity().setId(1).setProcessId(2).setProcessVersion(3)
            .setName("Antrag prüfen").setDescription("Antragsdaten prüfen.");
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(17L).setAccessKey("instance-access");
    private final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setId(5L).setAccessKey("task-access")
            .setStatus(ProcessTaskStatus.AwaitingStaff).setRuntimeData(Map.of()).setNodeData(Map.of());
    private final UserEntity reviewer = new UserEntity().setId("staff-1").setFullName("Ada Beispiel");
    private final DataReviewActionNodeV1Config configuration = new DataReviewActionNodeV1Config();

    private JsonMapper previousMapper;
    private ElementDerivationService derivationService;
    private DataReviewActionNodeV1 node;

    @BeforeEach
    void setUp() {
        previousMapper = JsonMapperTestUtils.installMapper();
        var authoredInputValueService = new AuthoredInputValueService(JsonMapperTestUtils.createMapper());
        derivationService = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                authoredInputValueService,
                new InputVariableResolver(),
                new AssetSelectionValidationService(mock(AssetRepository.class))
        );
        node = createNode(assigneeResolver);

        var identities = new IdentityDataMap();
        identities.put(IDENTITY_ID, new IdentityData("session", IDENTITY_ID, IdentityType.Email, null, null, null,
                "applicant@example.test", Map.of(), null, Map.of(), "Ida Muster"));
        instance.setIdentities(identities);
        task.setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Musterstadt", "untouched", "bleibt")));

        configuration.reviewGoal = "<p>Geheimes Prüfziel</p>";
        configuration.participantIdentityId = IDENTITY_ID;
        configuration.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
        configuration.messageConfig.executionType = SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_AUTOMATIC;
        configuration.messageConfig.automaticContent = new SemiAutomaticMessageConfig.AutomaticContent();
        configuration.messageConfig.automaticContent.subject = "Bitte korrigieren";
        configuration.messageConfig.automaticContent.content = "<p>Bitte prüfen Sie Ihre Angaben.</p>";
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"));
        configuration.assignmentContext = selection("team", "7");

        when(prosunaConfig.createUrl(anyString(), any(Object[].class))).thenReturn("https://prosuna.example/task");
        resolveAssignee("staff-2");
        when(assignmentService.canReceiveTaskAssignment(eq("staff-1"), anyLong(), any())).thenReturn(true);
        when(assigneeResolver.filterToAssignmentContext(eq(2), eq(3), eq(configuration.assignmentContext), any(), eq(Set.of("staff-1"))))
                .thenReturn(Set.of("staff-1"));
    }

    @AfterEach
    void restoreMapper() {
        JsonMapperTestUtils.restoreMapper(previousMapper);
    }

    // region Definition

    @Test
    void offersOnePortPerDecisionAndOneDeadlinePerSide() {
        assertEquals(List.of("accepted", "rejected"), node.getPorts(configuration).stream().map(ProcessNodePort::key).toList());
        assertEquals(List.of("dataReview", "dataCorrection"), node.getDeadlines(configuration).stream().map(ProcessNodeDeadlineDefinition::key).toList());
    }

    @Test
    void declaresEveryActionThatTheHistoryRecords() {
        var declared = node.getOutputs().stream()
                .filter(output -> output.key().equals("history"))
                .map(output -> output.typeDefinition().replaceFirst(".*action: ([^;]*);.*", "$1"))
                .findFirst().orElseThrow();

        // Keeping a value is only a choice, which the history records as an objection or a comment.
        assertEquals(
                Arrays.stream(DataReviewState.Action.values())
                        .filter(action -> action != DataReviewState.Action.Kept)
                        .map(action -> "\"" + DataReviewState.toJsonValue(action) + "\"")
                        .collect(Collectors.toSet()),
                Set.of(declared.split(" \\| ")));
    }

    @Test
    void configuresBothUiDefinitionsForTheirAudienceAndPrefillsTheEditableFields() throws Exception {
        var layout = configurationLayout();

        assertEquals(ElementDisplayContext.CustomerFacing, layout.findChild("dataDefinition", UiDefinitionInputElement.class).orElseThrow().getDisplayContext());
        assertEquals(ElementDisplayContext.StaffFacing, layout.findChild("internalInformation", UiDefinitionInputElement.class).orElseThrow().getDisplayContext());
        assertEquals(List.of("reviewGoal", "dataDefinition", "internalInformation", "participantIdentityId", "staffCorrections", "editableFields"),
                layout.getChildren().stream().map(BaseElement::getId).limit(6).toList());
        var assignment = assertInstanceOf(AssignmentContextPreset.class, layout.getChildren().getLast());
        assertEquals("assignmentContext", assignment.getId());
        var selection = assignment.findChild("assignmentContext_selection", DomainAndUserSelectInputElement.class).orElseThrow();
        assertEquals(List.of("process_instance.edit_task", "process_instance.read"), selection.getProcessAccessConstraint().getRequiredPermissions());
        assertTrue(layout.findChild("manual_assignment").isEmpty());
        assertTrue(layout.findChild("manual_assignment_selection").isEmpty());
        assertEquals(2, layout.findChild("editableFields", SelectInputElement.class).orElseThrow().getOptions().size());
        assertEquals("marked", node.getInitialConfiguration().getLiteral("editableFields"));
        assertEquals(2, layout.findChild("staffCorrections", SelectInputElement.class).orElseThrow().getOptions().size());
        assertEquals("accept", node.getInitialConfiguration().getLiteral("staffCorrections"));
        assertTrue(layout.findChild("automatic_subject", TextInputElement.class).isPresent());
    }

    @Test
    void exportRemovesReferencesToTheInstallation() {
        var exported = node.cleanConfigurationForExport(new AuthoredElementValues()
                .putLiteral("reviewGoal", "Ziel")
                .putLiteral("assignmentContext", "context")
                .putLiteral("assignmentContext_selection", List.of(Map.of("type", "team", "id", "7")))
                .putLiteral("assignmentContext_general_preference", "uninvolvedUser")
                .putLiteral("assignmentContext_repeat_preference", "previousIterationAssignee")
                .putLiteral("participantIdentityId", IDENTITY_ID)
                .putLiteral("signature_department_id_1", 7));

        assertEquals(List.of("reviewGoal"), List.copyOf(exported.keySet()));
    }

    @Test
    void validatesThatThereIsSomethingToReviewAndThatIdsAreUnique() {
        assertNull(validateConfiguration());

        configuration.internalInformation = group("internal", text("name", "Name"));
        assertTrue(validateConfiguration().containsKey("internalInformation"));

        configuration.internalInformation = null;
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.addChild(text("shown", "Angezeigt"));
        configuration.dataDefinition = group("data", summary);
        assertTrue(validateConfiguration().containsKey("dataDefinition"));
    }

    @Test
    void rejectsListsWhoseRowsOnlyADynamicStructureInsideTheRowsCouldFind() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        rows.setChildren(List.of(dynamic("person", "[{...element.children[0], id: 'name', destinationKey: 'people[*].name'}]", text("placeholder", "Platzhalter", null))));
        task.setProcessData(new HashMap<>(Map.of("people", List.of(Map.of("name", "Kim"), Map.of("name", "Robin")))));

        assertTrue(validateConfiguration().get("dataDefinition").getFirst().contains("„Kinder“"));
        // The same structure can also come from an included definition or from the dynamic structure of the list.
        for (var event : List.of(EVENT_ACCEPT, EVENT_REJECT)) {
            var error = staffErrors(event, othersCorrect(staffView().data()));
            assertTrue(error.getMessage().contains("„Kinder“"), error.getMessage());
        }
        var dataDefinition = configuration.dataDefinition;
        configuration.dataDefinition = group("data", text("city", "Ort"));
        configuration.internalInformation = dataDefinition;
        assertTrue(validateConfiguration().containsKey("internalInformation"));

        // Any of these tells how many rows there are.
        configuration.internalInformation = null;
        configuration.dataDefinition = dataDefinition;
        rows.setDestinationKey("people");
        assertNull(validateConfiguration());
        rows.setDestinationKey(null);
        rows.setChildren(List.of(text("ref", "Kennung", "people[*].ref"), rows.getChildren().getFirst()));
        assertNull(validateConfiguration());
        assertEquals(2, rows(staffView().data()).size());
    }

    // endregion

    // region Rounds

    @Test
    void initAssignsTheReviewAndKeepsTheProcessData() throws Exception {
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, node.init(initContext()));

        assertEquals("staff-2", result.getAssignedUserId());
        assertEquals("dataReview", result.getNewDeadlineKey());
        assertEquals(task.getProcessData(), result.getProcessData());
        assertEquals(Map.of(), result.getNodeData());
    }

    @Test
    void readsThePreviousAssignmentFieldWithItsPreferences() throws Exception {
        var values = new AuthoredElementValues().putLiteral("assignmentContext", Map.of(
                "domainAndUserSelection", List.of(Map.of("type", "team", "id", "7")),
                "generalAssigneePreference", "uninvolvedUser", "repeatExecutionAssigneePreference", "previousIterationAssignee"));

        var assignment = deriveAssignment(values);

        assertEquals(List.of(new DomainAndUserSelectInputElementValue("team", "7")), assignment.getDomainAndUserSelection());
        assertTrue(assignment.prefersUninvolvedUser());
        assertTrue(assignment.prefersPreviousIterationAssignee());
    }

    @Test
    void keepsTheTeamResolvedFromProcessDataAcrossBothHandovers() throws Exception {
        var values = new AuthoredElementValues().putLiteral("assignmentContext_general_preference", "uninvolvedUser");
        values.put("assignmentContext_selection", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "reviewTeam", null)));
        nodeEntity.setConfiguration(values);
        instance.setStatus(ProcessInstanceStatus.Running);
        task.getProcessData().put("reviewTeam", List.of(Map.of("type", "team", "id", "7")));
        configuration.assignmentContext = deriveAssignment(values);
        assertTrue(configuration.assignmentContext.prefersUninvolvedUser());

        handle(node.init(initContext()));
        var team = List.of(new DomainAndUserSelectInputElementValue("team", "7"));
        assertEquals(team, TaskAssignmentSelection.read(task).orElseThrow().getDomainAndUserSelection());
        handle(staffEventResult(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"))));
        assertEquals(team, TaskAssignmentSelection.read(task).orElseThrow().getDomainAndUserSelection());
        var view = participantView();
        handle(participantEventResult(view, changeCity(view)));
        assertEquals(team, TaskAssignmentSelection.read(task).orElseThrow().getDomainAndUserSelection());
    }

    @Test
    void initFailsWithoutAnAssignee() {
        resolveAssignee(null);

        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> node.init(initContext()));
    }

    @Test
    void assignsExplicitlySelectedReviewersWithoutADefinitionLevelAccessRow() throws Exception {
        // The real resolver finds no access rows, because the reviewer only has system permissions.
        node = createNode(new AssignmentContextAssigneeResolverService(mock(VPotentialProcessInstanceAccessRepository.class),
                mock(ProcessInstanceTaskRepository.class), assignmentService));
        when(assignmentService.runtimeInstanceOptions(17L, List.of("process_instance.edit_task"))).thenReturn(List.of(
                new ProcessAssignmentOptionDTO("staff-1", "Ada Beispiel", null), new ProcessAssignmentOptionDTO("deputy", "Kim Muster", null)));
        when(assignmentService.canReceiveInstanceAssignment(anyString(), anyLong(), any())).thenReturn(true);

        // The rights of a deputy do not suffice for a task, and a team still needs a membership.
        for (var selection : List.of(selection("user", "unknown"), selection("user", "deputy"), selection("team", "7"))) {
            configuration.assignmentContext = selection;
            assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> node.init(initContext()));
        }

        configuration.assignmentContext = selection("user", "staff-1");
        assertEquals("staff-1", assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, node.init(initContext())).getAssignedUserId());

        // The task also returns to them. Without other options, only the check of the previous reviewer can find them.
        requestCityCorrection();
        when(assignmentService.runtimeInstanceOptions(anyLong(), any())).thenReturn(List.of());
        var view = participantView();
        assertEquals("staff-1", assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class,
                participantEvent(view, changeCity(view))).getAssignedUserId());
    }

    @Test
    void countsAgreementsOnlyWhenStaffMustSeekConsent() {
        var summaryContext = new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "rejected");
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_ACCEPT;
        var direct = node.generateExecutionSummary(summaryContext);
        assertTrue(direct.startsWith("In der ersten Runde wurden die Daten"), direct);
        assertTrue(direct.contains("endgültig abgelehnt."), direct);
        assertFalse(direct.contains("Einigung"), direct);
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        assertTrue(node.generateExecutionSummary(summaryContext).contains("0 Einigungen"));
    }

    @Test
    void distinguishesGeneratedAreaAndSectionHeadingsFromAuthoredHeadingsInBothViews() throws Exception {
        var title = new HeadlineContentElement().setOrigin(HeadlineContentElement.Origin.FormSection).setContent("Person");
        title.setId("hd_person");
        var heading = new HeadlineContentElement().setContent("Anschrift");
        heading.setId("hd_address");
        configuration.dataDefinition = group("data", group("person", title, text("name", "Name"), heading, text("city", "Ort")));

        var staff = staffView().layout();
        requestCityCorrection();
        var participant = participantView().layout();
        assertEquals(HeadlineContentElement.Origin.ReviewArea,
                element(staff, "data-review-data-headline", HeadlineContentElement.class).getOrigin());
        assertEquals(HeadlineContentElement.Origin.ReviewArea,
                element(participant, "data-review-participant-headline", HeadlineContentElement.class).getOrigin());
        for (var layout : List.of(staff, participant)) {
            assertEquals(HeadlineContentElement.Origin.FormSection, element(layout, "hd_person", HeadlineContentElement.class).getOrigin());
            assertNull(element(layout, "hd_address", HeadlineContentElement.class).getOrigin());
        }
    }

    @Test
    void reviewsTheSameDataInSeveralRounds() throws Exception {
        // Round 1: staff correct the name and ask for another city.
        var view = staffView();
        assertEquals("Ida Mustr", view.data().getLiteral("name"));
        var request = staffEvent(EVENT_REQUEST_CORRECTION, view.data()
                .putLiteral("name", "Ida Muster")
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte Wohnort angeben")
                .putLiteral(REMARK_FIELD_ID, "<p>Interner Vermerk</p>"));

        var handOver = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, request);
        assertEquals(IDENTITY_ID, handOver.getIdentityId());
        assertEquals("dataCorrection", handOver.getNewDeadlineKey());
        assertTrue(handOver.getClearCurrentlyAssignedUser());
        assertEquals("Bitte korrigieren", handOver.getCommunicationRequest().message().subject());
        assertEquals("Ida Mustr", handOver.getProcessData().get("name"), "Process data only change with the decision");
        assertEquals(1, ((Number) handOver.getNodeData().get("openCorrections")).intValue());

        // Round 1: the participant accepts the corrected name and changes the city.
        var participantView = participantView();
        assertEquals(IDENTITY_ID, participantView.requiredExistingIdentityId());
        assertEquals("Ida Muster", participantView.data().getLiteral("name"));
        // The name that staff corrected needs an answer as well.
        assertErrors(participantErrors(participantView, participantView.data()
                .putLiteral(choice("city"), "changed").putLiteral("city", "Neustadt").putLiteral(changeNote("city"), "Umgezogen")), choice("name"));
        var answer = participantEvent(participantView, participantView.data().putLiteral(choice("name"), "kept")
                .putLiteral(choice("city"), "changed").putLiteral("city", "Neustadt").putLiteral(changeNote("city"), "Umgezogen"));

        var returned = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, answer);
        assertEquals("staff-1", returned.getAssignedUserId(), "The reviewer who asked is preferred");
        assertEquals("dataReview", returned.getNewDeadlineKey());
        assertEquals(Map.of(), returned.getRuntimeData());

        // Round 2: only the changed city has to be rated again.
        view = staffView();
        assertEquals("Umgezogen", frame(view.layout(), "city").getParticipantComment());
        assertNull(frame(view.layout(), "name").getParticipantComment());
        assertEquals("correct", view.data().getLiteral(choice("name")));
        assertNull(view.data().getLiteral(choice("city")));
        assertEquals("Neustadt", view.data().getLiteral("city"));
        assertEquals("<p>Interner Vermerk</p>", view.data().getLiteral(REMARK_FIELD_ID));
        var secondRequest = view.data().putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Ort existiert nicht");
        assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, staffEvent(EVENT_REQUEST_CORRECTION, secondRequest));

        // Round 2: the participant objects without a change. They kept the corrected name before.
        participantView = participantView();
        assertNull(frame(participantView.layout(), "city").getParticipantComment());
        assertEquals("Ort existiert nicht", frame(participantView.layout(), "city").getRequest());
        assertEquals("Von Ihnen bestätigt", frame(participantView.layout(), "name").getPending().label());
        participantEvent(participantView, participantView.data()
                .putLiteral(choice("city"), "kept").putLiteral(note("city"), "Doch, siehe Meldebescheinigung"));

        // Round 3: staff accept.
        view = staffView();
        assertEquals("Doch, siehe Meldebescheinigung", frame(view.layout(), "city").getParticipantComment());
        assertEquals(3, instructions(view.layout()).round());
        assertTrue(instructions(view.layout()).text()
                .contains("Bewerten Sie die geänderten und kommentierten Felder erneut."));
        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                staffEvent(EVENT_ACCEPT, view.data().putLiteral(choice("city"), "correct")));

        assertEquals("accepted", completed.getViaPort());
        assertEquals(Map.of("name", "Ida Muster", "city", "Neustadt", "untouched", "bleibt"), completed.getProcessData());
        assertEquals(Map.of("name", "Ida Muster", "city", "Neustadt"), completed.getNodeData().get("data"));
        assertEquals("<p>Interner Vermerk</p>", completed.getNodeData().get("remark"));
        assertEquals(3, completed.getNodeData().get("rounds"));
        assertTrue(completed.getNodeData().keySet().containsAll(node.getOutputs().stream().map(ProcessNodeOutput::key).toList()));

        var history = DataReviewState.from(completed.getNodeData()).history();
        assertEquals(List.of("1 staff-1 name corrected", "1 staff-1 city correction_needed", "1 applicant city changed",
                        "2 staff-1 city correction_needed", "2 applicant city objected", "3 staff-1 city correct"),
                history.stream().map(entry -> entry.round() + " " + entry.personId() + " " + entry.elementId() + " " + entry.action().key()).toList());
        verify(events, times(2)).save(argThat(event -> "Korrektur übermittelt".equals(event.getTitle())
                && event.getMessage().contains("1 Feld wurde geändert oder kommentiert")
                && !event.getMessage().contains("Ort")
                && List.of("Ort").equals(event.getDetails().get("answeredFields"))));
        assertEquals("Ada Beispiel", history.getFirst().personName());
        assertEquals("Ida Mustr", history.getFirst().changes().getFirst().oldValue());
        assertEquals("Ida Muster", history.getFirst().changes().getFirst().newText());
        assertEquals("Umgezogen", history.get(2).note());

        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "accepted"));
        assertTrue(summary.contains("akzeptiert."), summary);
        assertTrue(summary.startsWith("Nach 3 Runden wurden die Daten"), summary);
        assertFalse(summary.contains("\n\nRunden\n"), summary);
        assertTrue(summary.contains("2 Korrekturen · 5 Kommentare · 1 Widerspruch"), summary);
        assertFalse(summary.contains("Einigung"), summary);
        assertFalse(summary.contains("Doch, siehe Meldebescheinigung"), summary);
        assertFalse(summary.contains("Ida Mustr"), summary);
    }

    @ParameterizedTest
    @CsvSource({"accept, accepted", "reject, rejected"})
    void mapsOutputsOnlyWithTheFinalDecision(String event, String decision) throws Exception {
        useManualMessage();
        nodeEntity.setOutputMappings(Map.of("decision", "status", "rounds", "reviewRounds"));
        task.getProcessData().putAll(Map.of("status", "pending", "reviewRounds", 0));
        instance.setStatus(ProcessInstanceStatus.Running);

        // The result handler must see the previous assignment and perform each transition exactly once.
        handleUndecided(node.init(initContext()));
        handleUndecided(staffSaveResult(staffView().data().putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
        handleUndecided(staffEventResult(EVENT_CONFIRM_REMAINING, staffView().data()));
        handleUndecided(staffEventResult(EVENT_REQUEST_CORRECTION, staffView().data()));
        handleUndecided(staffEventResult(EVENT_BACK_TO_REVIEW, staffView().data()));
        handleUndecided(staffEventResult(EVENT_REQUEST_CORRECTION, staffView().data()));
        handleUndecided(staffEventResult(EVENT_SEND_MESSAGE, staffView().data()));
        var view = participantView();
        handleUndecided(participantEventResult(view, changeCity(view)));
        handleUndecided(staffEventResult(EVENT_CONFIRM_REMAINING, staffView().data()));

        var update = staffView().data();
        if (EVENT_REJECT.equals(event)) {
            update.putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Weiterhin falsch");
        }
        handle(staffEventResult(event, update));
        assertEquals(decision, task.getProcessData().get("status"));
        assertEquals(2, task.getProcessData().get("reviewRounds"));
    }

    @Test
    void assignsAnotherReviewerIfThePreviousOneIsNoLongerAvailable() throws Exception {
        when(assignmentService.canReceiveTaskAssignment(eq("staff-1"), anyLong(), any())).thenReturn(false);
        requestCityCorrection();

        var view = participantView();
        var result = participantEvent(view, changeCity(view));

        assertEquals("staff-2", ((ProcessNodeExecutionResultTaskAssigned) result).getAssignedUserId());
    }

    @Test
    void assignsAnotherReviewerWhenThePreviousReviewerLeftTheSelectedTeam() throws Exception {
        requestCityCorrection();
        when(assigneeResolver.filterToAssignmentContext(eq(2), eq(3), eq(configuration.assignmentContext), any(), eq(Set.of("staff-1"))))
                .thenReturn(Set.of());

        var view = participantView();
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, participantEvent(view, changeCity(view)));

        assertEquals("staff-2", result.getAssignedUserId());
        verify(assigneeResolver).resolveAssignee(eq(2), eq(3), eq(17L), eq(1), eq(5L), any(), any(), eq(configuration.assignmentContext), any(), any(), eq(true));
    }

    @Test
    void returnsToThePersonThatStaffAssignedWhileWaiting() throws Exception {
        when(assignmentService.canReceiveTaskAssignment(eq("staff-3"), anyLong(), any())).thenReturn(true);
        requestCityCorrection();

        // Requesting the correction cleared the assignment, so somebody chose this person on purpose.
        task.setAssignedUserId("staff-3");
        var view = participantView();
        var result = participantEvent(view, changeCity(view));

        assertEquals("staff-3", ((ProcessNodeExecutionResultTaskAssigned) result).getAssignedUserId());
    }

    @Test
    void rejectionKeepsCorrections() throws Exception {
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, staffEvent(EVENT_REJECT, staffView().data()
                .putLiteral("name", "Ida Muster").putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")
                .putLiteral(choice("city"), "correct")));

        assertEquals("rejected", result.getViaPort());
        assertEquals("rejected", result.getNodeData().get("decision"));
        assertEquals("Ida Muster", result.getProcessData().get("name"));
    }

    @Test
    void dataWithoutAnyObjectionCannotBeRejected() throws Exception {
        var error = staffErrors(EVENT_REJECT, othersCorrect(staffView().data()));

        assertTrue(error.getMessage().contains("alle Felder als korrekt bewertet"), error.getMessage());
    }

    @Test
    void everyDecisionNeedsARatingForEachField() throws Exception {
        for (var event : List.of(EVENT_ACCEPT, EVENT_REQUEST_CORRECTION, EVENT_REJECT)) {
            assertErrors(staffErrors(event, staffView().data().putLiteral(choice("name"), "correct")), choice("city"));
        }
    }

    // endregion

    // region Rules for staff

    @Test
    void acceptingRequiresARatingForEveryFieldAndNoOpenCorrection() throws Exception {
        assertErrors(staffErrors(EVENT_ACCEPT, staffView().data()), choice("name"), choice("city"));
        assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Falsch")), choice("city"));
    }

    @Test
    void ratingsMustMatchTheChangesAndNeedAComment() throws Exception {
        assertErrors(staffErrors(EVENT_REJECT, staffView().data().putLiteral("name", "Ida Muster")
                .putLiteral(choice("name"), "corrected").putLiteral(choice("city"), "correction_needed")), note("name"), note("city"));

        var unchanged = staffView().data().putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Geändert")
                .putLiteral(choice("city"), "correct");
        assertErrors(staffErrors(EVENT_REJECT, unchanged), choice("name"));
    }

    @Test
    void staffOnlyChangeFieldsThatTheyChooseToCorrect() throws Exception {
        var view = staffView();
        var update = view.data().putLiteral("name", "Ida Muster").putLiteral("city", "Neustadt")
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler").putLiteral(choice("city"), "correct");

        var derived = deriveStaffInputs(view, update);
        assertFalse(derived.getElementStates().get("name").getDisabled());
        assertEquals("Ida Muster", derived.getEffectiveValues().get("name"));
        assertTrue(derived.getElementStates().get("city").getDisabled());
        assertEquals("Musterstadt", derived.getEffectiveValues().get("city"));

        var result = staffEvent(EVENT_ACCEPT, update);
        assertEquals("Ida Muster", result.getProcessData().get("name"));
        assertEquals("Musterstadt", result.getProcessData().get("city"), "An entry from before the final choice is ignored");
    }

    @Test
    void allFieldsAreLockedBeforeTheFirstChoice() throws Exception {
        var view = staffView();
        var states = deriveStaffInputs(view, view.data()).getElementStates();

        assertTrue(states.get("name").getDisabled());
        assertTrue(states.get("city").getDisabled());
        assertFalse(states.get(choice("name")).getDisabled());
        var order = frame(view.layout(), "name").getChildren().stream().map(BaseElement::getId).toList();
        assertEquals(List.of("name", note("name")), order);
    }

    @Test
    void ignoresACommentThatIsNoLongerDisplayed() throws Exception {
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("name"), "correct").putLiteral(note("name"), "Verworfen")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Falsch"));

        assertFalse(task.getNodeData().toString().contains("Verworfen"));
    }

    @Test
    void offersNoOwnCorrectionForFieldsThatTheDefinitionLocks() throws Exception {
        configuration.dataDefinition.findChild("name", TextInputElement.class).orElseThrow().setDisabled(true);

        assertEquals(List.of("correct", "correction_needed"), options(staffView().layout(), choice("name")));
        assertEquals(List.of("correct", "corrected", "correction_needed"), options(staffView().layout(), choice("city")));
    }

    @Test
    void namesTheParticipantByTheTitleOfTheirIdentity() throws Exception {
        var options = frame(staffView().layout(), "name").getOptions();
        assertEquals("Korrektur durch Ida Muster", options.getLast().label());
        var error = staffErrors(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()));
        assertTrue(error.getMessage().contains("„Korrektur durch Ida Muster“"), error.getMessage());

        instance.setIdentities(new IdentityDataMap());
        options = frame(staffView().layout(), "name").getOptions();
        assertEquals("Korrektur durch Beteiligte", options.getLast().label());
    }

    @Test
    void computedFieldsFollowACorrection() throws Exception {
        var copy = text("copy", "Kopie");
        copy.setDisabled(true);
        copy.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference("name")));
        configuration.dataDefinition.addChild(copy);
        task.getProcessData().put("copy", "Ida Mustr");

        var result = staffEvent(EVENT_ACCEPT, staffView().data().putLiteral("name", "Ida Muster")
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")
                .putLiteral(choice("city"), "correct").putLiteral(choice("copy"), "correct"));

        assertEquals("Ida Muster", result.getProcessData().get("copy"));
        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "accepted"));
        assertTrue(summary.contains("1 Korrektur · 1 Kommentar"), summary);
    }

    @Test
    void doesNotCountAComputedValueAsASecondParticipantCorrection() throws Exception {
        var copy = text("copy", "Kopie");
        copy.setDisabled(true);
        copy.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference("city")));
        configuration.dataDefinition.addChild(copy);
        task.getProcessData().put("copy", "Musterstadt");

        requestCityCorrection();
        var view = participantView();
        participantEvent(view, changeCity(view));
        assertEquals("Automatisch geändert", frame(staffView().layout(), "copy").getHistory().getFirst().action());
        var result = staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));

        assertEquals("Neustadt", result.getProcessData().get("copy"));
        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "accepted"));
        assertTrue(summary.contains("1 Korrektur · 1 Kommentar"), summary);
    }

    @Test
    void onlyFieldsThatAreConfirmedMustBeValid() throws Exception {
        task.getProcessData().remove("city");
        configuration.dataDefinition.findChild("city", TextInputElement.class).orElseThrow().setRequired(true);

        assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("city"), "correct")), "city");
        requestCityCorrection();
        // The participant can explain why the value is missing, but a change must be valid.
        var view = participantView();
        assertErrors(participantErrors(view, view.data().putLiteral(choice("city"), "changed")), choice("city"), "city");
        assertNull(participantErrors(view, view.data().putLiteral(choice("city"), "kept").putLiteral(note("city"), "Kein fester Wohnsitz")));
    }

    @Test
    void requestingACorrectionNeedsAMarkedFieldAndTheIdentity() throws Exception {
        assertNull(staffErrors(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data())).getDetails());

        instance.setIdentities(new IdentityDataMap());
        var error = staffErrors(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Falsch")));
        assertTrue(error.getMessage().contains("Identität"), error.getMessage());
    }

    @Test
    void confirmsTheRemainingFieldsWithoutOverwritingRatings() throws Exception {
        var result = staffEvent(EVENT_CONFIRM_REMAINING, staffView().data()
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Falsch"));

        assertInstanceOf(ProcessNodeExecutionResultTaskUpdated.class, result);
        var data = staffView().data();
        assertEquals("correction_needed", data.getLiteral(choice("name")));
        assertEquals("Falsch", data.getLiteral(note("name")));
        assertEquals("correct", data.getLiteral(choice("city")));
    }

    @Test
    void staffCannotChangeLockedFieldsOrSummariesUnnoticed() throws Exception {
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.addChild(text("summaryCity", "Ort", "city"));
        configuration.dataDefinition.findChild("name", TextInputElement.class).orElseThrow().setDisabled(true);
        configuration.dataDefinition = group("data", configuration.dataDefinition.getChildren().getFirst(), summary);
        configuration.internalInformation = group("internal", text("note", "Notiz", "untouched"));
        configuration.internalInformation.findChild("note", TextInputElement.class).orElseThrow().setDisabled(true);

        var view = staffView();
        assertEquals("bleibt", view.data().getLiteral("note"));
        var result = staffEvent(EVENT_ACCEPT, view.data().putLiteral(choice("name"), "correct")
                .putLiteral("name", "Manipuliert").putLiteral("summaryCity", "Manipuliert").putLiteral("note", "Manipuliert"));

        assertEquals(Map.of("name", "Ida Mustr", "city", "Musterstadt", "untouched", "bleibt"), result.getProcessData());
        assertFalse(result.getNodeData().get("unmapped").toString().contains("note"));
    }

    @Test
    void staffEditInternalInformationAcrossRoundsWithoutShowingItToParticipants() throws Exception {
        var required = text("reference", "Aktenzeichen");
        required.setRequired(true);
        var computed = text("greeting", "Anrede", null);
        computed.setDisabled(true);
        computed.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript)
                .setJavascriptCode(JavascriptCode.of("'Hallo ' + ctx.effectiveValues.city")));
        // The data key of the name is also reviewed, so only the review can change it.
        configuration.internalInformation = group("internal", text("note", "Notiz", "untouched"), required, computed, text("shownName", "Name", "name"));

        var children = ((GroupLayoutElement) staffView().layout()).getChildren().stream().map(BaseElement::getId).toList();
        assertTrue(children.contains("data-review-round"));
        assertTrue(children.indexOf("internal") > children.indexOf("data-review-round"));
        assertFalse(Boolean.TRUE.equals(deriveStaffInputs(staffView(), staffView().data()).getElementStates().get("note").getDisabled()));

        // Without the required reference, staff can request a correction, but not decide.
        var update = othersCorrect(staffView().data().putLiteral("note", "Nur intern")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));
        staffEvent(EVENT_REQUEST_CORRECTION, update);
        var view = participantView();
        assertFalse(json(Map.of("view", view)).toString().contains("Nur intern"));
        participantEvent(view, changeCity(view));
        assertEquals("bleibt", task.getProcessData().get("untouched"));

        var next = othersCorrect(staffView().data());
        assertEquals("Nur intern", next.getLiteral("note"));
        assertEquals("Hallo Neustadt", deriveStaffInputs(staffView(), next).getEffectiveValues().get("greeting"));
        assertErrors(staffErrors(EVENT_ACCEPT, next), "reference");
        assertUnsafe(next.clone().putLiteral("reference", "AZ-1").putLiteral("shownName", "Anders"), "Name", "Interne Zusatzinformationen › Name");
        var result = staffEvent(EVENT_ACCEPT, next.putLiteral("reference", "AZ-1"));

        assertEquals(Map.of("name", "Ida Mustr", "city", "Neustadt", "untouched", "Nur intern", "reference", "AZ-1"), result.getProcessData());
        assertEquals(Map.of("note", "Nur intern", "reference", "AZ-1", "greeting", "Hallo Neustadt", "shownName", "Ida Mustr"),
                result.getNodeData().get("internalValues"));
        assertFalse(result.getNodeData().get("unmapped").toString().contains("Nur intern"));
    }

    @Test
    void keepsTheFilesOfTheInternalInformation() throws Exception {
        var internal = UUID.randomUUID();
        var removed = UUID.randomUUID();
        configuration.internalInformation = group("internal", upload("evidence"));
        task.getProcessData().put("evidence", List.of(file(removed, "alt.pdf")));

        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("evidence", List.of(file(internal, "neu.pdf")))
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(internal), Map.of());
        verify(attachmentService).retain(17L, Set.of());
        var view = participantView();
        participantEvent(view, changeCity(view));
        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));

        assertEquals(Set.of(internal), FileUploadMultipartInputService.findAttachmentKeys(task.getProcessData().get("evidence")));
        verify(attachmentService).replace(17L, List.of(removed));
    }

    @Test
    void aFileRemovedFromTheInternalInformationStaysRemovedInLaterRounds() throws Exception {
        var removed = UUID.randomUUID();
        configuration.internalInformation = group("internal", upload("evidence"));
        task.getProcessData().put("evidence", List.of(file(removed, "alt.pdf")));

        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("evidence", null)
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
        var view = participantView();
        participantEvent(view, changeCity(view));
        var next = othersCorrect(staffView().data());
        assertNull(next.getLiteral("evidence"));
        staffEvent(EVENT_ACCEPT, next);

        assertNull(task.getProcessData().get("evidence"));
        verify(attachmentService).replace(17L, List.of(removed));
    }

    @Test
    void summariesDoNotWriteTheValuesThatTheyShow() throws Exception {
        var submitted = UUID.randomUUID();
        var replacement = UUID.randomUUID();
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.addChild(text("shownCity", "Ort", "city"));
        var shownDocument = upload("shownDocument");
        shownDocument.setDestinationKey("document");
        summary.addChild(shownDocument);
        configuration.dataDefinition = group("data", text("city", "Ort"), upload("document"), summary);
        task.getProcessData().put("document", List.of(file(submitted, "antrag.pdf")));

        var result = staffEvent(EVENT_ACCEPT, staffView().data()
                .putLiteral("city", "Neustadt").putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Umgezogen")
                .putLiteral("document", List.of(file(replacement, "antrag-neu.pdf")))
                .putLiteral(choice("document"), "corrected").putLiteral(note("document"), "Falsche Datei"));

        assertEquals("Neustadt", result.getProcessData().get("city"));
        assertEquals(Set.of(replacement), FileUploadMultipartInputService.findAttachmentKeys(task.getProcessData().get("document")));
        assertEquals("Neustadt", ((Map<?, ?>) result.getNodeData().get("data")).get("city"));
        verify(attachmentService).replace(17L, List.of(submitted));
    }

    @Test
    void summariesInDynamicStructuresDoNotWriteTheValuesThatTheyShow() throws Exception {
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.addChild(text("shownCity", "Ort", "city"));
        var address = group("address", text("city", "Ort"), summary);
        address.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("({...element, name: 'Anschrift'})")));
        configuration.dataDefinition = group("data", address);

        var result = staffEvent(EVENT_ACCEPT, staffView().data().putLiteral("city", "Neustadt")
                .putLiteral(choice("address"), "corrected").putLiteral(note("address"), "Umgezogen"));

        assertEquals("Neustadt", result.getProcessData().get("city"));
    }

    @Test
    void summariesInTheInternalInformationDoNotKeepAReplacedFileInUse() throws Exception {
        var submitted = UUID.randomUUID();
        var replacement = UUID.randomUUID();
        configuration.dataDefinition = group("data", upload("document"));
        var shown = upload("shownDocument");
        shown.setDestinationKey("document");
        configuration.internalInformation = group("internal", summary(shown), text("note", "Notiz"));
        task.getProcessData().put("document", List.of(file(submitted, "antrag.pdf")));

        staffEvent(EVENT_ACCEPT, staffView().data().putLiteral("note", "Ersetzt")
                .putLiteral("document", List.of(file(replacement, "antrag-neu.pdf")))
                .putLiteral(choice("document"), "corrected").putLiteral(note("document"), "Falsche Datei"));

        assertEquals(Set.of(replacement), FileUploadMultipartInputService.findAttachmentKeys(task.getProcessData().get("document")));
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(replacement), Map.of());
        verify(attachmentService).replace(17L, List.of(submitted));
    }

    @Test
    void summariesDoNotKeepAFileInUseThatTheOtherSideReplaced() throws Exception {
        // Without a data key, the summary shows the file that the reviewed field contains.
        var shown = upload("shownDocument");
        shown.setDestinationKey(null);
        shown.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript)
                .setJavascriptCode(JavascriptCode.of("ctx.effectiveValues.document")));
        for (var internal : List.of(false, true)) {
            var byStaff = UUID.randomUUID();
            var byParticipant = UUID.randomUUID();
            clearInvocations(attachmentService);
            task.setNodeData(Map.of());
            task.getProcessData().put("document", List.of(file(UUID.randomUUID(), "antrag.pdf")));
            configuration.dataDefinition = group("data", text("city", "Ort"), upload("document"));
            configuration.internalInformation = null;
            if (internal) {
                configuration.internalInformation = group("internal", summary(shown));
            } else {
                configuration.dataDefinition.addChild(summary(shown));
            }

            staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                    .putLiteral("document", List.of(file(byStaff, "antrag-neu.pdf")))
                    .putLiteral(choice("document"), "corrected").putLiteral(note("document"), "Falsche Datei")
                    .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));
            verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(byStaff), Map.of());
            var view = participantView();
            participantEvent(view, changeCity(view).putLiteral(choice("document"), "changed")
                    .putLiteral("document", List.of(file(byParticipant, "antrag-final.pdf"))));

            verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(byParticipant), Map.of());
        }
    }

    @Test
    void theProcessDataDecideWhichFilesOfFieldsWithTheSameDataKeyStayInUse() throws Exception {
        var submitted = UUID.randomUUID();
        var replacement = UUID.randomUUID();
        var internalReplacement = UUID.randomUUID();
        var withoutKey = UUID.randomUUID();
        var internalInRow = UUID.randomUUID();
        var sameKey = upload("internalDocument");
        sameKey.setDestinationKey("document");
        var noKey = upload("attachment");
        noKey.setDestinationKey(null);
        var noKeyInRow = upload("rowAttachment");
        noKeyInRow.setDestinationKey(null);
        var notes = new ReplicatingContainerLayoutElement();
        notes.setId("notes");
        notes.setDestinationKey("notes");
        notes.setChildren(List.of(noKeyInRow));
        configuration.dataDefinition = group("data", upload("document"), noKey);
        configuration.internalInformation = group("internal", sameKey, notes);
        var row = new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral("rowAttachment", List.of(file(internalInRow, "vermerk.pdf"))));

        for (var changesInternalField : List.of(false, true)) {
            clearInvocations(attachmentService);
            task.setNodeData(Map.of());
            task.getProcessData().put("document", List.of(file(submitted, "antrag.pdf")));
            var update = staffView().data()
                    .putLiteral("document", List.of(file(replacement, "antrag-neu.pdf")))
                    .putLiteral(choice("document"), "corrected").putLiteral(note("document"), "Falsche Datei")
                    .putLiteral("attachment", List.of(file(withoutKey, "anhang.pdf")))
                    .putLiteral(choice("attachment"), "corrected").putLiteral(note("attachment"), "Fehlte")
                    .putLiteral("notes", List.of(row));
            if (changesInternalField) {
                assertUnsafe(update.clone().putLiteral("internalDocument", List.of(file(internalReplacement, "antrag-intern.pdf"))), "Nachweis", "Interne Zusatzinformationen › Nachweis");
            }
            staffEvent(EVENT_ACCEPT, update);

            assertEquals(Set.of(replacement), FileUploadMultipartInputService.findAttachmentKeys(task.getProcessData().get("document")));
            verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(replacement, withoutKey, internalInRow), Map.of());
            verify(attachmentService).replace(17L, List.of(submitted));
            // The recorded values still show the file that lost, so it is not deleted.
            verify(attachmentService).retain(17L, Set.of(submitted));
        }
    }

    private static SummaryLayoutElement summary(BaseFormElement... children) {
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(children));
        return summary;
    }

    // endregion

    // region Rules for participants

    @Test
    void sendsTheNoticeToParticipantsWithTheRequestedCorrectionOnly() throws Exception {
        var request = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, staffEvent(EVENT_REQUEST_CORRECTION,
                othersCorrect(staffView().data()
                        .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")
                        .putLiteral(NOTICE_FIELD_ID, "  Bitte Meldebescheinigung bereithalten\n[Klick](https://boese.example)  "))));

        var expected = "Bitte Meldebescheinigung bereithalten  \n\\[Klick\\]\\(https\\://boese\\.example\\)";
        assertEquals("<p>Bitte prüfen Sie Ihre Angaben.</p>\n\n**Hinweis der Prüfung**\n\n" + expected,
                request.getCommunicationRequest().message().markdownBody());
        var participantView = participantView();
        verify(events).save(argThat(event -> "Korrektur angefordert".equals(event.getTitle())
                && event.getMessage().contains("Für 1 Feld ist eine Korrektur nötig")
                && !event.getMessage().contains("Meldebescheinigung")
                && event.getDetails().get("notice").toString().contains("Meldebescheinigung")
                && List.of("Ort").equals(event.getDetails().get("requestedFields"))));
        var hint = instructions(participantView.layout());
        assertEquals(1, hint.round());
        assertEquals("Bitte Meldebescheinigung bereithalten\n[Klick](https://boese.example)", hint.notice());

        // The notice belongs to one request: the next round starts without it and sends none.
        participantEvent(participantView, changeCity(participantView));
        assertNull(staffView().data().getLiteral(NOTICE_FIELD_ID));
        var next = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, staffEvent(EVENT_REQUEST_CORRECTION,
                othersCorrect(staffView().data().putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Noch falsch"))));
        assertEquals("<p>Bitte prüfen Sie Ihre Angaben.</p>", next.getCommunicationRequest().message().markdownBody());
        var nextHint = instructions(participantView().layout());
        assertEquals(2, nextHint.round());
        assertNull(nextHint.notice());
    }

    @Test
    void letsStaffEditTheMessageBeforeItIsSent() throws Exception {
        useManualMessage();
        var request = othersCorrect(staffView().data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")
                .putLiteral(NOTICE_FIELD_ID, "Bis Freitag"));

        // Requesting the correction only opens the message step.
        assertInstanceOf(ProcessNodeExecutionResultTaskUpdated.class, staffEvent(EVENT_REQUEST_CORRECTION, request));
        var messageView = staffView();
        assertEquals(List.of(EVENT_SEND_MESSAGE, EVENT_BACK_TO_REVIEW), messageView.events().stream().map(TaskViewEvent::event).toList());
        assertEquals("Bitte anpassen", messageView.data().getLiteral(MESSAGE_SUBJECT_FIELD_ID));
        assertEquals("<p>Vorlage</p>", messageView.data().getLiteral(MESSAGE_CONTENT_FIELD_ID));
        assertErrors(staffErrors(EVENT_SEND_MESSAGE, messageView.data().putLiteral(MESSAGE_SUBJECT_FIELD_ID, " ")), MESSAGE_SUBJECT_FIELD_ID);

        // A tab that still shows the review must not replace the draft of the message.
        assertOutdated(() -> staffSave(request));
        staffSave(messageView.data().putLiteral(MESSAGE_SUBJECT_FIELD_ID, "Entwurf"));
        assertEquals("Entwurf", staffView().data().getLiteral(MESSAGE_SUBJECT_FIELD_ID));

        // Going back restores the review with its ratings.
        staffEvent(EVENT_BACK_TO_REVIEW, messageView.data());
        assertOutdated(() -> staffSave(messageView.data()));
        assertEquals("correction_needed", staffView().data().getLiteral(choice("city")));

        staffEvent(EVENT_REQUEST_CORRECTION, request);
        // The message step sends only the message, the review inputs come from the server.
        var sent = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, staffEvent(EVENT_SEND_MESSAGE,
                staffView().data().putLiteral(MESSAGE_SUBJECT_FIELD_ID, "Geänderter Betreff")
                        .putLiteral(MESSAGE_CONTENT_FIELD_ID, "<p>Geändert</p>")));
        var message = sent.getCommunicationRequest().message();
        assertEquals("Geänderter Betreff", message.subject());
        assertEquals("<p>Geändert</p>\n\n**Hinweis der Prüfung**\n\nBis Freitag", message.markdownBody());
        assertEquals(Map.of(), sent.getRuntimeData());
        assertEquals(DataReviewState.Action.CorrectionNeeded, DataReviewState.from(task.getNodeData()).rating("city"));
    }

    @Test
    void aMessageCannotBeSentWithTheRequestThatReplacedItsOwn() throws Exception {
        useManualMessage();
        requestCityCorrection();
        var outdatedTab = staffView().data().putLiteral(MESSAGE_SUBJECT_FIELD_ID, "Ort korrigieren");
        staffSave(outdatedTab.clone());
        assertEquals(outdatedTab.getLiteral(REVISION), staffView().data().getLiteral(REVISION), "Saving a draft keeps the request");

        // Another tab goes back and requests a correction of the name instead.
        staffEvent(EVENT_BACK_TO_REVIEW, staffView().data());
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("city"), "correct")
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));

        assertOutdated(() -> staffEvent(EVENT_SEND_MESSAGE, outdatedTab.clone()));
        assertOutdated(() -> staffEvent(EVENT_BACK_TO_REVIEW, outdatedTab.clone()));
        assertOutdated(() -> staffSave(outdatedTab.clone()));
        var sent = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, staffEvent(EVENT_SEND_MESSAGE, staffView().data()));
        assertEquals("Bitte anpassen", sent.getCommunicationRequest().message().subject());
    }

    @Test
    void ratingsBelongToTheirReviewerIfSomeoneElseSendsTheMessage() throws Exception {
        useManualMessage();
        requestCityCorrection();
        var reviewed = Instant.now();
        reviewer.setId("staff-3").setFullName("Kim Muster");
        staffEvent(EVENT_SEND_MESSAGE, staffView().data());

        var history = DataReviewState.from(task.getNodeData()).history();
        assertEquals(Set.of("staff-1 Ada Beispiel"), history.stream()
                .map(entry -> entry.personId() + " " + entry.personName()).collect(Collectors.toSet()));
        assertTrue(history.stream().noneMatch(entry -> Instant.parse(entry.at()).isAfter(reviewed)));
        verify(events).save(argThat(event -> "Korrektur angefordert".equals(event.getTitle())
                && "staff-3".equals(event.getConcernedUserId())
                && event.getMessage().startsWith("In Runde 1 hat „Kim Muster“ eine Rückmeldung")
                && event.getMessage().endsWith(" Die Bewertungen stammen von „Ada Beispiel“.")));

        var view = participantView();
        assertEquals("staff-1", assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class,
                participantEvent(view, changeCity(view))).getAssignedUserId());
    }

    @Test
    void sendsRequestsThatWereStoredWithoutTheirReviewer() throws Exception {
        useManualMessage();
        requestCityCorrection();
        task.setRuntimeData(new HashMap<>(Map.of("dataReviewRequest", task.getRuntimeData().get("dataReviewRequest"))));

        staffSave(staffView().data());
        staffEvent(EVENT_SEND_MESSAGE, staffView().data());

        assertEquals("staff-1", DataReviewState.from(task.getNodeData()).history().getFirst().personId());
        verify(events).save(argThat(event -> "Korrektur angefordert".equals(event.getTitle()) && !event.getMessage().contains("Bewertungen")));
    }

    @Test
    void requestingACorrectionNeedsAValidDispatchMode() {
        configuration.messageConfig.executionType = null;
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.onEventFromStaffTaskView(staffContext(),
                othersCorrect(staffView().data().putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Falsch")),
                EVENT_REQUEST_CORRECTION));
    }

    @Test
    void staffCorrectionsNeedTheAgreementOfParticipantsIfConfigured() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        var correction = staffView().data().putLiteral("name", "Ida Muster")
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")
                .putLiteral(choice("city"), "correct");

        // Staff cannot accept their own correction, but they can present it without requesting another one.
        assertErrors(staffErrors(EVENT_ACCEPT, correction), choice("name"));
        var handOver = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, staffEvent(EVENT_REQUEST_CORRECTION, correction));
        // Nothing has to be corrected, so the texts ask for a look at the corrections instead.
        assertEquals("Korrekturen prüfen", handOver.getCommunicationRequest().message().callToActions().getFirst().title());

        var view = participantView();
        assertEquals("Korrekturen prüfen", element(view.layout(), "data-review-participant-headline", HeadlineContentElement.class).getContent());
        assertEquals(List.of("agreed", "changed", "kept"), options(view.layout(), choice("name")));
        assertEquals(List.of("changed", "kept"), options(view.layout(), choice("city")));
        assertEquals("Tippfehler", frame(view.layout(), "name").getRequest());
        // Only an objection needs a comment; keeping a value that staff did not correct does not.
        assertTrue(element(view.layout(), note("name"), TextInputElement.class).getRequired());
        assertFalse(element(view.layout(), note("city"), TextInputElement.class).getRequired());
        assertFalse(element(view.layout(), changeNote("name"), TextInputElement.class).getRequired());
        assertErrors(participantErrors(view, view.data().putLiteral(choice("city"), "kept")), choice("name"));
        // An objection needs a reason, and only corrections by staff can be agreed to.
        assertErrors(participantErrors(view, view.data().putLiteral(choice("name"), "kept").putLiteral(choice("city"), "agreed")),
                note("name"), choice("city"));
        assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, participantEvent(view, view.data()
                .putLiteral(choice("name"), "agreed").putLiteral(note("name"), "Ignoriert")
                .putLiteral(choice("city"), "kept")));

        // The agreed name is settled and shows as geeint until anybody changes it.
        var staffView = staffView();
        assertTrue(instructions(staffView.layout()).text()
                .contains("Kein Feld muss neu bewertet werden. Felder mit Zustimmung der Beteiligten sind als „Geeint“ vorbelegt."));
        assertEquals("correct", staffView.data().getLiteral(choice("name")));
        assertEquals("Geeint", frame(staffView.layout(), "name").getOptions().getFirst().label());
        assertEquals("Korrekt", frame(staffView.layout(), "city").getOptions().getFirst().label());
        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, staffEvent(EVENT_ACCEPT, staffView.data()));

        assertEquals("Ida Muster", completed.getProcessData().get("name"));
        var history = DataReviewState.from(completed.getNodeData()).history();
        assertEquals(List.of("1 staff-1 name corrected", "1 staff-1 city correct", "1 applicant name agreed"),
                history.stream().map(entry -> entry.round() + " " + entry.personId() + " " + entry.elementId() + " " + entry.action().key()).toList());
        assertNull(history.getLast().note());
        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "accepted"));
        verify(events).save(argThat(event -> "Angaben geeint".equals(event.getTitle())
                && event.getMessage().contains("für 1 Feld")
                && List.of("Name").equals(event.getDetails().get("agreedFields"))));
        assertTrue(summary.contains("1 Korrektur · 1 Kommentar · 1 Einigung · 0 Widersprüche"), summary);
    }

    @Test
    void participantsSeeWhoConfirmedAValue() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("name", "Ida Muster")
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")));
        var view = participantView();
        assertEquals("Von der Prüfung bestätigt", frame(view.layout(), "city").getPending().label());

        participantEvent(view, view.data().putLiteral(choice("name"), "agreed"));
        requestCityCorrection();
        assertEquals("Geeint", frame(participantView().layout(), "name").getPending().label());
    }

    @Test
    void anObjectionToAStaffCorrectionReturnsTheFieldForAnotherRating() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("name", "Ida Muster")
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")));
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Ich heiße Mustr"));

        var staffView = staffView();
        assertNull(staffView.data().getLiteral(choice("name")));
        assertEquals("Ida Muster", staffView.data().getLiteral("name"));
        assertEquals(DataReviewState.Action.Objected, DataReviewState.from(task.getNodeData()).history().getLast().action());
    }

    @Test
    void anObjectedCorrectionCannotBeSettledWithoutTheParticipant() throws Exception {
        objectToCorrectedName();

        // Neither accepting nor another round for a different field may pass the value as correct.
        assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct")), choice("name"));
        assertErrors(staffErrors(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("name"), "correct")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")), choice("name"));
        // The shortcut for the other fields leaves it open.
        var confirmed = node.onEventFromStaffTaskView(staffContext(), staffView().data(), EVENT_CONFIRM_REMAINING).orElseThrow();
        assertFalse(json(confirmed.getRuntimeData()).toString().contains(choice("name")));
        // Rejecting needs no agreement.
        assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                staffEvent(EVENT_REJECT, staffView().data().putLiteral(choice("name"), "correct")));
    }

    @Test
    void anObjectedCorrectionOfAListCannotBeAccepted() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        useChildren();
        task.getProcessData().put("children", List.of(Map.of(), Map.of()));
        var update = staffView().data().putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Doppelt");
        rows(update).removeFirst();
        othersCorrect(update);
        for (var field : DataReviewForm.rowFields(configuration.dataDefinition.findChild("children", ReplicatingContainerLayoutElement.class).orElseThrow(), new ComputedElementStates())) {
            putInRow(update, 0, choice(field.getId()), "correct");
        }
        staffEvent(EVENT_REQUEST_CORRECTION, update);
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("children"), "kept").putLiteral(note("children"), "Beide gehören dazu"));

        var errors = assertInstanceOf(DerivedRuntimeElementData.class,
                staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("children"), "correct")).getDetails());
        assertNotNull(errors.getElementStates().get(choice("children")).getError());
    }

    @Test
    void staffCanPresentAnObjectedCorrectionAgain() throws Exception {
        objectToCorrectedName();
        var request = staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Laut Ausweis Muster");
        var handOver = assertInstanceOf(ProcessNodeExecutionResultTaskAssignedCustomer.class, staffEvent(EVENT_REQUEST_CORRECTION, request));
        assertEquals("Korrekturen prüfen", handOver.getCommunicationRequest().message().callToActions().getFirst().title());

        // The value is the one staff want, so the participant is asked to agree and not to correct it.
        var view = participantView();
        assertEquals("Korrekturen prüfen", element(view.layout(), "data-review-participant-headline", HeadlineContentElement.class).getContent());
        assertEquals("Wert wurde korrigiert", frame(view.layout(), "name").getPending().label());
        assertEquals("Laut Ausweis Muster", frame(view.layout(), "name").getRequest());
        assertEquals(List.of("agreed", "changed", "kept"), options(view.layout(), choice("name")));
        assertErrors(participantErrors(view, view.data().putLiteral(choice("name"), "kept")), note("name"));

        // Another objection leaves the correction open, no matter how many rounds follow.
        participantEvent(view, view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Ich heiße Mustr"));
        assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct")), choice("name"));

        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Laut Ausweis Muster"));
        view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "agreed"));
        var staffView = staffView();
        assertEquals("correct", staffView.data().getLiteral(choice("name")));
        assertEquals("Geeint", frame(staffView.layout(), "name").getOptions().getFirst().label());
        assertEquals("Ida Muster", staffEvent(EVENT_ACCEPT, staffView.data()).getProcessData().get("name"));
    }

    @Test
    void participantsCannotAgreeToAProposalThatTheirTabDoesNotShow() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        proposeName("Ida Muster");
        var outdatedTab = participantView();
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Ich heiße Mustermann"));
        proposeName("Ida Mustermann");

        assertOutdated(() -> participantEvent(outdatedTab, outdatedTab.data().putLiteral(choice("name"), "agreed")));
        assertTrue(DataReviewState.from(task.getNodeData()).history().stream()
                .noneMatch(entry -> entry.action() == DataReviewState.Action.Agreed));

        var reloaded = participantView();
        assertEquals("Ida Mustermann", reloaded.data().getLiteral("name"));
        participantEvent(reloaded, reloaded.data().putLiteral(choice("name"), "agreed"));
    }

    @Test
    void staffCannotRateOrSaveInATabThatShowsAnEarlierRound() throws Exception {
        var outdatedInput = othersCorrect(staffView().data());
        requestCityCorrection();
        var view = participantView();
        participantEvent(view, changeCity(view));

        assertOutdated(() -> staffEvent(EVENT_ACCEPT, outdatedInput));
        assertOutdated(() -> staffEvent(EVENT_CONFIRM_REMAINING, outdatedInput));
        // An automatic save would otherwise rate the new value as correct in the draft of this round.
        assertOutdated(() -> staffSave(outdatedInput));
        assertEquals("Neustadt", staffView().data().getLiteral("city"));
        assertNull(staffView().data().getLiteral(choice("city")));
    }

    @Test
    void inputsWithoutARevisionAreOutdated() throws Exception {
        var staffInput = othersCorrect(staffView().data());
        staffInput.remove(REVISION);
        assertOutdated(() -> staffEvent(EVENT_ACCEPT, staffInput));
        assertOutdated(() -> staffSave(staffInput));

        requestCityCorrection();
        var view = participantView();
        var participantInput = changeCity(view);
        participantInput.remove(REVISION);
        assertOutdated(() -> participantEvent(view, participantInput));
    }

    @Test
    void aTabStaysUsableWhileItsRoundIsOpen() throws Exception {
        // The input of one tab is saved, completed, rejected by the validation and sent again.
        var staffInput = staffView().data().putLiteral(choice("city"), "correction_needed");
        staffSave(staffInput);
        staffEvent(EVENT_CONFIRM_REMAINING, staffInput);
        assertEquals("correct", staffView().data().getLiteral(choice("name")), "A reload shows the draft");
        staffInput.putLiteral(choice("name"), "correct");
        assertErrors(staffErrors(EVENT_REQUEST_CORRECTION, staffInput), note("city"));
        staffSave(staffInput.putLiteral(note("city"), "Bitte prüfen"));
        staffEvent(EVENT_REQUEST_CORRECTION, staffInput);

        var view = participantView();
        assertErrors(participantErrors(view, view.data()), choice("city"));
        participantEvent(view, changeCity(view));
        // The receipt is derived as well, but it has no inputs that could be outdated.
        node.prepareCustomerTaskViewDerivation(participantContext(), new AuthoredElementValues(), new ElementDerivationOptions());
    }

    @Test
    void anotherStaffCorrectionAfterAnObjectionNeedsAgreementToo() throws Exception {
        objectToCorrectedName();
        var correction = staffView().data().putLiteral("name", "Ida Mustr-Muster")
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Beide Namen");
        assertErrors(staffErrors(EVENT_ACCEPT, correction), choice("name"));
        staffEvent(EVENT_REQUEST_CORRECTION, correction);
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "agreed"));

        assertEquals("Ida Mustr-Muster", staffEvent(EVENT_ACCEPT, staffView().data()).getProcessData().get("name"));
    }

    @Test
    void aValueThatTheParticipantChangedAfterAnObjectionCanBeAccepted() throws Exception {
        objectToCorrectedName();
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Laut Ausweis Muster"));
        var view = participantView();
        participantEvent(view, view.data().putLiteral("name", "Ida Mustr-Muster").putLiteral(choice("name"), "changed"));

        var completed = staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct"));
        assertEquals("Ida Mustr-Muster", completed.getProcessData().get("name"));
    }

    @Test
    void participantsSeeCommentsButNoInternalDetails() throws Exception {
        configuration.internalInformation = group("internal", text("note", "Notiz", "untouched"));
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte Wohnort angeben")
                .putLiteral(REMARK_FIELD_ID, "Interner Vermerk")));

        var json = JsonMapperFactory.getInstance().writeValueAsString(participantView());

        assertTrue(json.contains("Bitte Wohnort angeben"));
        for (var internal : List.of("Ada Beispiel", "staff-1", "Interner Vermerk", "Geheimes Prüfziel", "bleibt")) {
            assertFalse(json.contains(internal), internal);
        }
    }

    @Test
    void listsExplainHowToChangeTheirRowsInAdditionToTheRequest() throws Exception {
        useChildren();
        assertTrue(frame(staffView().layout(), "children").getInstruction().contains("ihre Reihenfolge angepasst werden muss"));
        var update = staffView().data().putLiteral(choice("name"), "correct")
                .putLiteral(choice("children"), "correction_needed").putLiteral(note("children"), "Ein Kind fehlt");
        rateRows(update, "correct");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        assertEquals("Ein Kind fehlt", frame(participantView().layout(), "children").getRequest());
        assertEquals("""
                Mit „Angabe ändern“ können Sie Datensätze hinzufügen, entfernen oder gegebenenfalls ihre Reihenfolge ändern. \
                Die Angaben innerhalb jedes Datensatzes bearbeiten Sie einzeln.""", frame(participantView().layout(), "children").getInstruction());
    }

    @Test
    void participantsMustAnswerEveryRequestedCorrection() throws Exception {
        requestCityCorrection();

        var view = participantView();
        assertErrors(participantErrors(view, view.data()), choice("city"));
        assertErrors(participantErrors(view, view.data().putLiteral(choice("city"), "changed")), choice("city"));
        assertErrors(participantErrors(view, view.data().putLiteral(choice("city"), "kept")), note("city"));
    }

    @Test
    void participantsSeeOnlyTheCommentOfTheirChoiceMarkedAsRequiredOrOptional() throws Exception {
        requestCityCorrection();

        var view = participantView();
        assertTrue(element(view.layout(), note("city"), TextInputElement.class).getRequired());
        assertFalse(element(view.layout(), changeNote("city"), TextInputElement.class).getRequired());

        var changing = deriveLikeTheController(view, changeCity(view)).getElementStates();
        assertTrue(changing.get(changeNote("city")).getVisible());
        assertFalse(changing.get(note("city")).getVisible());
        var keeping = deriveLikeTheController(view, view.data().putLiteral(choice("city"), "kept")).getElementStates();
        assertFalse(keeping.get(changeNote("city")).getVisible());
        assertTrue(keeping.get(note("city")).getVisible());

        // A comment that was written for a change and is hidden now does not explain keeping the value.
        assertErrors(participantErrors(view, view.data().putLiteral(choice("city"), "kept").putLiteral(changeNote("city"), "Stimmt so")),
                note("city"));
    }

    @Test
    void participantsOnlyChangeFieldsThatTheyChooseToChange() throws Exception {
        requestCityCorrection();

        var view = participantView();
        assertTrue(deriveLikeTheController(view, view.data()).getElementStates().get("city").getDisabled());
        assertFalse(deriveLikeTheController(view, changeCity(view)).getElementStates().get("city").getDisabled());
        participantEvent(view, view.data().putLiteral("city", "Neustadt").putLiteral(choice("city"), "kept").putLiteral(note("city"), "Stimmt so"));

        assertEquals("Musterstadt", staffView().data().getLiteral("city"));
        assertEquals(DataReviewState.Action.Objected, DataReviewState.from(task.getNodeData()).history().getLast().action());
    }

    @Test
    void participantsOnlyChangeMarkedFieldsByDefault() throws Exception {
        requestCityCorrection();

        var view = participantView();
        assertEquals(List.of(), options(view.layout(), choice("name")));
        assertEquals("Von der Prüfung bestätigt", frame(view.layout(), "name").getPending().label());
        assertFalse(frame(view.layout(), "name").getRequired());
        var history = frame(view.layout(), "name").getHistory();
        assertEquals(1, history.size());
        assertEquals(1, history.getFirst().round());
        assertEquals("Prüfung", history.getFirst().actor());
        assertEquals("Korrekt", history.getFirst().action());
        participantEvent(view, changeCity(view).putLiteral("name", "Manipuliert").putLiteral(choice("name"), "changed"));

        assertEquals("Ada Beispiel", frame(staffView().layout(), "name").getHistory().getFirst().actor());
        assertEquals("Ida Mustr", staffView().data().getLiteral("name"));
        assertEquals("Neustadt", staffView().data().getLiteral("city"));
    }

    @Test
    void onlyDocumentedRoundsContributeToTheHistoryAndOnlyTheLatestReplyToTheField() throws Exception {
        requestCityCorrection();
        var first = participantView();
        participantEvent(first, changeCity(first).putLiteral(changeNote("city"), "Umgezogen"));

        requestCityCorrection();
        var second = participantView();
        participantEvent(second, second.data().putLiteral(choice("city"), "changed").putLiteral("city", "Altstadt"));

        var city = frame(staffView().layout(), "city");
        assertNull(city.getParticipantComment());
        assertTrue(city.getHistory().stream().anyMatch(entry -> "Umgezogen".equals(entry.comment())));

        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Schreibweise prüfen")));
        var name = frame(participantView().layout(), "name");
        assertEquals(List.of(3, 1), name.getHistory().stream().map(ReviewFrameHistoryEntry::round).toList());
    }

    @Test
    void aVoluntaryCommentOnAnUnchangedFieldIsShownForOneHandover() throws Exception {
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        requestCityCorrection();
        var first = participantView();
        participantEvent(first, changeCity(first).putLiteral(choice("name"), "kept").putLiteral(note("name"), "Wie im Ausweis"));
        var name = frame(staffView().layout(), "name");
        assertEquals("Kommentiert", name.getHistory().getFirst().action());
        assertEquals("Wie im Ausweis", name.getParticipantComment());

        requestCityCorrection();
        var second = participantView();
        participantEvent(second, second.data().putLiteral(choice("name"), "kept")
                .putLiteral(choice("city"), "changed").putLiteral("city", "Altstadt"));
        assertNull(frame(staffView().layout(), "name").getParticipantComment());
    }

    @Test
    void participantsChangeAllFieldsIfConfigured() throws Exception {
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("name"), "correct")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Falsch"));

        var view = participantView();
        assertEquals("Von der Prüfung bestätigt.", frame(view.layout(), "name").getInstruction());
        assertEquals(List.of("changed", "kept"), options(view.layout(), choice("name")));
        participantEvent(view, changeCity(view).putLiteral("name", "Ida Neu").putLiteral(choice("name"), "changed"));

        var data = staffView().data();
        assertEquals("Ida Neu", data.getLiteral("name"));
        assertNull(data.getLiteral(choice("name")), "A changed field must be rated again");
    }

    @Test
    void participantsFillInFieldsThatBecomeVisibleThroughTheirChange() throws Exception {
        var district = text("district", "Ortsteil");
        district.setRequired(true);
        district.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of("equals", new NoCodeReference("city"), new NoCodeStaticValue("Neustadt")))
                .recalculateReferencedIds());
        configuration.dataDefinition.addChild(district);
        requestCityCorrection();

        var view = participantView();
        var update = changeCity(view);
        assertErrors(participantErrors(view, update), "district");
        participantEvent(view, update.putLiteral("district", "Nord"));

        var staffData = staffView().data();
        assertEquals("Nord", staffData.getLiteral("district"));
        assertErrors(staffErrors(EVENT_ACCEPT, staffData.putLiteral(choice("name"), "correct")), choice("city"), choice("district"));
    }

    @Test
    void lockedFieldsWithADefaultKeepTheValueStaffEntered() throws Exception {
        var name = configuration.dataDefinition.findChild("name", TextInputElement.class).orElseThrow();
        name.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeStaticValue("Standard")));
        requestCityCorrection();

        var view = participantView();
        participantEvent(view, changeCity(view));

        assertEquals("Ida Mustr", staffView().data().getLiteral("name"));
    }

    @Test
    void theLinkShowsAReceiptWhileStaffReview() throws Exception {
        var view = node.getCustomerTaskView(participantContext());

        assertNull(view.requiredExistingIdentityId());
        assertTrue(view.events().isEmpty());
        assertTrue(view.data().isEmpty());
        assertTrue(node.getCompletedCustomerTaskView(participantContext()).data().isEmpty());
    }

    @Test
    void theExpiryNoticeNeedsNoPreparation() throws Exception {
        requestCityCorrection();
        task.setStatus(ProcessTaskStatus.DeadlineExceeded);
        // The controller shows its own notice, for which it does not derive the configuration.
        var context = new ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config>(
                logger(), nodeEntity, instance, task, null, IDENTITY_ID, null, null, executionData());

        assertDoesNotThrow(() -> node.prepareCustomerTaskViewDerivation(context, new AuthoredElementValues(), new ElementDerivationOptions()));
    }

    // endregion

    // region Special fields

    @Test
    void ratesEachFieldOfEachRow() throws Exception {
        useChildren();
        var view = staffView();
        assertEquals(List.of("correct", "corrected", "correction_needed"), options(view.layout(), choice("children")));

        var unrated = staffErrors(EVENT_ACCEPT, view.data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct"));
        var rowErrors = assertInstanceOf(DerivedRuntimeElementData.class, unrated.getDetails()).getElementStates().get("children").getSubStates();
        assertEquals(2, rowErrors.size(), "The form shows the missing ratings in their rows");
        assertNotNull(rowErrors.getLast().getStates().get(choice("firstName")).getError());

        var update = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
        putInRow(update, 0, choice("firstName"), "correct");
        putInRow(update, 1, choice("firstName"), "correction_needed");
        putInRow(update, 1, note("firstName"), "Bitte die Schreibweise prüfen");
        staffEvent(EVENT_REQUEST_CORRECTION, update);
        var requested = DataReviewState.from(task.getNodeData()).fields().stream()
                .filter(field -> field.rating() == DataReviewState.Action.CorrectionNeeded)
                .toList();
        assertEquals(List.of("Kinder › Datensatz 2 › Vorname"), requested.stream().map(DataReviewState.Field::label).toList());

        var participant = participantView();
        // The form derives again only for choices that an element of its definition references.
        assertTrue(element(participant.layout(), note("firstName"), TextInputElement.class)
                .getVisibility().getReferencedIds().contains(choice("firstName")));
        var input = participant.data();
        putInRow(input, 0, "firstName", "Kimberly");
        putInRow(input, 1, "firstName", "Robyn");
        putInRow(input, 1, choice("firstName"), "changed");
        var rows = deriveLikeTheController(participant, input).getElementStates().get("children").getSubStates();
        assertTrue(rows.getFirst().getStates().get("firstName").getDisabled(), "Only the requested row opens");
        assertFalse(rows.getLast().getStates().get("firstName").getDisabled());
        var request = assertInstanceOf(ReviewFrameLayoutElement.class, rows.getLast().getStates().get(choice("firstName")).getOverride());
        assertEquals("Bitte die Schreibweise prüfen", request.getRequest());
        participantEvent(participant, input);

        var answer = DataReviewState.from(task.getNodeData()).history().getLast();
        assertEquals("Kinder › Datensatz 2 › Vorname", answer.label());
        assertEquals("Robyn", answer.changes().getFirst().newValue());
        var accept = staffView().data();
        putInRow(accept, 1, choice("firstName"), "correct");
        var result = staffEvent(EVENT_ACCEPT, accept);
        assertEquals(List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robyn")), result.getProcessData().get("children"));
    }

    @Test
    void rowsAreOnlyAddedOrRemovedWithTheChoiceForTheList() throws Exception {
        useChildren();
        var staff = staffView();
        var removed = staff.data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "corrected");
        rows(removed).removeFirst();
        putInRow(removed, 0, choice("firstName"), "correct");
        var open = deriveStaffInputs(staff, removed).getElementStates().get("children");
        assertFalse(open.isRowsFixed());
        assertEquals(1, open.getSubStates().size());

        // Any other choice restores the removed row as it was at the last hand-over, so it has no rating in the first round.
        removed.putLiteral(choice("children"), "correct");
        var fixed = deriveStaffInputs(staff, removed);
        assertTrue(fixed.getElementStates().get("children").isRowsFixed());
        assertEquals(List.of("Kim", "Robin"), firstNames(fixed));
        assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, removed).getDetails());
        staffEvent(EVENT_CONFIRM_REMAINING, removed);
        assertEquals("correct", rows(staffView().data()).getFirst().getValues().getLiteral(choice("firstName")), "The restored row is confirmed as well");
        task.setRuntimeData(Map.of());

        var update = staffView().data().putLiteral(choice("name"), "correct")
                .putLiteral(choice("children"), "correction_needed").putLiteral(note("children"), "Ein Kind fehlt");
        putInRow(update, 0, choice("firstName"), "correct");
        putInRow(update, 1, choice("firstName"), "correct");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        var view = participantView();
        var added = view.data();
        rows(added).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral("firstName", "Sam")));
        var errors = assertInstanceOf(DerivedRuntimeElementData.class, participantErrors(view, added).getDetails()).getElementStates();
        assertNotNull(errors.get(choice("children")).getError(), "Only the missing choice is an error");
        assertNull(errors.get("children").getError());
        assertEquals(List.of("Kim", "Robin"), firstNames(deriveLikeTheController(view, added)));
        var copied = participantView().data().putLiteral(choice("children"), "changed");
        var copiedRows = rows(copied);
        copiedRows.add(copiedRows.getFirst());
        assertErrors(participantErrors(view, copied), "children");

        participantEvent(view, added.putLiteral(choice("children"), "changed"));
        var changes = frame(staffView().layout(), "children").getHistory().getFirst().changes();
        assertEquals(1, changes.size());
        assertEquals("Datensatz 3 hinzugefügt", changes.getFirst().label());
        assertNull(changes.getFirst().before());
        assertEquals("Vorname: Sam", changes.getFirst().after());
        var fields = DataReviewState.from(task.getNodeData()).fields();
        assertEquals(DataReviewState.Action.NotRated, fields.stream()
                .filter(field -> field.label().equals("Kinder › Datensatz 3 › Vorname"))
                .findFirst().orElseThrow().rating(), "Staff rate the fields of a new row");
        assertEquals(DataReviewState.Action.Correct, fields.stream()
                .filter(field -> field.label().equals("Kinder › Datensatz 1 › Vorname"))
                .findFirst().orElseThrow().rating());
    }

    @Test
    void theOrderOfRowsOnlyChangesWithATrace() throws Exception {
        useChildren();
        var update = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
        putInRow(update, 0, choice("firstName"), "correct");
        putInRow(update, 1, choice("firstName"), "correct");
        Collections.reverse(rows(update));
        assertEquals(List.of("Kim", "Robin"), firstNames(deriveStaffInputs(staffView(), update)));

        var result = staffEvent(EVENT_ACCEPT, update.putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Nach Alter sortiert"));

        assertEquals(List.of(Map.of("firstName", "Robin"), Map.of("firstName", "Kim")), result.getProcessData().get("children"));
        var entry = DataReviewState.from(task.getNodeData()).history().stream()
                .filter(candidate -> candidate.elementId().equals("children"))
                .findFirst().orElseThrow();
        assertEquals(1, entry.changes().size());
    }

    @Test
    void ratesEachFieldOfListsInsideRows() throws Exception {
        usePets();

        // Every level needs its own ratings, and the errors appear in the row where the choice is missing.
        var incomplete = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
        rateRows(incomplete, "correct");
        var errors = assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, incomplete).getDetails()).getElementStates();
        assertTrue(errors.get("children").getSubStates().getLast().getStates().isEmpty(), "Kim has no pets to rate");
        var petErrors = errors.get("children").getSubStates().getFirst().getStates().get("pets").getSubStates();
        assertEquals(2, petErrors.size());
        petErrors.forEach(row -> assertEquals(Set.of(choice("petName")), row.getStates().keySet()));

        // Staff correct Bello and request a correction of Mia. A change without a choice has no effect.
        var update = staffView().data();
        var pets = pets(update, 0);
        pets.get(0).getValues().putLiteral("petName", "Balu").putLiteral(choice("petName"), "corrected").putLiteral(note("petName"), "Laut Pass");
        pets.get(1).getValues().putLiteral("petName", "Verworfen").putLiteral(choice("petName"), "correction_needed").putLiteral(note("petName"), "Bitte prüfen");
        staffEvent(EVENT_CONFIRM_REMAINING, update);
        staffEvent(EVENT_REQUEST_CORRECTION, draft());
        assertEquals(List.of("Kinder › Datensatz 1 › Haustiere › Datensatz 2 › Name"), DataReviewState.from(task.getNodeData()).fields().stream()
                .filter(field -> field.rating() == DataReviewState.Action.CorrectionNeeded).map(DataReviewState.Field::label).toList());

        // The participant can only change the requested pet and no list.
        var view = participantView();
        var input = view.data();
        var answers = pets(input, 0);
        answers.get(0).getValues().putLiteral("petName", "Manipuliert").putLiteral(choice("petName"), "kept");
        answers.get(1).getValues().putLiteral("petName", "Mila").putLiteral(choice("petName"), "changed");
        answers.add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral("petName", "Neu")));
        var derived = deriveLikeTheController(view, input).getElementStates().get("children").getSubStates().getFirst().getStates().get("pets");
        assertTrue(derived.isRowsFixed());
        assertEquals(2, derived.getSubStates().size());
        assertTrue(derived.getSubStates().get(0).getStates().get("petName").getDisabled());
        assertFalse(derived.getSubStates().get(1).getStates().get("petName").getDisabled());
        assertEquals("Bitte prüfen", assertInstanceOf(ReviewFrameLayoutElement.class,
                derived.getSubStates().get(1).getStates().get(choice("petName")).getOverride()).getRequest());
        participantEvent(view, input);

        var accept = staffView().data();
        assertEquals("correct", pets(accept, 0).get(0).getValues().getLiteral(choice("petName")));
        assertNull(pets(accept, 0).get(1).getValues().getLiteral(choice("petName")));
        pets(accept, 0).get(1).getValues().putLiteral(choice("petName"), "correct");
        var result = staffEvent(EVENT_ACCEPT, accept);
        assertEquals(Map.of("firstName", "Robin", "pets", List.of(Map.of("petName", "Balu", "chip", 21), Map.of("petName", "Mila", "chip", 22))),
                ((List<?>) result.getProcessData().get("children")).getFirst());
    }

    @Test
    void rowsOfAListInsideARowOnlyChangeWithTheChoiceForThatList() throws Exception {
        usePets();
        var removed = staffView().data();
        pets(removed, 0).removeFirst();
        var children = deriveStaffInputs(staffView(), removed).getElementStates().get("children").getSubStates();
        assertEquals(2, children.getFirst().getStates().get("pets").getSubStates().size());

        // Confirming the remaining fields also confirms the restored row.
        staffEvent(EVENT_CONFIRM_REMAINING, removed);
        assertEquals("correct", pets(draft(), 0).getFirst().getValues().getLiteral(choice("petName")));

        var repeated = draft();
        rows(repeated).getFirst().getValues().putLiteral(choice("pets"), "corrected").putLiteral(note("pets"), "Doppelt");
        var repeatedPets = pets(repeated, 0);
        repeatedPets.add(repeatedPets.getFirst());
        var errors = assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, repeated).getDetails()).getElementStates();
        assertTrue(errors.get("children").getSubStates().getFirst().getStates().get("pets").getError().contains("nicht zugeordnet"));

        var update = draft();
        rows(update).getFirst().getValues().putLiteral(choice("pets"), "corrected").putLiteral(note("pets"), "Abgemeldet");
        pets(update, 0).removeFirst();
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(Map.of("firstName", "Robin", "pets", List.of(Map.of("petName", "Mia", "chip", 22))),
                ((List<?>) task.getProcessData().get("children")).getFirst());
        var entry = DataReviewState.from(task.getNodeData()).history().stream()
                .filter(candidate -> candidate.action() == DataReviewState.Action.Corrected).findFirst().orElseThrow();
        assertEquals("Kinder › Datensatz 1 › Haustiere", entry.label());
        assertEquals(entry.elementId(), entry.changes().getFirst().elementId());
    }

    @Test
    void restoredRowsKeepTheRatingsOfTheLastHandOver() throws Exception {
        usePets();
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        staffEvent(EVENT_CONFIRM_REMAINING, staffView().data());
        var correction = draft();
        pets(correction, 0).getFirst().getValues().putLiteral("petName", "Bella")
                .putLiteral(choice("petName"), "corrected").putLiteral(note("petName"), "Laut Impfpass");
        staffEvent(EVENT_REQUEST_CORRECTION, correction);
        var answer = participantView();
        pets(answer.data(), 0).getFirst().getValues().putLiteral(choice("petName"), "agreed");
        participantEvent(answer, answer.data());

        // Staff remove the agreed value with its row or with the row around it, and then rate the list differently.
        var staff = staffView();
        var withoutChild = staff.data().clone().putLiteral(choice("children"), "corrected");
        rows(withoutChild).removeFirst();
        withoutChild.putLiteral(choice("children"), "correct");
        var withoutPet = staffView().data();
        rows(withoutPet).getFirst().getValues().putLiteral(choice("pets"), "corrected");
        pets(withoutPet, 0).removeFirst();
        rows(withoutPet).getFirst().getValues().putLiteral(choice("pets"), "correct");
        for (var update : List.of(withoutChild, withoutPet)) {
            var derived = deriveStaffInputs(staff, update.clone());
            var child = DataReviewForm.rows(derived.getEffectiveValues().get("children")).getFirst();
            var restored = DataReviewForm.rows(child.getValues().get("pets")).getFirst().getValues();
            assertEquals("Bella", restored.get("petName"));
            assertEquals("correct", restored.get(choice("petName")));
            var frame = assertInstanceOf(ReviewFrameLayoutElement.class, derived.getElementStates().get("children").getSubStates().getFirst().getStates()
                    .get("pets").getSubStates().getFirst().getStates().get(choice("petName")).getOverride());
            assertEquals("Geeint", frame.getOptions().getFirst().label());
        }

        var result = staffEvent(EVENT_ACCEPT, withoutChild);
        assertEquals(Map.of("firstName", "Robin", "pets", List.of(Map.of("petName", "Bella", "chip", 21), Map.of("petName", "Mia", "chip", 22))),
                ((List<?>) result.getProcessData().get("children")).getFirst());
        assertEquals("agreed", DataReviewState.from(task.getNodeData()).history().getLast().action().key(), "Restoring a row is no new rating");
    }

    @Test
    void ratesTheRowsThatADefaultSuppliesInsideARow() throws Exception {
        usePets();
        ((ReplicatingContainerLayoutElement) element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).getChildren().getLast())
                .setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeStaticValue(List.of(Map.of("petName", "Rex")))));
        staffEvent(EVENT_CONFIRM_REMAINING, staffView().data());

        var update = draft();
        var rex = pets(update, 1).getFirst().getValues();
        assertEquals("correct", rex.getLiteral(choice("petName")));
        rex.putLiteral("petName", "Max").putLiteral(choice("petName"), "corrected").putLiteral(note("petName"), "Umbenannt");
        staffEvent(EVENT_ACCEPT, update);

        assertEquals(Map.of("firstName", "Kim", "pets", List.of(Map.of("petName", "Max"))), ((List<?>) task.getProcessData().get("children")).getLast());
        assertEquals("Rex", DataReviewState.from(task.getNodeData()).history().stream()
                .filter(entry -> entry.action() == DataReviewState.Action.Corrected).findFirst().orElseThrow().changes().getFirst().oldValue());
    }

    @Test
    void unreviewedDataStaysWithItsRowOverSeveralRounds() throws Exception {
        usePets();
        var unreviewedFile = UUID.randomUUID();
        task.getProcessData().put("children", List.of(
                Map.of("firstName", "Kim", "ref", 1, "scan", List.of(file(unreviewedFile, "kim.pdf"))),
                Map.of("firstName", "Robin", "ref", 2, "id", "own-id",
                        "pets", List.of(Map.of("petName", "Bello", "chip", 21), Map.of("petName", "Mia", "chip", 22))),
                Map.of("firstName", "Alex", "ref", 3)));

        // Staff remove Kim.
        var update = staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")
                .putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Doppelt");
        rows(update).removeFirst();
        rateRows(update, "correct");
        ratePets(update, 0, "correct");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        // The participant adds Sam, moves Alex before Robin and removes the first pet of Robin.
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        var view = participantView();
        var input = view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Stimmt so")
                .putLiteral(choice("children"), "changed");
        rateRows(input, "kept");
        ratePets(input, 0, "kept");
        var robin = rows(input).getFirst().getValues().putLiteral(choice("pets"), "changed");
        robin.putLiteral("pets", ReplicatingContainerLayoutElement._formatValue(robin.getLiteral("pets")).subList(1, 2));
        rows(input).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral("firstName", "Sam")));
        Collections.reverse(rows(input));
        participantEvent(view, input);

        var accept = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
        rateRows(accept, "correct");
        staffEvent(EVENT_ACCEPT, accept);

        var children = ((List<?>) task.getProcessData().get("children")).stream().map(Map.class::cast).toList();
        assertEquals(List.of("Sam", "Alex", "Robin"), children.stream().map(row -> row.get("firstName")).toList());
        assertEquals(Arrays.asList(null, 3, 2), children.stream().map(row -> row.get("ref")).toList());
        assertEquals("own-id", children.getLast().get("id"));
        assertEquals(List.of(Map.of("petName", "Mia", "chip", 22)), children.getLast().get("pets"));
        verify(attachmentService).replace(17L, List.of(unreviewedFile));
    }

    @Test
    void newFilesOfBothSidesJoinTheAttachmentGroupOfTheirRow() throws Exception {
        useChildren();
        var scans = upload("scans");
        scans.setIsMultifile(true);
        scans.setSubmittedFileName("scan");
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setChildren(List.of(scans));
        var groups = new HashMap<UUID, String>(Map.of(UUID.randomUUID(), "form-row", UUID.randomUUID(), "form-row"));
        task.getProcessData().put("children", List.of(Map.of("scans", groups.keySet().stream().map(key -> file(key, "a.pdf")).toList())));
        when(attachmentService.findGroups(eq(17L), any())).thenReturn(groups);
        when(attachmentService.create(any())).thenAnswer(call -> {
            ProcessInstanceAttachmentEntity attachment = call.getArgument(0);
            attachment.setKey(UUID.randomUUID());
            groups.put(attachment.getKey(), attachment.getGroup());
            return attachment;
        });
        var sets = mock(ProcessInstanceAttachmentSetService.class);
        when(sets.create(any())).thenReturn(new ProcessInstanceAttachmentSetEntity().setId(1));
        var uploads = new FileUploadMultipartInputService(attachmentService, sets, null);
        var files = new MultipartFile[]{new MockMultipartFile("files", "neu.pdf", "application/pdf", new byte[]{1})};
        var newFile = Map.of("name", "neu.pdf", "uri", "blob:neu", "size", 1);
        assertTrue(node.retiresReplacedFiles());

        // Staff replace the second file.
        var update = staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")
                .putLiteral(choice("children"), "correct");
        putInRow(update, 0, choice("scans"), "corrected");
        putInRow(update, 0, note("scans"), "Falsche Datei");
        putInRow(update, 0, "scans", List.of(((List<?>) rows(update).getFirst().getValues().getLiteral("scans")).getFirst(), newFile));
        var options = new ElementDerivationOptions();
        node.prepareStaffTaskViewDerivation(staffContext(), update, options);
        update = uploads.normalizeInputs((BaseElement) staffView().layout(), update, deriveStaffInputs(staffView(), update).getElementStates(),
                files, List.of("blob:neu"), 17L, 5L, "staff-1", options.getTrustedAuthoredValues()).inputs();
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        // The participant replaces both files.
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        var view = participantView();
        var input = view.data();
        putInRow(input, 0, choice("scans"), "changed");
        putInRow(input, 0, "scans", List.of(newFile));
        uploads.normalizeInputs(view.layout(), input, deriveLikeTheController(view, input).getElementStates(),
                files, List.of("blob:neu"), 17L, 5L, null, trustedData());

        assertEquals(List.of("form-row", "form-row", "form-row", "form-row"), List.copyOf(groups.values()));
    }

    @Test
    void theParticipantSeesTheDataThatTheNameOfTheStoredFileSelects() throws Exception {
        when(attachmentService.create(any())).thenAnswer(call -> ((ProcessInstanceAttachmentEntity) call.getArgument(0)).setKey(UUID.randomUUID()));
        var sets = mock(ProcessInstanceAttachmentSetService.class);
        when(sets.create(any())).thenReturn(new ProcessInstanceAttachmentSetEntity().setId(1));
        var uploads = new FileUploadMultipartInputService(attachmentService, sets, null);
        // The original name keeps its space before and after storing the file.
        for (var rule : List.of("name === 'Nachweis.pdf'", "originalFileName === ' scan.pdf'")) {
            var proof = upload("proof");
            proof.setSubmittedFileName("Nachweis.pdf");
            configuration.dataDefinition = group("data", proof, dynamic("person",
                    "[{...element.children[0], id: 'file', label: 'Aktenzeichen', destinationKey: ctx.effectiveValues.proof?.[0]?." + rule + " ? 'newFile' : 'oldFile'}]",
                    text("placeholder", "Platzhalter", null)));
            useFiles();
            staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("proof"), "correction_needed").putLiteral(note("proof"), "Bitte hochladen")
                    .putLiteral(choice("person"), "correction_needed").putLiteral(note("person"), "Bitte prüfen"));
            var view = participantView();
            var input = view.data().putLiteral("proof", List.of(Map.of("name", " scan.pdf", "originalFileName", " scan.pdf", "uri", "blob:scan", "size", 1)))
                    .putLiteral(choice("proof"), "changed");
            // The form derives the inputs after each edit, so the participant answers for the data that they submit.
            assertEquals("B-2", deriveLikeTheController(view, input).getEffectiveValues().get("file"));
            input.putLiteral(choice("person"), "kept").putLiteral(note("person"), "Stimmt so");
            assertNull(participantErrors(view, input));

            var stored = uploads.normalizeInputs(view.layout(), input, deriveLikeTheController(view, input).getElementStates(),
                    new MultipartFile[]{new MockMultipartFile("files", " scan.pdf", "application/pdf", new byte[]{1})}, List.of("blob:scan"),
                    17L, 5L, null, trustedData()).inputs();
            participantEvent(view, stored);
            assertEquals("B-2", staffView().data().getLiteral("file"));
        }
    }

    @Test
    void removedRowsLeaveListsThatOnlyTheirFieldsAddress() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        rows.setChildren(List.of(text("firstName", "Vorname", "people.children[*].firstName")));
        task.getProcessData().remove("children");
        var earlierData = new HashMap<>(task.getProcessData());
        var children = List.of(Map.of("firstName", "Kim", "ref", 1), Map.of("firstName", "Robin", "ref", 2));
        earlierData.put("people", Map.of("children", children, "count", 2));

        for (var kept : List.of(List.of(0), List.of(1), List.of(1, 0), List.<Integer>of())) {
            task.setProcessData(new HashMap<>(earlierData)).setNodeData(Map.of());
            var update = staffView().data().putLiteral(choice("name"), "correct")
                    .putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Nicht im Haushalt");
            var keptRows = kept.stream().map(rows(update)::get).toList();
            // The form sends no value for a list without rows.
            update.putLiteral("children", keptRows.isEmpty() ? null : keptRows);
            keptRows.forEach(row -> row.getValues().putLiteral(choice("firstName"), "correct"));
            staffEvent(EVENT_ACCEPT, update);

            assertEquals(Map.of("children", kept.stream().map(children::get).toList(), "count", 2), task.getProcessData().get("people"));
        }
    }

    @Test
    void removedRowsLeaveListsThatOnlyDynamicFieldsAddress() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        rows.setChildren(List.of(text("name", "Name", "people[*].name"),
                // Only adults have a job, so the structure of the remaining row can lack the data key.
                dynamic("details", "ctx.effectiveValues.name === 'Robin' ? element.children : [...element.children, {...element.children[0], id: 'title', destinationKey: 'jobs[*].title'}]",
                        text("hobby", "Hobby", "hobbies[*].name"))));
        configuration.dataDefinition = group("data", rows);
        var people = List.of(Map.of("name", "Kim", "ref", 1), Map.of("name", "Robin", "ref", 2), Map.of("name", "Ada", "ref", 3));
        var jobs = List.of(Map.of("title", "Bäckerei", "ref", 1), Map.of("title", "Schule", "ref", 2), Map.of("title", "Amt", "ref", 3));
        var hobbies = List.of(Map.of("name", "Schach", "ref", 1), Map.of("name", "Tennis", "ref", 2), Map.of("name", "Chor", "ref", 3));

        for (var kept : List.of(List.of(1, 2), List.of(1), List.of(2, 0), List.<Integer>of())) {
            task.setProcessData(new HashMap<>(Map.of("people", people, "jobs", jobs, "hobbies", hobbies))).setNodeData(Map.of());
            var update = staffView().data().putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Nicht im Haushalt");
            var keptRows = kept.stream().map(rows(update)::get).toList();
            update.putLiteral("children", keptRows.isEmpty() ? null : keptRows);
            keptRows.forEach(row -> List.of("name", "details").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
            staffEvent(EVENT_ACCEPT, update);

            assertEquals(Map.of("people", kept.stream().map(people::get).toList(), "jobs", kept.stream().map(jobs::get).toList(),
                    "hobbies", kept.stream().map(hobbies::get).toList()), task.getProcessData());
        }
    }

    @Test
    void anUnchangedReviewKeepsAnArrayThatIsShorterThanTheListAroundIt() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        rows.setChildren(List.of(text("name", "Name", "people[*].name"), text("street", "Straße", "addresses[*].street")));
        configuration.dataDefinition = group("data", rows);
        var addresses = new ReplicatingContainerLayoutElement();
        addresses.setId("addresses");
        addresses.setLabel("Anschriften");
        addresses.setDestinationKey("addresses");
        addresses.setChildren(List.of(text("internalStreet", "Straße", "street")));
        configuration.internalInformation = group("internal", addresses);
        task.setProcessData(new HashMap<>(Map.of(
                "people", List.of(Map.of("name", "Kim"), Map.of("name", "Robin")),
                "addresses", List.of(Map.of("street", "Weg 1", "ref", 1)))));

        var earlierData = new HashMap<>(task.getProcessData());
        var internalInformation = configuration.internalInformation;
        for (var internal : new GroupLayoutElement[]{null, internalInformation}) {
            configuration.internalInformation = internal;
            task.setProcessData(new HashMap<>(earlierData)).setNodeData(new HashMap<>());
            var data = staffView().data().putLiteral(choice("children"), "correct");
            rows(data).forEach(row -> List.of("name", "street").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
            staffEvent(EVENT_ACCEPT, data);
            assertEquals(earlierData, task.getProcessData());
        }

        // A value extends the array.
        task.setProcessData(new HashMap<>(earlierData)).setNodeData(new HashMap<>());
        var update = staffView().data().putLiteral(choice("children"), "correct");
        rows(update).forEach(row -> List.of("name", "street").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
        putInRow(update, 1, "street", "Weg 2");
        putInRow(update, 1, choice("street"), "corrected");
        putInRow(update, 1, note("street"), "Laut Register");
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of(Map.of("street", "Weg 1", "ref", 1), Map.of("street", "Weg 2")), task.getProcessData().get("addresses"));
    }

    @Test
    void aListOfAShorterArrayKeepsTheFurtherRowsOfAnotherOne() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        rows.setChildren(List.of(text("name", "Name", "people[*].name"), text("street", "Straße", "addresses[*].street")));
        var addresses = new ReplicatingContainerLayoutElement();
        addresses.setId("addresses");
        addresses.setLabel("Anschriften");
        addresses.setDestinationKey("addresses");
        addresses.setChildren(List.of(text("reviewedStreet", "Straße", "street")));
        configuration.dataDefinition = group("data", addresses);
        configuration.internalInformation = group("internal", rows);
        var kim = Map.of("name", "Kim", "ref", 1);
        var robin = Map.of("name", "Robin", "ref", 2);
        var earlierData = Map.<String, Object>of("people", List.of(kim, robin), "addresses", List.of(Map.of("street", "Weg 1", "ref", 1)));

        task.setProcessData(new HashMap<>(earlierData));
        var update = staffView().data().putLiteral(choice("addresses"), "correct");
        assertEquals(List.of("Kim", "Robin"), rows(update).stream().map(row -> row.getValues().getLiteral("name")).toList());
        addressRows(update).getFirst().getValues().putLiteral(choice("reviewedStreet"), "correct");
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(earlierData, task.getProcessData());

        // An edit of a further row is saved in its place.
        task.setNodeData(new HashMap<>());
        update = staffView().data().putLiteral(choice("addresses"), "correct");
        addressRows(update).getFirst().getValues().putLiteral(choice("reviewedStreet"), "correct");
        putInRow(update, 1, "name", "Robina");
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of(kim, Map.of("name", "Robina", "ref", 2)), task.getProcessData().get("people"));
        assertEquals(earlierData.get("addresses"), task.getProcessData().get("addresses"));

        // Removing the address keeps the people, whom nobody removed.
        task.setProcessData(new HashMap<>(earlierData)).setNodeData(new HashMap<>());
        staffEvent(EVENT_ACCEPT, staffView().data().putLiteral("addresses", null).putLiteral(choice("addresses"), "corrected").putLiteral(note("addresses"), "Falsch"));
        assertEquals(Map.of("people", List.of(kim, robin), "addresses", List.of()), task.getProcessData());

        // A new address does not leave a gap in the other array.
        task.setProcessData(new HashMap<>(earlierData)).setNodeData(new HashMap<>());
        update = staffView().data().putLiteral(choice("addresses"), "corrected").putLiteral(note("addresses"), "Fehlte");
        var streets = addressRows(update);
        streets.getFirst().getValues().putLiteral(choice("reviewedStreet"), "correct");
        streets.add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral("reviewedStreet", "Weg 2").putLiteral(choice("reviewedStreet"), "correct")));
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of(Map.of("street", "Weg 1", "ref", 1), Map.of("street", "Weg 2")), task.getProcessData().get("addresses"));
        assertEquals(List.of(kim, robin), task.getProcessData().get("people"));

        // New rows of both lists belong together.
        task.setProcessData(new HashMap<>(earlierData)).setNodeData(new HashMap<>());
        rows(update).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000002").setValues(new AuthoredElementValues().putLiteral("name", "Tom")));
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of(kim, robin, Map.of("name", "Tom")), task.getProcessData().get("people"));

        // A new address in front of the others would belong to Kim, who had the first one.
        configuration.internalInformation = null;
        configuration.dataDefinition = group("data", addresses, rows);
        for (var streetOfRobin : Arrays.asList(null, "Weg 3")) {
            task.setProcessData(new HashMap<>(earlierData)).setNodeData(new HashMap<>());
            update = staffView().data().putLiteral(choice("children"), "correct").putLiteral(choice("addresses"), "corrected").putLiteral(note("addresses"), "Fehlte");
            rows(update).forEach(row -> List.of("name", "street").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
            if (streetOfRobin != null) {
                rows(update).getLast().getValues().putLiteral("street", streetOfRobin).putLiteral(choice("street"), "corrected").putLiteral(note("street"), "Laut Akte");
            }
            streets = addressRows(update);
            streets.getFirst().getValues().putLiteral(choice("reviewedStreet"), "correct");
            streets.addFirst(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                    .setValues(new AuthoredElementValues().putLiteral("reviewedStreet", "Weg 2").putLiteral(choice("reviewedStreet"), "correct")));
            assertUnsafe(update, "Anschriften", "Kinder");
            assertEquals(earlierData, task.getProcessData());
        }
    }

    /** Functions in a review read changed rows by position, so they can combine the data of two rows. */
    @Test
    void aComputedInternalListDoesNotStoreDataOfMovedRows() throws Exception {
        useChildren();
        var kim = Map.of("firstName", "Kim", "age", 7);
        var robin = Map.of("firstName", "Robin", "age", 9);
        var details = new ReplicatingContainerLayoutElement();
        details.setId("details");
        details.setLabel("Alter");
        details.setDestinationKey("children");
        details.setDisabled(true);
        details.setChildren(List.of(text("detailName", "Vorname", "firstName"), text("age", "Alter")));
        details.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of(
                "$.children.map(child => ({detailName: child.firstName, age: String(child.age)}))")));
        configuration.internalInformation = group("internal", details);
        for (var positions : List.of(List.of(0, 1), List.of(1), List.of(1, 0), List.of(0))) {
            task.setNodeData(new HashMap<>()).getProcessData().put("children", List.of(kim, robin));
            var update = othersCorrect(staffView().data().putLiteral(choice("children"), positions.equals(List.of(0, 1)) ? "correct" : "corrected").putLiteral(note("children"), "Laut Akte"));
            var shown = rows(update);
            update.putLiteral("children", positions.stream().map(shown::get).toList());
            rows(update).forEach(row -> row.getValues().putLiteral(choice("firstName"), "correct"));
            staffEvent(EVENT_ACCEPT, update);
            assertEquals(positions.stream().map(position -> List.of("Kim 7", "Robin 9").get(position)).toList(),
                    ((List<?>) task.getProcessData().get("children")).stream().map(row -> ((Map<?, ?>) row).get("firstName") + " " + ((Map<?, ?>) row).get("age")).toList(), positions.toString());
        }
    }

    @Test
    void aRowThatOnlyTheListOfALongerArrayAddsIsSaved() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        rows.setChildren(List.of(text("name", "Name", "people[*].name"), text("street", "Straße", "addresses[*].street")));
        var addresses = new ReplicatingContainerLayoutElement();
        addresses.setId("addresses");
        addresses.setLabel("Anschriften");
        addresses.setDestinationKey("addresses");
        addresses.setChildren(List.of(text("reviewedStreet", "Straße", "street")));
        var kim = Map.of("name", "Kim", "ref", 1);
        var robin = Map.of("name", "Robin", "ref", 2);
        var address = Map.of("street", "Weg 1", "ref", 1);

        for (var isInternal : List.of(true, false)) {
            configuration.dataDefinition = isInternal ? group("data", addresses) : group("data", addresses, rows);
            configuration.internalInformation = isInternal ? group("internal", rows) : null;
            for (var streetOfTom : Arrays.asList(null, "Weg 3")) {
                task.setProcessData(new HashMap<>(Map.of("people", List.of(kim, robin), "addresses", List.of(address)))).setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>());
                var update = staffView().data().putLiteral(choice("addresses"), "correct")
                        .putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Fehlte");
                addressRows(update).getFirst().getValues().putLiteral(choice("reviewedStreet"), "correct");
                rows(update).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                        .setValues(new AuthoredElementValues().putLiteral("name", "Tom").putLiteral("street", streetOfTom)));
                rows(update).forEach(row -> List.of("name", "street").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
                staffSave(update);
                assertEquals(List.of("Kim", "Robin", "Tom"), rows(staffView().data()).stream().map(row -> row.getValues().getLiteral("name")).toList());
                if (isInternal && streetOfTom != null) {
                    // The review would not show the new address.
                    assertUnsafe(update, "Anschriften", "Interne Zusatzinformationen › Kinder");
                    continue;
                }
                staffEvent(EVENT_ACCEPT, update);

                assertEquals(List.of(kim, robin, Map.of("name", "Tom")), task.getProcessData().get("people"));
                // The position tells to whom an address belongs, so Robin has an empty one.
                assertEquals(streetOfTom == null ? List.of(address) : List.of(address, new HashMap<>(), Map.of("street", streetOfTom)),
                        withoutEmptyValues(task.getProcessData().get("addresses")));
            }
        }
    }

    @Test
    void editsOfTheSameDataThatContradictEachOtherAreRejectedWithTheirFields() throws Exception {
        useChildren();
        var others = new ReplicatingContainerLayoutElement();
        others.setId("others");
        others.setLabel("Haushalt");
        others.setDestinationKey("children");
        others.setChildren(List.of(text("otherName", "Rufname", "firstName")));
        configuration.dataDefinition.addChild(others);
        var children = List.of(Map.of("firstName", "Kim", "ref", 1), Map.of("firstName", "Robin", "ref", 2));
        task.getProcessData().put("children", children);
        var update = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct").putLiteral(choice("others"), "correct");
        rows(update).forEach(row -> row.getValues().putLiteral(choice("firstName"), "correct"));
        var otherRows = ReplicatingContainerLayoutElement._formatValue(update.getLiteral("others"));
        otherRows.forEach(row -> row.getValues().putLiteral(choice("otherName"), "correct"));
        update.putLiteral("others", otherRows);

        // Somebody removes Kim from one list only.
        var removal = update.clone().putLiteral("others", otherRows.subList(1, 2)).putLiteral(choice("others"), "corrected").putLiteral(note("others"), "Ausgezogen");
        staffEvent(EVENT_ACCEPT, removal.clone());
        assertEquals(children.subList(1, 2), task.getProcessData().get("children"));

        // Somebody corrects the name in one of the two lists.
        correct(rows(update).getFirst().getValues(), "firstName", "Kimberly");
        for (var isRemoved : List.of(false, true)) {
            task.setNodeData(new HashMap<>()).getProcessData().put("children", children);
            if (isRemoved) {
                assertUnsafe(removal.clone().putLiteral("children", rows(update)), "Kinder › Vorname", "Haushalt");
            } else {
                staffEvent(EVENT_ACCEPT, update.clone());
                assertEquals(List.of(Map.of("firstName", "Kimberly", "ref", 1), children.getLast()), task.getProcessData().get("children"));
            }
        }

        // The two lists have different corrections.
        correct(otherRows.getFirst().getValues(), "otherName", "Kimmy");
        assertUnsafe(update.clone().putLiteral("others", otherRows), "Kinder › Vorname", "Haushalt › Rufname");
        assertEquals(children, task.getProcessData().get("children"));

        // The same correction in both lists is saved.
        correct(otherRows.getFirst().getValues(), "otherName", "Kimberly");
        staffEvent(EVENT_ACCEPT, update.putLiteral("others", otherRows));
        assertEquals(List.of(Map.of("firstName", "Kimberly", "ref", 1), children.getLast()), task.getProcessData().get("children"));
    }

    /** A table shows the names of the children, and a list or another table shows their names and ages. */
    @Test
    void aTableAndAnotherFieldForItsRecordsNeverLoseAnEdit() throws Exception {
        // The edits in the table and in the other field, which can be parts of the same one.
        var allEdits = List.of(
                List.of("none", "none"), List.of("rename", "none"), List.of("none", "rename"), List.of("none", "age"), List.of("rename", "age"), List.of("rename", "rename"),
                List.of("add", "none"), List.of("none", "add with age"), List.of("add", "add with age"), List.of("remove", "none"), List.of("none", "remove"), List.of("remove", "remove"),
                List.of("remove", "last age"), List.of("move", "none"), List.of("none", "move"), List.of("move", "move"));
        for (var isOtherTable : List.of(false, true)) {
            for (var isTableFirst : List.of(true, false)) {
                for (var isFirstInternal : List.of(true, false)) {
                    for (var edits : allEdits) {
                        useTableAndOtherField(isOtherTable, isTableFirst, isFirstInternal);
                        var update = staffView().data();
                        var tableEdit = edits.getFirst();
                        var otherEdit = edits.getLast();
                        editRecords(update, "table", false, tableEdit);
                        editRecords(update, "children", !isOtherTable, otherEdit);
                        var message = "other table: %s, table first: %s, internal: %s, edits: %s".formatted(isOtherTable, isTableFirst, isFirstInternal, edits);
                        var isTableEditInOther = "none".equals(tableEdit) || otherEdit.startsWith(tableEdit);
                        // The table does not show the age, so the internal information may change it.
                        var internalEdit = isTableFirst ? tableEdit : otherEdit;
                        var reviewedEdit = isTableFirst ? otherEdit : tableEdit;
                        var isSaved = !isFirstInternal || List.of("none", "age", "last age").contains(internalEdit)
                                || !"none".equals(reviewedEdit) && (internalEdit.startsWith(reviewedEdit) || reviewedEdit.startsWith(internalEdit));
                        if (isSaved) {
                            var expected = new AuthoredElementValues().putLiteral("children", task.getProcessData().get("children"));
                            (isTableEditInOther ? List.of(otherEdit) : edits).forEach(edit -> editRecords(expected, "children", false, edit));
                            staffEvent(EVENT_ACCEPT, update);
                            assertEquals(json(Map.of("children", expected.getLiteral("children"))), json(task.getProcessData()), message);
                        } else {
                            var data = Map.copyOf(task.getProcessData());
                            assertUnsafe(update, isTableFirst ? "Interne Zusatzinformationen › Tabelle" : "Tabelle");
                            assertEquals(data, task.getProcessData(), message);
                        }
                    }
                }
            }
        }
    }

    private void useTableAndOtherField(boolean isOtherTable, boolean isTableFirst, boolean isFirstInternal) {
        useChildren();
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        var age = new NumberInputElement();
        age.setId("age");
        age.setLabel("Alter");
        age.setDestinationKey("age");
        list.setChildren(List.of(text("firstName", "Vorname"), age));
        var otherTable = table("children", "firstName");
        otherTable.setLabel("Kinder");
        otherTable.setFields(List.of(otherTable.getFields().getFirst(), new TableInputElementColumn().setKey("age").setLabel("Alter").setDatatype(TableColumnDataType.Number)));
        var table = table("table", "firstName");
        table.setLabel("Tabelle");
        table.setDestinationKey("children");
        BaseFormElement other = isOtherTable ? otherTable : list;
        var first = isTableFirst ? table : other;
        var second = isTableFirst ? other : table;
        configuration.internalInformation = isFirstInternal ? group("internal", first) : null;
        configuration.dataDefinition = isFirstInternal ? group("data", second) : group("data", first, second);
        // The form does not show the reference.
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(Map.of("children", List.of(
                Map.of("firstName", "Kim", "age", 7, "ref", "Akte 1"), Map.of("firstName", "Robin", "age", 8, "ref", "Akte 2"), Map.of("firstName", "Ada", "age", 9, "ref", "Akte 3")))));
    }

    private interface CellEdit<T> {
        void set(T row, String key, Object value);
    }

    /** Edits a list or the rows of a table, and rates them. */
    private static void editRecords(AuthoredElementValues data, String id, boolean isList, String edit) {
        if (isList) {
            var rows = rows(data);
            var added = new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001").setValues(new AuthoredElementValues());
            Stream.concat(rows.stream(), Stream.of(added)).forEach(row -> row.getValues().putLiteral(choice("firstName"), "correct").putLiteral(choice("age"), "correct"));
            editRecords(rows, added, edit, (row, key, value) -> row.getValues().putLiteral(key, value).putLiteral(choice(key), "corrected").putLiteral(note(key), "Laut Register"));
        } else {
            var rows = ((List<?>) data.getLiteral(id)).stream().map(row -> new HashMap<>((Map<String, Object>) row)).collect(Collectors.toCollection(ArrayList::new));
            editRecords(rows, new HashMap<>(), edit, Map::put);
            data.putLiteral(id, rows);
        }
        // The values in the rows of a list have their own ratings.
        var isUnchanged = List.of("none", isList ? "rename" : "", isList ? "age" : "", isList ? "last age" : "").contains(edit);
        data.putLiteral(choice(id), isUnchanged ? "correct" : "corrected").putLiteral(note(id), "Laut Register");
    }

    private static <T> void editRecords(List<T> rows, T added, String edit, CellEdit<? super T> cell) {
        switch (edit) {
            case "rename" -> cell.set(rows.getFirst(), "firstName", "Kimberly");
            case "age" -> cell.set(rows.getFirst(), "age", 70);
            case "last age" -> cell.set(rows.getLast(), "age", 90);
            case "add", "add with age" -> {
                cell.set(added, "firstName", "Tom");
                if (edit.endsWith("age")) {
                    cell.set(added, "age", 5);
                }
                rows.add(added);
            }
            case "remove" -> rows.removeFirst();
            case "move" -> Collections.rotate(rows, -1);
            default -> {
            }
        }
    }

    /** Each child has pets with a chip that the form does not show. A list writes them by their place. */
    @Test
    void aTableThatRemovesARecordDoesNotMixTheRecordsInsideTheOthers() throws Exception {
        for (var isTableFirst : List.of(true, false)) {
            usePets();
            var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
            var table = table("table", "firstName");
            table.setLabel("Tabelle");
            table.setDestinationKey("children");
            configuration.dataDefinition = isTableFirst ? group("data", table, list) : group("data", list, table);
            var children = List.of(
                    Map.of("firstName", "Kim", "pets", List.of(Map.of("petName", "Bello", "chip", 11), Map.of("petName", "Mia", "chip", 12))),
                    Map.of("firstName", "Robin", "pets", List.of(Map.of("petName", "Rex", "chip", 21))));
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(Map.of("children", children)));

            var update = staffView().data().putLiteral(choice("table"), "correct").putLiteral(choice("children"), "correct");
            rateRows(update, "correct");
            ratePets(update, 0, "correct");
            ratePets(update, 1, "correct");
            staffEvent(EVENT_ACCEPT, update.clone());
            assertEquals(json(Map.of("children", children)), json(task.getProcessData()));

            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff);
            update.putLiteral("table", ((List<?>) update.getLiteral("table")).subList(1, 2)).putLiteral(choice("table"), "corrected").putLiteral(note("table"), "Ausgezogen");
            staffEvent(EVENT_ACCEPT, update);
            assertEquals(json(Map.of("children", children.subList(1, 2))), json(task.getProcessData()));
        }
    }

    /** Nobody can edit a locked computed table, so it must neither block a review nor replace data that it does not show. */
    @Test
    void aLockedComputedTableNeverStopsAnUneditedReview() throws Exception {
        for (var isComputedFirst : List.of(true, false)) {
            var source = table("people", "firstName");
            source.setLabel("Personen");
            var children = table("children", "firstName");
            children.setLabel("Kinder");
            var computed = table("computed", "firstName");
            computed.setLabel("Berechnet");
            computed.setDestinationKey("children");
            computed.setDisabled(true);
            computed.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference("people")));
            configuration.internalInformation = null;
            configuration.dataDefinition = isComputedFirst ? group("data", source, computed, children) : group("data", source, children, computed);
            // The form does not show the reference.
            var data = Map.<String, Object>of("people", people("Kim", "Robin"), "children", List.of(Map.of("firstName", "Kim", "ref", 1), Map.of("firstName", "Robin", "ref", 2)));
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(data));

            var update = staffView().data();
            List.of("people", "children", "computed").forEach(field -> update.putLiteral(choice(field), "correct"));
            staffEvent(EVENT_ACCEPT, update);
            assertEquals(json(data), json(task.getProcessData()));
        }
    }

    /** Fields round numbers, read them from texts and write times in full, while a table keeps them as they are. */
    @Test
    void aTableAndFieldsWithAFormatOfTheirOwnCanShowTheSameValues() throws Exception {
        for (var isTableFirst : List.of(true, false)) {
            useChildren();
            var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
            var age = new NumberInputElement().setDecimalPlaces(2);
            age.setId("age");
            age.setLabel("Alter");
            age.setDestinationKey("age");
            var pickup = new TimeInputElement();
            pickup.setId("pickup");
            pickup.setLabel("Abholzeit");
            pickup.setDestinationKey("pickup");
            var admission = new DateTimeInputElement();
            admission.setId("admission");
            admission.setLabel("Aufnahme");
            admission.setDestinationKey("admission");
            list.setChildren(List.of(age, pickup, admission));
            var table = new TableInputElement().setFields(List.of(
                    new TableInputElementColumn().setKey("firstName").setLabel("Vorname").setDatatype(TableColumnDataType.String)));
            table.setId("table");
            table.setLabel("Tabelle");
            table.setDestinationKey("children");
            configuration.dataDefinition = isTableFirst ? group("data", table, list) : group("data", list, table);
            var data = Map.<String, Object>of("children", List.of(
                    Map.of("firstName", "Kim", "age", 7.456, "pickup", "10:00", "admission", "2026-01-01T10:00:00Z"), Map.of("firstName", "Robin", "age", "8"), Map.of("firstName", "Ada", "age", 9)));
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(data));

            var update = staffView().data().putLiteral(choice("table"), "correct").putLiteral(choice("children"), "correct");
            rows(update).forEach(row -> List.of("age", "pickup", "admission").forEach(field -> row.getValues().putLiteral(choice(field), "correct")));
            staffEvent(EVENT_ACCEPT, update.clone());
            assertEquals(json(data), json(task.getProcessData()));

            correct(rows(update).getFirst().getValues(), "age", 7.5);
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(data));
            staffEvent(EVENT_ACCEPT, update);
            assertEquals(json(data).toString().replace("7.456", "7.5"), json(task.getProcessData()).toString());
        }
    }

    private void assertUnsafe(AuthoredElementValues update, String... labels) {
        assertUnsafe(EVENT_ACCEPT, update, labels);
    }

    private void assertUnsafe(String event, AuthoredElementValues update, String... labels) {
        clearInvocations(attachmentService);
        var message = assertThrows(ResponseException.class, () -> staffEvent(event, update)).getMessage();
        assertTrue(message.contains("lassen sich nicht zusammen speichern"), message);
        for (var label : labels) {
            assertTrue(message.contains("„" + label + "“"), message);
        }
        verify(attachmentService, never()).replace(anyLong(), any());
        verify(attachmentService, never()).retain(anyLong(), any());
    }

    private interface ReviewEdit {
        void apply(AuthoredElementValues update);
    }

    /**
     * Accepts a review with its fields in both orders and compares the complete process data.
     *
     * @param expected the process data after the decision, or {@code null} if the edits contradict each other
     */
    private void assertAccepted(Map<String, Object> data, Map<String, Object> expected, ReviewEdit edit, BaseFormElement... fields) throws Exception {
        for (var isReversed : List.of(false, true)) {
            var ordered = new ArrayList<>(List.of(fields));
            if (isReversed) {
                Collections.reverse(ordered);
            }
            configuration.dataDefinition = group("data", ordered.toArray(BaseFormElement[]::new));
            assertAccepted(data, expected, edit, isReversed ? "reversed" : "in order");
        }
    }

    /** The result must not depend on the side that makes the edit, or on the rounds until the decision. */
    private void assertAccepted(Map<String, Object> data, Map<String, Object> expected, ReviewEdit edit, String message) throws Exception {
        startReview(data);
        var update = staffView().data();
        edit.apply(update);
        rateOthersCorrect(configuration.dataDefinition.getChildren(), update);
        if (expected == null) {
            assertUnsafe(update);
            assertEquals(json(data), json(task.getProcessData()), message);
        } else {
            staffEvent(EVENT_ACCEPT, update);
            assertEquals(json(expected), json(task.getProcessData()), message);
        }

        var definition = configuration.dataDefinition;
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        configuration.dataDefinition = group("data", Stream.concat(definition.getChildren().stream(), Stream.of(text("request", "Anfrage", null))).toArray(BaseFormElement[]::new));
        for (var isParticipant : configuration.internalInformation == null ? List.of(false, true) : List.of(false)) {
            var name = message + (isParticipant ? ", edited by the participant" : ", handed over");
            startReview(data);
            var request = staffView().data().putLiteral(choice("request"), "correction_needed").putLiteral(note("request"), "Bitte prüfen");
            if (!isParticipant) {
                edit.apply(request);
            }
            rateOthersCorrect(configuration.dataDefinition.getChildren(), request);
            if (!isParticipant && expected == null) {
                assertUnsafe(EVENT_REQUEST_CORRECTION, request);
                continue;
            }
            staffEvent(EVENT_REQUEST_CORRECTION, request);
            var view = participantView();
            var answer = view.data();
            if (isParticipant) {
                edit.apply(answer);
            }
            answerOthers(configuration.dataDefinition.getChildren(), answer);
            if (isParticipant && expected == null) {
                var problem = assertThrows(ResponseException.class, () -> participantEvent(view, answer), name);
                assertTrue(problem.getMessage().contains("lassen sich nicht zusammen speichern"), name + problem.getMessage());
                continue;
            }
            participantEvent(view, answer);
            assertEquals(json(data), json(task.getProcessData()), name);
            var decision = staffView().data();
            rateOthersCorrect(configuration.dataDefinition.getChildren(), decision);
            staffEvent(EVENT_ACCEPT, decision);
            assertEquals(json(expected), json(task.getProcessData()), name);
        }
        configuration.editableFields = null;
        configuration.dataDefinition = definition;
    }

    private void startReview(Map<String, Object> data) {
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(json(data));
    }

    private static void rateOthersCorrect(List<BaseFormElement> fields, AuthoredElementValues values) {
        forEachField(fields, values, (row, id) -> {
            if (row.getLiteral(choice(id)) == null) {
                row.putLiteral(choice(id), "correct");
            }
        });
    }

    /** Participants mark their edits in another way than staff. Without a comment, a field that they keep has no answer, so its rating stays. */
    private static void answerOthers(List<BaseFormElement> fields, AuthoredElementValues values) {
        forEachField(fields, values, (row, id) -> row.putLiteral(choice(id), "corrected".equals(row.getLiteral(choice(id))) ? "changed" : "kept")
                .putLiteral(note(id), id.equals("request") ? "Stimmt so" : null));
    }

    private static void forEachField(List<BaseFormElement> fields, AuthoredElementValues values, BiConsumer<AuthoredElementValues, String> change) {
        for (var field : fields) {
            change.accept(values, field.getId());
            if (field instanceof ReplicatingContainerLayoutElement list) {
                listRows(values, list.getId()).forEach(row -> forEachField(list.getChildren(), row.getValues(), change));
            }
        }
    }

    private static AuthoredElementValues correct(AuthoredElementValues values, String id, Object value) {
        return values.putLiteral(id, value).putLiteral(choice(id), "corrected").putLiteral(note(id), "Laut Register");
    }

    private static List<ReplicatingContainerLayoutElementValue> listRows(AuthoredElementValues data, String id) {
        var rows = Objects.requireNonNullElse(ReplicatingContainerLayoutElement._formatValue(data.getLiteral(id)), new ArrayList<ReplicatingContainerLayoutElementValue>());
        data.putLiteral(id, rows);
        return rows;
    }

    private static List<ReplicatingContainerLayoutElementValue> editedRows(AuthoredElementValues data, String id) {
        var rows = listRows(data, id);
        correct(data, id, rows);
        return rows;
    }

    private static ReplicatingContainerLayoutElementValue newRow(String... values) {
        var row = new ReplicatingContainerLayoutElementValue().setId(UUID.randomUUID().toString()).setValues(new AuthoredElementValues());
        for (var index = 0; index < values.length; index += 2) {
            row.getValues().putLiteral(values[index], values[index + 1]);
        }
        return row;
    }

    private static ReplicatingContainerLayoutElement list(String id, String destinationKey, BaseFormElement... children) {
        var list = new ReplicatingContainerLayoutElement();
        list.setId(id);
        list.setLabel(id);
        list.setDestinationKey(destinationKey);
        list.setChildren(List.of(children));
        return list;
    }

    private static Map<String, Object> child(String name, int reference) {
        return Map.of("firstName", name, "ref", reference);
    }

    @Test
    void aLockedComputedTableNeverChangesTheRecordsThatAListShows() throws Exception {
        var computed = table("computed", "firstName");
        computed.setDestinationKey("children");
        computed.setDisabled(true);
        computed.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference("people")));
        var fields = new BaseFormElement[]{table("people", "firstName"), list("list", "children", text("firstName", "Vorname")), computed};
        var children = List.of(child("Kim", 1), child("Robin", 2));
        var data = Map.<String, Object>of("people", people("Kim"), "children", children);
        assertAccepted(data, data, update -> { }, fields);
        assertAccepted(data, Map.of("people", people("Kim", "Tom"), "children", children), update -> correctPeople(update, "Kim", "Tom"), fields);
    }

    @Test
    void aLockedComputedTableKeepsTheEditsOfEarlierRounds() throws Exception {
        ReviewEdit nothing = update -> { };
        var guests = withDefault(table("computed", "firstName"), "people", true);
        guests.setDestinationKey("guests");

        var data = Map.<String, Object>of("people", people("Kim", "Robin"), "guests", people("Kim", "Robin"));
        var expected = Map.<String, Object>of("people", people("Kim", "Robyn"), "guests", people("Kimberly", "Robin"));
        ReviewEdit correctGuest = update -> correct(update, "first", "Kimberly");
        ReviewEdit correctSource = update -> correct(update, "people", people("Kim", "Robyn"));
        for (var fields : inBothOrders(table("people", "firstName"), text("first", "Erster Gast", "guests[0].firstName"), guests)) {
            assertSavedAfterRounds(data, expected, fields, update -> {
                correctGuest.apply(update);
                correctSource.apply(update);
            });
            assertSavedAfterRounds(data, expected, fields, correctGuest, correctSource, nothing);
            assertSavedAfterRounds(data, expected, fields, correctSource, correctGuest, nothing);
        }

        ReviewEdit remove = update -> editedRows(update, "list").clear();
        for (var fields : inBothOrders(table("people", "firstName"), list("list", "guests", text("firstName", "Vorname")), guests)) {
            var removed = Map.<String, Object>of("people", people("Kim"), "guests", List.of());
            assertSavedAfterRounds(Map.of("people", people("Kim"), "guests", List.of(child("Robin", 7))), removed, fields, remove);
            assertSavedAfterRounds(Map.of("people", people("Kim"), "guests", List.of(child("Robin", 7))), removed, fields, remove, nothing, nothing);
        }
    }

    @Test
    void aNewOrderInOneOfTwoListsIsSaved() throws Exception {
        var fields = new BaseFormElement[]{list("first", "children", text("firstName", "Vorname")), list("second", null, text("otherName", "Rufname", "children[*].firstName"))};
        var kim = child("Kim", 1);
        var robin = child("Robin", 2);
        var ada = child("Ada", 3);
        var data = Map.<String, Object>of("children", List.of(kim, robin, ada));
        for (var id : List.of("first", "second")) {
            assertAccepted(data, Map.of("children", List.of(robin, kim, ada)), update -> Collections.swap(editedRows(update, id), 0, 1), fields);
        }
        assertAccepted(data, Map.of("children", List.of(ada, robin, kim)), update -> List.of("first", "second").forEach(id -> Collections.reverse(editedRows(update, id))), fields);
        assertAccepted(data, null, update -> {
            Collections.swap(editedRows(update, "first"), 0, 1);
            Collections.swap(editedRows(update, "second"), 1, 2);
        }, fields);
    }

    @Test
    void aFieldInsideALargerValueIsSavedWithIt() throws Exception {
        var period = new DateRangeInputElement();
        period.setId("period");
        period.setLabel("Zeitraum");
        period.setDestinationKey("period");
        var start = new DateInputElement();
        start.setId("start");
        start.setLabel("Beginn");
        start.setDestinationKey("period.start");
        // The form does not show the reference.
        var data = Map.<String, Object>of("period", Map.of("start", "2026-01-01", "end", "2026-01-31", "ref", 1));
        assertAccepted(data, data, update -> { }, period, start);
        assertAccepted(data, Map.of("period", Map.of("start", "2026-01-05", "end", "2026-01-31", "ref", 1)), update -> correct(update, "start", "2026-01-05"), period, start);
        assertAccepted(data, Map.of("period", Map.of("start", "2026-01-05", "end", "2026-02-28", "ref", 1)),
                update -> correct(update, "period", Map.of("start", "2026-01-05", "end", "2026-02-28")), period, start);
        // Both changes agree, or they concern different parts.
        for (var startInPeriod : List.of("2026-01-05", "2026-01-01")) {
            assertAccepted(data, Map.of("period", Map.of("start", "2026-01-05", "end", "2026-02-28", "ref", 1)),
                    update -> correct(correct(update, "start", "2026-01-05"), "period", Map.of("start", startInPeriod, "end", "2026-02-28")), period, start);
        }
        assertAccepted(data, null, update -> correct(correct(update, "start", "2026-01-05"), "period", Map.of("start", "2026-01-06", "end", "2026-01-31")), period, start);
        assertAccepted(data, null, update -> correct(correct(update, "start", "2026-01-05"), "period", null), period, start);
    }

    @Test
    void twoFieldsForTheSameValueOfANewRowMustAgree() throws Exception {
        var data = Map.<String, Object>of("children", List.of(child("Kim", 1)));
        var name = text("name", "Name", "firstName");
        var nickname = text("nickname", "Rufname", "firstName");
        for (var children : List.of(List.of(name, nickname), List.of(nickname, name))) {
            var list = list("list", "children", children.toArray(BaseFormElement[]::new));
            assertAccepted(data, null, update -> editedRows(update, "list").add(newRow("name", "Tom", "nickname", "Thomas")), list);
            assertAccepted(data, Map.of("children", List.of(child("Kim", 1), Map.of("firstName", "Tom"))),
                    update -> editedRows(update, "list").add(newRow("name", "Tom", "nickname", "Tom")), list);
        }
    }

    @Test
    void aListCanShowSingleValues() throws Exception {
        var list = list("list", null, text("item", "Name", "names[*]"));
        var data = Map.<String, Object>of("names", List.of("Kim", "Robin"));
        assertAccepted(data, data, update -> { }, list);
        assertAccepted(data, Map.of("names", List.of("Kim", "Robin", "Tom")), update -> editedRows(update, "list").add(newRow("item", "Tom")), list);
        assertAccepted(data, Map.of("names", List.of("Tom", "Kim", "Robin")), update -> editedRows(update, "list").addFirst(newRow("item", "Tom")), list);
        assertAccepted(data, Map.of("names", List.of("Robin")), update -> editedRows(update, "list").removeFirst(), list);
        assertAccepted(data, Map.of("names", List.of("Robin", "Kim")), update -> Collections.reverse(editedRows(update, "list")), list);
        assertAccepted(data, Map.of("names", List.of("Robyn", "Kim")), update -> {
            var rows = editedRows(update, "list");
            Collections.reverse(rows);
            correct(rows.getFirst().getValues(), "item", "Robyn");
        }, list);
        assertAccepted(data, Map.of("names", Arrays.asList(null, "Robin")), update -> correct(listRows(update, "list").getFirst().getValues(), "item", null), list);
        // A new row without a value adds nothing.
        assertAccepted(data, data, update -> editedRows(update, "list").addFirst(newRow()), list);
    }

    @Test
    void aFieldThatRoundsANumberKeepsItUntilSomebodyEditsIt() throws Exception {
        var age = new NumberInputElement().setDecimalPlaces(2);
        age.setId("age");
        age.setLabel("Alter");
        age.setDestinationKey("age");
        var fields = new BaseFormElement[]{table("children", "firstName"), list("list", "children", text("name", "Vorname", "firstName"), age)};
        var data = Map.<String, Object>of("children", List.of(Map.of("firstName", "Kim", "age", 7.456)));
        assertAccepted(data, data, update -> { }, fields);
        assertAccepted(data, Map.of("children", List.of(Map.of("firstName", "Kimberly", "age", 7.456))),
                update -> correct(listRows(update, "list").getFirst().getValues(), "name", "Kimberly"), fields);
        assertAccepted(data, Map.of("children", List.of(Map.of("firstName", "Kim", "age", 7.5))),
                update -> correct(listRows(update, "list").getFirst().getValues(), "age", 7.5), fields);
    }

    @Test
    void recordsThatARowShowsTogetherStayTogether() throws Exception {
        var fields = new BaseFormElement[]{list("list", null, text("name", "Name", "people[*].name"), text("street", "Straße", "addresses[*].street")),
                list("addresses", "addresses", text("otherStreet", "Straße", "street"))};
        var people = List.of(Map.of("name", "Kim"), Map.of("name", "Robin"));
        var addresses = List.of(Map.of("street", "Weg 1", "ref", 1), Map.of("street", "Weg 2", "ref", 2));
        var data = Map.<String, Object>of("people", people, "addresses", addresses);
        // Robin would get the address of Kim.
        assertAccepted(data, null, update -> editedRows(update, "addresses").removeFirst(), fields);
        assertAccepted(data, null, update -> Collections.reverse(editedRows(update, "addresses")), fields);
        assertAccepted(data, Map.of("people", people, "addresses", addresses.subList(0, 1)), update -> editedRows(update, "addresses").removeLast(), fields);
        assertAccepted(data, Map.of("people", people.subList(1, 2), "addresses", addresses.subList(1, 2)), update -> editedRows(update, "list").removeFirst(), fields);
    }

    @Test
    void aFieldForAllRecordsOnlyWritesAnEditedValue() throws Exception {
        var fields = new BaseFormElement[]{text("status", "Status", "children[*].status"), list("list", "children", text("firstName", "Vorname"), text("ownStatus", "Status", "status"))};
        var data = Map.<String, Object>of("children", List.of(Map.of("firstName", "Kim", "status", "offen"), Map.of("firstName", "Robin", "status", "erledigt")));
        assertAccepted(data, data, update -> { }, fields);
        assertAccepted(data, Map.of("children", List.of(Map.of("firstName", "Robin", "status", "neu"), Map.of("firstName", "Tom", "status", "neu"))), update -> {
            correct(update, "status", "neu");
            var rows = editedRows(update, "list");
            rows.removeFirst();
            rows.add(newRow("firstName", "Tom"));
        }, fields);
        assertAccepted(data, null, update -> {
            correct(update, "status", "neu");
            correct(listRows(update, "list").getFirst().getValues(), "ownStatus", "alt");
        }, fields);
    }

    /** People who have to agree with the reviewed data never see the internal information. */
    @Test
    void theInternalInformationCannotChangeReviewedData() throws Exception {
        configuration.dataDefinition = group("data", text("name", "Name"), list("list", "children", text("firstName", "Vorname")));
        configuration.internalInformation = group("internal", text("internalName", "Interner Name", "name"),
                list("internalList", "children", text("otherName", "Interner Vorname", "firstName"), text("remark", "Vermerk", "remark")));
        var data = Map.<String, Object>of("name", "Ida", "children", List.of(child("Kim", 1), child("Robin", 2)));
        assertAccepted(data, data, update -> { }, "unchanged");
        assertAccepted(data, null, update -> update.putLiteral("internalName", "Ada"), "other name");
        assertAccepted(data, null, update -> listRows(update, "internalList").getFirst().getValues().putLiteral("otherName", "Kimberly"), "other first name");
        assertAccepted(data, null, update -> listRows(update, "internalList").removeFirst(), "removed record");
        assertAccepted(data, null, update -> listRows(update, "internalList").add(newRow("otherName", "Tom")), "new record");
        assertAccepted(data, null, update -> Collections.reverse(listRows(update, "internalList")), "other order");
        assertAccepted(data, Map.of("name", "Ada", "children", data.get("children")), update -> correct(update.putLiteral("internalName", "Ada"), "name", "Ada"), "same name");
        assertAccepted(data, Map.of("name", "Ida", "children", List.of(Map.of("firstName", "Kim", "ref", 1, "remark", "Neu"), child("Robin", 2))),
                update -> listRows(update, "internalList").getFirst().getValues().putLiteral("remark", "Neu"), "remark");
    }

    @Test
    void aTableThatCopiesRowsAddsItsOwnRecords() throws Exception {
        var copy = table("copy", "firstName");
        copy.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference("people")));
        configuration.dataDefinition = group("data", table("people", "firstName"), copy);
        var people = List.of(child("Kim", 1));
        assertAccepted(Map.of("people", people), Map.of("people", people, "copy", people("Kim")), update -> { }, "copy");
        // A copy of the rows that is already stored can contain data that the table does not show.
        var data = Map.<String, Object>of("people", people, "copy", List.of(child("Kim", 3)));
        assertAccepted(data, data, update -> { }, "stored copy");
    }

    /** Two lists for the same children, of which the second one has no data key of its own. */
    private static List<List<BaseFormElement>> listsOfTheSameChildren() {
        var first = list("first", "children", text("firstName", "Vorname"));
        var second = list("second", null, text("otherName", "Rufname", "children[*].firstName"));
        return List.of(List.of(first, second), List.of(second, first));
    }

    private void startRounds(Map<String, Object> data, List<BaseFormElement> fields) {
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        configuration.dataDefinition = group("data", Stream.concat(fields.stream(), Stream.of(text("request", "Anfrage", null))).toArray(BaseFormElement[]::new));
        startReview(data);
    }

    private void staffRound(String event, ReviewEdit edit) throws Exception {
        var update = staffView().data();
        if (!event.equals(EVENT_ACCEPT)) {
            update.putLiteral(choice("request"), "correction_needed").putLiteral(note("request"), "Bitte prüfen");
        }
        edit.apply(update);
        rateOthersCorrect(configuration.dataDefinition.getChildren(), update);
        staffEvent(event, update);
    }

    /** Staff and the participant take turns with the edits. Staff make the last one with their decision. */
    private void assertSavedAfterRounds(Map<String, Object> data, Map<String, Object> expected, List<BaseFormElement> fields, ReviewEdit... edits) throws Exception {
        for (var event : List.of(EVENT_ACCEPT, EVENT_REJECT)) {
            startRounds(data, fields);
            for (var index = 0; index < edits.length; index++) {
                if (index % 2 == 1) {
                    participantRound(edits[index]);
                } else {
                    staffRound(index == edits.length - 1 ? event : EVENT_REQUEST_CORRECTION, edits[index]);
                }
            }
            assertEquals(json(expected), json(task.getProcessData()), event + " after " + edits.length + " turns " + fields.stream().map(BaseFormElement::getId).toList());
        }
    }

    private void participantRound(ReviewEdit edit) throws Exception {
        var view = participantView();
        var answer = view.data();
        edit.apply(answer);
        answerOthers(configuration.dataDefinition.getChildren(), answer);
        participantEvent(view, answer);
    }

    @Test
    void eachRoundStartsWithTheChangesOfTheEarlierOnes() throws Exception {
        for (var fields : listsOfTheSameChildren()) {
            startRounds(Map.of("children", List.of(child("Kim", 1), child("Robin", 2), child("Ada", 3))), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> {
                editedRows(update, "first").removeFirst();
                correct(listRows(update, "first").getFirst().getValues(), "firstName", "Robyn");
            });
            var ids = rowIds(participantView().data(), "second");
            participantRound(answer -> {
                assertEquals(List.of("Robyn", "Ada"), values(answer, "second", "otherName"));
                var rows = editedRows(answer, "second");
                Collections.reverse(rows);
                rows.add(newRow("otherName", "Tom"));
            });
            staffRound(EVENT_REQUEST_CORRECTION, update -> {
                assertEquals(List.of("Ada", "Robyn", "Tom"), values(update, "first", "firstName"));
                assertEquals(ids.reversed(), rowIds(update, "second").subList(0, 2), "The rows keep their IDs");
                // The name from the process data is an edit like any other.
                correct(listRows(update, "first").get(1).getValues(), "firstName", "Robin");
                correct(listRows(update, "first").getLast().getValues(), "firstName", "Thomas");
            });
            participantRound(answer -> assertEquals(List.of("Ada", "Robin", "Thomas"), values(answer, "second", "otherName")));
            assertEquals(3, ((List<?>) task.getProcessData().get("children")).size(), "Only the decision changes the process data");
            staffRound(EVENT_ACCEPT, update -> { });
            assertEquals(json(Map.of("children", List.of(child("Ada", 3), child("Robin", 2), Map.of("firstName", "Thomas")))), json(task.getProcessData()));
        }
    }

    @Test
    void aRecordThatSomebodyAddsInTwoListsStaysOneRecord() throws Exception {
        for (var fields : listsOfTheSameChildren()) {
            startRounds(Map.of("children", List.of(child("Kim", 1))), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> {
                editedRows(update, "first").add(newRow("firstName", "Tom"));
                editedRows(update, "second").add(newRow("otherName", "Tom"));
            });
            participantRound(answer -> {
                assertEquals(rowIds(answer, "first").getLast(), rowIds(answer, "second").getLast());
                correct(listRows(answer, "second").getLast().getValues(), "otherName", "Thomas");
            });
            var update = staffView().data();
            assertEquals(List.of("Kim", "Thomas"), values(update, "first", "firstName"));
            // The rating of the other list belongs to the same row as before the hand-over.
            assertNotNull(listRows(update, "first").getLast().getValues().getLiteral(choice("firstName")));
            staffRound(EVENT_ACCEPT, other -> { });
            assertEquals(json(Map.of("children", List.of(child("Kim", 1), Map.of("firstName", "Thomas")))), json(task.getProcessData()));
        }
    }

    /** Nobody rated the row in the other list, because it did not exist when staff reviewed it. */
    @Test
    void participantsCannotChangeARecordThatStaffAddedThroughAnotherList() throws Exception {
        for (var fields : listsOfTheSameChildren()) {
            // The participant cannot fill it in the new row, but staff have to do so before they accept.
            var age = text("age", "Alter", "children[*].age");
            age.setRequired(true);
            fields.stream().filter(field -> field.getId().equals("second")).forEach(field -> ((ReplicatingContainerLayoutElement) field).addChild(age));
            startRounds(Map.of("children", List.of(Map.of("firstName", "Kim", "age", "7"))), fields);
            configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_MARKED;
            staffRound(EVENT_REQUEST_CORRECTION, update -> editedRows(update, "first").add(newRow("firstName", "Tom")));
            var view = participantView();
            var answer = view.data().putLiteral(choice("request"), "kept").putLiteral(note("request"), "Stimmt so");
            listRows(answer, "first").forEach(row -> row.getValues().putLiteral(choice("firstName"), "kept"));
            listRows(answer, "second").getLast().getValues().putLiteral("otherName", "Thomas");
            answer.putLiteral(choice("first"), "kept");
            participantEvent(view, answer);
            var update = staffView().data();
            assertEquals(List.of("Kim", "Tom"), values(update, "second", "otherName"));
            assertNull(listRows(update, "second").getLast().getValues().getLiteral(choice("otherName")), "Staff have to rate the row that they see for the first time");
            rateOthersCorrect(configuration.dataDefinition.getChildren(), update);
            assertEquals("Bitte prüfen Sie die markierten Felder.", staffErrors(EVENT_ACCEPT, update).getMessage());
            staffRound(EVENT_ACCEPT, other -> correct(listRows(other, "second").getLast().getValues(), "age", "3"));
            assertEquals(json(Map.of("children", List.of(Map.of("firstName", "Kim", "age", "7"), Map.of("firstName", "Tom", "age", "3")))), json(task.getProcessData()));
        }
    }

    @Test
    void aDefaultThatSomebodyClearedStaysEmpty() throws Exception {
        var country = text("country", "Land");
        country.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeStaticValue("Deutschland")));
        startRounds(Map.of("name", "Ida"), List.of(text("name", "Name"), country));
        staffRound(EVENT_REQUEST_CORRECTION, update -> correct(update, "country", null));
        participantRound(answer -> assertNull(answer.getLiteral("country")));
        staffRound(EVENT_ACCEPT, update -> assertNull(update.getLiteral("country")));
        assertEquals(Map.of("name", "Ida"), withoutEmptyValues(List.of(task.getProcessData())).getFirst());
    }

    /** Participants do not see the internal information, but they move and remove the records to which it belongs. */
    @Test
    void internalInformationStaysWithItsRecordWhenParticipantsMoveIt() throws Exception {
        configuration.internalInformation = group("internal", list("internalList", "children", text("remark", "Vermerk", "remark")));
        startRounds(Map.of("children", List.of(child("Kim", 1), child("Robin", 2), child("Ada", 3))), List.of(list("list", "children", text("firstName", "Vorname"))));
        staffRound(EVENT_REQUEST_CORRECTION, update -> {
            listRows(update, "internalList").getFirst().getValues().putLiteral("remark", "Erste");
            listRows(update, "internalList").getLast().getValues().putLiteral("remark", "Dritte");
        });
        participantRound(answer -> {
            var rows = editedRows(answer, "list");
            rows.remove(1);
            Collections.reverse(rows);
        });
        assertEquals(List.of("Dritte", "Erste"), values(staffView().data(), "internalList", "remark"));
        staffRound(EVENT_ACCEPT, update -> { });
        assertEquals(json(Map.of("children", List.of(Map.of("firstName", "Ada", "ref", 3, "remark", "Dritte"), Map.of("firstName", "Kim", "ref", 1, "remark", "Erste")))),
                json(task.getProcessData()));
    }

    /** Whoever gets the message must be able to undo one of the edits. */
    @Test
    void contradictingEditsStopInTheRoundThatMakesThem() throws Exception {
        ReviewEdit edit = update -> {
            correct(listRows(update, "first").getFirst().getValues(), "firstName", "Kimba");
            correct(listRows(update, "second").getFirst().getValues(), "otherName", "Kimmy");
        };
        var data = Map.<String, Object>of("children", List.of(child("Kim", 1)));
        for (var fields : listsOfTheSameChildren()) {
            useManualMessage();
            startRounds(data, fields);
            assertTrue(assertThrows(ResponseException.class, () -> staffRound(EVENT_REQUEST_CORRECTION, edit)).getMessage().contains("„first › Vorname“"));
            assertEquals(ProcessTaskStatus.AwaitingStaff, task.getStatus());
            configuration.messageConfig.executionType = SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_AUTOMATIC;

            staffRound(EVENT_REQUEST_CORRECTION, update -> correct(listRows(update, "first").getFirst().getValues(), "firstName", "Kimberly"));
            var nodeData = json(task.getNodeData());
            var message = assertThrows(ResponseException.class, () -> participantRound(edit)).getMessage();
            assertTrue(message.contains("„second › Rufname“"), message);
            assertEquals(nodeData, json(task.getNodeData()));
            // A later edit of the same value is no contradiction.
            participantRound(answer -> correct(listRows(answer, "second").getFirst().getValues(), "otherName", "Kimmy"));
            staffRound(EVENT_ACCEPT, update -> assertEquals(List.of("Kimmy"), values(update, "first", "firstName")));
            assertEquals(json(Map.of("children", List.of(child("Kimmy", 1)))), json(task.getProcessData()));
        }
    }

    /** @param answers the choices of the participant, who leaves everything else as it is */
    private void participantAnswers(ReviewEdit answers) throws Exception {
        var view = participantView();
        var answer = view.data();
        answerOthers(configuration.dataDefinition.getChildren(), answer);
        answers.apply(answer);
        participantEvent(view, answer);
    }

    private static List<List<BaseFormElement>> inBothOrders(BaseFormElement... fields) {
        return List.of(List.of(fields), List.of(fields).reversed());
    }

    private static <T extends BaseInputElement<?>> T withDefault(T element, String elementId, boolean isLocked) {
        element.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference(elementId)));
        element.setDisabled(isLocked);
        return element;
    }

    private static ChipInputElement chips(String id, String destinationKey) {
        var chips = new ChipInputElement();
        chips.setId(id);
        chips.setLabel(id);
        chips.setDestinationKey(destinationKey);
        return chips;
    }

    private void assertStaffStopped(String event, ReviewEdit edit, String... labels) {
        var nodeData = json(task.getNodeData());
        var message = assertThrows(ResponseException.class, () -> staffRound(event, edit)).getMessage();
        assertTrue(message.contains("lassen sich nicht zusammen speichern"), message);
        Stream.of(labels).forEach(label -> assertTrue(message.contains("„" + label + "“"), message));
        assertEquals(nodeData, json(task.getNodeData()));
    }

    /** Without a dynamic structure, the inputs do not tell which data they stand for, see {@link DataReviewBindings}. */
    @Test
    void aComputedListNeedsNoDynamicStructure() throws Exception {
        for (var isLocked : List.of(false, true)) {
            var copy = withDefault(list("copy", "copy", text("name", "Name")), "people", isLocked);
            var storedCopy = Map.<String, Object>of("copy", List.of(Map.of("name", "Kim", "ref", 2)));
            // The rows of an open list that are not stored are part of the bindings.
            for (var stored : isLocked ? List.of(Map.<String, Object>of(), storedCopy) : List.of(storedCopy)) {
                for (var fields : List.<List<BaseFormElement>>of(List.of(table("people", "name"), text("city", "Ort"), copy), List.of(table("people", "name"), copy, text("city", "Ort")))) {
                    var data = new HashMap<String, Object>(Map.of("people", List.of(Map.of("name", "Kim", "ref", 1)), "city", "Musterstadt"));
                    data.putAll(stored);
                    startRounds(data, fields);
                    var view = staffView();
                    assertNull(DataReviewBindings.of(view.data()));
                    assertEquals(List.of("Kim"), DataReviewForm.rows(deriveStaffInputs(view, view.data()).getEffectiveValues().get("copy")).stream().map(row -> row.getValues().get("name")).toList());

                    staffRound(EVENT_REQUEST_CORRECTION, update -> correct(update, "city", "Neustadt"));
                    participantRound(answer -> { });
                    staffRound(EVENT_ACCEPT, update -> { });
                    data.put("city", "Neustadt");
                    data.putIfAbsent("copy", List.of(Map.of("name", "Kim")));
                    assertEquals(json(data), json(task.getProcessData()));
                }
            }
        }
    }

    /** The next new record gets the same place, and in some of the fields also the same ID. */
    @Test
    void aRemovedNewRecordLeavesNothingBehind() throws Exception {
        var joined = list("joined", null, text("joinedName", "Name", "people[*].name"), text("joinedAge", "Alter", "people[*].age"), text("street", "Straße", "addresses[*].street"));
        var kim = Map.<String, Object>of("name", "Kim", "ref", 1);
        var data = Map.<String, Object>of("people", List.of(kim), "addresses", List.of(Map.of("street", "Weg 1")));
        for (var fields : inBothOrders(joined, list("list", "people", text("name", "Name")))) {
            startRounds(data, fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> { });
            participantRound(answer -> editedRows(answer, "joined").add(newRow("joinedName", "Tom", "joinedAge", "9", "street", "Weg 2")));
            staffRound(EVENT_REQUEST_CORRECTION, update -> editedRows(update, "list").removeLast());
            participantRound(answer -> {
                assertEquals(Arrays.asList("Kim", null), values(answer, "joined", "joinedName"));
                editedRows(answer, "joined").add(newRow("joinedName", "Sam", "street", "Weg 3"));
            });
            staffRound(EVENT_ACCEPT, update -> assertEquals(Arrays.asList("Kim", null, "Sam"), values(update, "joined", "joinedName")));
            assertEquals(json(Map.of("people", List.of(kim, Map.of(), Map.of("name", "Sam")), "addresses", List.of(Map.of("street", "Weg 1"), Map.of("street", "Weg 2"), Map.of("street", "Weg 3")))),
                    json(task.getProcessData()));

            // Somebody fills the row of the removed person again.
            startRounds(data, fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> editedRows(update, "joined").add(newRow("joinedName", "Tom", "joinedAge", "9", "street", "Weg 2")));
            participantRound(answer -> editedRows(answer, "list").removeLast());
            staffRound(EVENT_ACCEPT, update -> {
                assertEquals(Arrays.asList(null, null), values(update, "joined", "joinedAge"));
                correct(listRows(update, "joined").getLast().getValues(), "joinedName", "Sam");
            });
            assertEquals(json(Map.of("people", List.of(kim, Map.of("name", "Sam")), "addresses", List.of(Map.of("street", "Weg 1"), Map.of("street", "Weg 2")))), json(task.getProcessData()));
        }
        for (var fields : inBothOrders(text("first", "Name", "people[0].name"), text("age", "Alter", "people[0].age"), list("list", "people", text("name", "Name")))) {
            startRounds(Map.of("city", "Musterstadt"), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> correct(correct(update, "first", "Tom"), "age", "9"));
            participantRound(answer -> editedRows(answer, "list").removeFirst());
            staffRound(EVENT_ACCEPT, update -> {
                assertNull(update.getLiteral("age"));
                correct(update, "first", "Sam");
            });
            assertEquals(json(Map.of("city", "Musterstadt", "people", List.of(Map.of("name", "Sam")))), json(task.getProcessData()));
        }
    }

    @Test
    void aListKeepsWhatAnotherFieldChangedInTheWholeArray() throws Exception {
        for (var fields : inBothOrders(chips("chips", "names"), list("list", null, text("item", "Name", "names[*]")))) {
            for (var edit : List.of("remove", "move", "add", "clear")) {
                startRounds(Map.of("names", List.of("Kim", "Robin")), fields);
                staffRound(EVENT_REQUEST_CORRECTION, update -> correct(update, "chips", List.of("Kim", "Robin", "Tom")));
                participantRound(answer -> {
                    var rows = editedRows(answer, "list");
                    switch (edit) {
                        case "remove" -> rows.removeFirst();
                        case "move" -> Collections.reverse(rows);
                        case "add" -> rows.addFirst(newRow("item", "Ada"));
                        default -> rows.clear();
                    }
                });
                var expected = switch (edit) {
                    case "remove" -> List.of("Robin", "Tom");
                    case "move" -> List.of("Tom", "Robin", "Kim");
                    case "add" -> List.of("Ada", "Kim", "Robin", "Tom");
                    default -> List.of();
                };
                staffRound(EVENT_ACCEPT, update -> assertEquals(expected, values(update, "list", "item")));
                assertEquals(Map.of("names", expected), task.getProcessData(), edit);
            }
            // The new value replaces the order as well.
            startRounds(Map.of("names", List.of("Kim", "Robin")), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> Collections.reverse(editedRows(update, "list")));
            participantRound(answer -> correct(answer, "chips", List.of("Robin", "Tom")));
            staffRound(EVENT_ACCEPT, update -> { });
            assertEquals(Map.of("names", List.of("Robin", "Tom")), task.getProcessData());
        }
        for (var fields : inBothOrders(list("people", "people", text("name", "Name"), chips("chips", "tags")),
                list("others", null, text("otherName", "Name", "people[*].name"), list("tags", null, text("tag", "Merkmal", "people[*].tags[*]"))))) {
            startRounds(Map.of("people", List.of(Map.of("name", "Kim", "tags", List.of("a", "b"), "ref", 1))), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> correct(listRows(update, "people").getFirst().getValues(), "chips", List.of("a", "b", "c")));
            participantRound(answer -> editedRows(listRows(answer, "others").getFirst().getValues(), "tags").removeFirst());
            staffRound(EVENT_ACCEPT, update -> { });
            assertEquals(json(Map.of("people", List.of(Map.of("name", "Kim", "tags", List.of("b", "c"), "ref", 1)))), json(task.getProcessData()));
        }
    }

    /** The field shows another record afterwards, but the correction belongs to the record that it was made for. */
    @Test
    void aCorrectionStaysWithItsRecordWhenItMovesAwayFromTheIndexOfItsField() throws Exception {
        var people = List.of(Map.<String, Object>of("name", "Kimm", "age", "7"), Map.<String, Object>of("name", "Robin", "age", "8"));
        var kim = Map.<String, Object>of("name", "Kim", "age", "7");
        var ages = table("ages", "age");
        ages.setDestinationKey("people");
        for (var fields : inBothOrders(text("first", "Erste Person", "people[0].name"), ages)) {
            startRounds(Map.of("people", people), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> correct(update, "first", "Kim"));
            participantRound(answer -> correct(answer, "ages", tableRows(answer, "ages").reversed()));
            staffRound(EVENT_ACCEPT, update -> assertEquals("Robin", update.getLiteral("first")));
            assertEquals(json(Map.of("people", List.of(people.getLast(), kim))), json(task.getProcessData()));
        }
        for (var fields : inBothOrders(text("first", "Erste Person", "people[0].name"), text("second", "Zweite Person", "people[1].name"), list("list", "people", text("age", "Alter")))) {
            startRounds(Map.of("people", people), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> correct(correct(update, "first", "Kim"), "second", "Robyn"));
            participantRound(answer -> editedRows(answer, "list").addFirst(newRow("age", "3")));
            staffRound(EVENT_ACCEPT, update -> assertEquals("Kim", update.getLiteral("second")));
            assertEquals(json(Map.of("people", List.of(Map.of("age", "3"), kim, Map.of("name", "Robyn", "age", "8")))), json(task.getProcessData()));
        }
    }

    /** Only the input through which somebody made a change can lose it. */
    @Test
    void aCorrectionStaysWithItsMovedRecordWhenAnotherFieldIsHidden() throws Exception {
        ReviewEdit nothing = update -> { };
        var robin = Map.<String, Object>of("name", "Robin", "age", "8");
        var data = Map.<String, Object>of("kind", "a", "people", List.of(Map.of("name", "Kimm", "age", "7", "jobs", List.of(Map.of("title", "Koch"))), robin));
        ReviewEdit move = update -> Collections.reverse(editedRows(update, "ages"));
        ReviewEdit hide = update -> correct(update, "kind", "b");
        var ages = list("ages", null, text("age", "Alter", "people[*].age"));
        var jobs = list("jobs", "people[0].jobs", text("title", "Titel"));
        for (var hidden : List.<BaseFormElement>of(list("names", "people", text("listName", "Name", "name")), text("second", "Zweite Person", "people[1].name"))) {
            var form = List.of(text("kind", "Art"), text("first", "Erste Person", "people[0].name"), jobs, ages, visibleFor(hidden, "kind", "a"));
            for (var fields : List.of(form, form.reversed())) {
                for (var id : List.of("first", "jobs", "title")) {
                    ReviewEdit edit = update -> {
                        switch (id) {
                            case "first" -> correct(update, "first", "Kim");
                            case "jobs" -> editedRows(update, "jobs").add(newRow("title", "Ärztin"));
                            default -> correct(listRows(update, "jobs").getFirst().getValues(), "title", "Köchin");
                        }
                    };
                    var person = Map.<String, Object>of("name", id.equals("first") ? "Kim" : "Kimm", "age", "7", "jobs", switch (id) {
                        case "first" -> List.of(Map.of("title", "Koch"));
                        case "jobs" -> List.of(Map.of("title", "Koch"), Map.of("title", "Ärztin"));
                        default -> List.of(Map.of("title", "Köchin"));
                    });
                    var expected = Map.<String, Object>of("kind", "b", "people", List.of(robin, person));
                    assertSavedAfterRounds(data, expected, fields, update -> {
                        edit.apply(update);
                        move.apply(update);
                        hide.apply(update);
                    });
                    assertSavedAfterRounds(data, expected, fields, edit, move, hide);
                    assertSavedAfterRounds(data, expected, fields, edit, move, hide, nothing, nothing);
                }
            }
        }
        // The input of the correction itself is hidden, so nobody would see what is saved.
        var fields = List.<BaseFormElement>of(text("kind", "Art"), visibleFor(text("first", "Erste Person", "people[0].name"), "kind", "a"), ages);
        assertSavedAfterRounds(data, Map.of("kind", "b", "people", List.of(robin, ((List<?>) data.get("people")).getFirst())), fields, update -> correct(update, "first", "Kim"), move, hide);
    }

    @Test
    void aValueKeepsTheIndexOfItsField() throws Exception {
        ReviewEdit nothing = update -> { };
        var nicknames = List.<BaseFormElement>of(text("first", "1", "nick[0]"), text("second", "2", "nick[1]"), text("third", "3", "nick[2]"));
        var list = list("list", null, text("item", "Rufname", "nick[*]"));
        for (var fields : List.of(nicknames, Stream.concat(nicknames.stream(), Stream.of(list)).toList(), Stream.concat(Stream.of(list), nicknames.stream()).toList())) {
            for (var data : List.of(Map.<String, Object>of("city", "Musterstadt"), Map.<String, Object>of("nick", List.of("Kim")))) {
                for (var id : List.of("second", "third")) {
                    // An ordinary form saves the same.
                    var values = new HashMap<String, Object>(data.containsKey("nick") ? Map.of("first", "Kim", id, "Tom") : Map.of(id, "Tom"));
                    var expected = new HashMap<>(data);
                    expected.putAll(new ElementDataTransformService().buildPayload(group("data", nicknames.toArray(BaseFormElement[]::new)), values));
                    ReviewEdit edit = update -> correct(update, id, "Tom");
                    assertSavedAfterRounds(data, expected, fields, edit);
                    assertSavedAfterRounds(data, expected, fields, edit, nothing, nothing);
                    assertSavedAfterRounds(data, expected, fields, nothing, edit, nothing);
                    if (fields.contains(list)) {
                        // An empty row adds no value, but it can be the place before one.
                        ReviewEdit addRow = update -> editedRows(update, "list").add(newRow());
                        assertSavedAfterRounds(data, expected, fields, update -> {
                            edit.apply(update);
                            addRow.apply(update);
                        });
                        assertSavedAfterRounds(data, expected, fields, edit, addRow, nothing);
                        assertSavedAfterRounds(data, expected, fields, addRow, edit, nothing);
                    }
                }
            }
        }
    }

    /** The record around the rows can be a further one, for example the second person in {@code people[1].jobs}. */
    @Test
    void aListOrTableAddsTheRecordAroundIt() throws Exception {
        ReviewEdit nothing = update -> { };
        var kim = Map.<String, Object>of("name", "Kim", "ref", 1, "jobs", List.of(Map.of("title", "Koch", "ref", 2)));
        for (var data : List.of(Map.<String, Object>of("city", "Musterstadt"), Map.<String, Object>of("people", List.of()), Map.<String, Object>of("people", List.of(kim)))) {
            var people = data.get("people") instanceof List<?> stored ? stored : List.of();
            for (var index = people.size(); index < 3; index++) {
                var key = "people[" + index + "].jobs";
                for (var jobs : List.<BaseFormElement>of(list("jobs", key, text("title", "Titel")), list("jobs", null, text("title", "Titel", key + "[*].title")), withKey(table("jobs", "title"), key))) {
                    for (var isEmptyRow : List.of(false, true)) {
                        var job = isEmptyRow ? Map.<String, Object>of() : Map.<String, Object>of("title", "Ärztin");
                        ReviewEdit add = update -> addJob(update, jobs, job);
                        var expected = withPerson(data, people, index, Map.of("jobs", List.of(job)));
                        if (!isEmptyRow) {
                            // An ordinary form saves the job at the same place.
                            var ordinary = new ElementDataTransformService().buildPayload(group("data", jobs), Map.of("jobs", jobs instanceof TableInputElement ? List.of(job) : List.of(Map.of("values", job))));
                            assertEquals(json(Map.of("jobs", List.of(job))), json((Map<String, Object>) ((List<?>) ordinary.get("people")).get(index)));
                        }
                        assertSavedAfterRounds(data, expected, List.of(jobs), add);
                        assertSavedAfterRounds(data, expected, List.of(jobs), add, nothing, nothing);
                        assertSavedAfterRounds(data, expected, List.of(jobs), nothing, add, nothing);
                    }
                }
                // The same person can get a name and a job in the same round or in different ones.
                var age = index;
                var jobs = list("jobs", key, text("title", "Titel"));
                for (var fields : inBothOrders(jobs, text("name", "Name", "people[" + index + "].name"), list("people", "people", text("age", "Alter")))) {
                    ReviewEdit add = update -> addJob(update, jobs, Map.of("title", "Ärztin"));
                    ReviewEdit name = update -> correct(update, "name", "Tom" + age);
                    var expected = withPerson(data, people, index, Map.of("name", "Tom" + age, "jobs", List.of(Map.of("title", "Ärztin"))));
                    assertSavedAfterRounds(data, expected, fields, update -> {
                        add.apply(update);
                        name.apply(update);
                    });
                    assertSavedAfterRounds(data, expected, fields, add, name, nothing);
                    assertSavedAfterRounds(data, expected, fields, name, add, nothing);
                }
                // Nobody has to edit a locked table.
                var locked = computed(withKey(table("jobs", "title"), key), "[{title: 'Ärztin'}]");
                assertSavedAfterRounds(data, withPerson(data, people, index, Map.of("jobs", List.of(Map.of("title", "Ärztin")))), List.of(locked), nothing);
            }
        }
        // The record around the rows can be an array itself.
        for (var row : List.<BaseFormElement>of(list("jobs", "matrix[1]", text("title", "Titel")), withKey(table("jobs", "title"), "matrix[1]"))) {
            var first = List.of(Map.of("title", "Koch", "ref", 1));
            assertSavedAfterRounds(Map.of("matrix", List.of(first)), Map.of("matrix", List.of(first, List.of(Map.of("title", "Ärztin")))), List.of(row),
                    update -> addJob(update, row, Map.of("title", "Ärztin")), nothing, nothing);
        }
    }

    private static Map<String, Object> withPerson(Map<String, Object> data, List<?> people, int index, Map<String, Object> person) {
        var nextPeople = new ArrayList<Object>(people);
        while (nextPeople.size() < index) {
            nextPeople.add(Map.of());
        }
        nextPeople.add(person);
        var result = new HashMap<>(data);
        result.put("people", nextPeople);
        return result;
    }

    private static void addJob(AuthoredElementValues update, BaseFormElement jobs, Map<String, Object> job) {
        if (jobs instanceof TableInputElement) {
            addTableRow(update, "jobs", job);
        } else {
            editedRows(update, "jobs").add(job.isEmpty() ? newRow() : newRow("title", job.get("title").toString()));
        }
    }

    private static void addTableRow(AuthoredElementValues update, String id, Map<String, Object> row) {
        if (update.getLiteral(id) == null) {
            update.putLiteral(id, List.of());
        }
        tableRows(update, id).add(new HashMap<>(row));
        correct(update, id, update.getLiteral(id));
    }

    private static TableInputElement withKey(TableInputElement table, String destinationKey) {
        table.setDestinationKey(destinationKey);
        table.getFields().forEach(column -> column.setOptional(true));
        return table;
    }

    /** Locked, so that nobody can change what the JavaScript expression returns. */
    private static <T extends BaseInputElement<?>> T computed(T element, String code) {
        element.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of(code)));
        element.setDisabled(true);
        return element;
    }

    /** Two fields add the same record. It moves with the one around it, so the fields show another one afterwards. */
    @Test
    void anAddedRecordStaysWhenOneOfItsFieldsIsHidden() throws Exception {
        var data = Map.<String, Object>of("kind", "a", "people", List.of(Map.of("name", "Kim"), Map.of("name", "Robin")));
        var title = text("title", "Titel", "people[0].jobs[1].title");
        var tasks = list("tasks", "people[0].jobs[1].tasks", text("task", "Aufgabe"));
        for (var hidden : List.of("title", "tasks")) {
            title.setVisibility(null);
            tasks.setVisibility(null);
            visibleFor(hidden.equals("title") ? title : tasks, "kind", "a");
            for (var fields : inBothOrders(text("kind", "Art"), list("people", "people", text("name", "Name")), title, tasks)) {
                var job = hidden.equals("title") ? Map.of("tasks", List.of(Map.of("task", "Kochen"))) : Map.of("title", "Koch");
                assertSavedAfterRounds(data, Map.of("kind", "b", "people", List.of(Map.of("name", "Robin"), Map.of("name", "Kim", "jobs", List.of(Map.of(), job)))), fields, update -> {
                    correct(update, "title", "Koch");
                    editedRows(update, "tasks").add(newRow("task", "Kochen"));
                }, update -> Collections.reverse(editedRows(update, "people")), update -> correct(update, "kind", "b"));
            }
        }
    }

    /** An array has no entry "name", and an object has no first record. An edit would replace data that the field does not show. */
    @Test
    void aFieldForDataOfAnotherKindReplacesNothing() throws Exception {
        for (var data : List.of(Map.<String, Object>of("people", List.of(Map.of("name", "Kim", "ref", 1))), Map.<String, Object>of("people", Map.of("name", "Kim", "ref", 1)))) {
            var isArray = data.get("people") instanceof List;
            var key = isArray ? "people" : "people[0]";
            for (var field : List.<BaseInputElement<?>>of(text("field", "Feld", key + ".name"), list("field", key + ".jobs", text("title", "Titel")), withKey(table("field", "title"), key + ".jobs"))) {
                var fields = isArray ? inBothOrders(field, list("people", "people", text("name", "Name"))) : List.of(List.<BaseFormElement>of(field), List.<BaseFormElement>of(text("name", "Name", "people.name"), field));
                for (var ordered : fields) {
                    startRounds(data, ordered);
                    var message = assertThrows(ResponseException.class, () -> staffRound(EVENT_ACCEPT, update -> {
                        switch (field) {
                            case TextInputElement text -> correct(update, "field", "Tom");
                            case TableInputElement table -> addTableRow(update, "field", Map.of("title", "Koch"));
                            default -> editedRows(update, "field").add(newRow("title", "Koch"));
                        }
                    })).getMessage();
                    assertTrue(message.startsWith("Änderungen an „" + field.getLabel() + "“ lassen sich nicht speichern"), message);
                    assertEquals(data, task.getProcessData());
                    assertSavedAfterRounds(data, data, ordered, update -> { });
                    if (ordered.size() > 1) {
                        var shown = Map.of("name", "Kim");
                        assertEquals(json(Map.of("people", isArray ? List.of(shown) : shown)), json((Map<String, Object>) task.getNodeData().get("data")));
                    }
                }
            }
            // A locked field saves what it shows without an edit.
            assertSavedAfterRounds(data, data, List.of(computed(text("field", "Feld", key + ".name"), "'Ada'")), update -> { });
        }
    }

    /** An empty list or table of the reviewed data shows that there are no records, no matter when somebody removed them. */
    @Test
    void theInternalInformationCannotAddRecordsToAReviewedArrayThatIsEmptyByNow() throws Exception {
        ReviewEdit nothing = update -> { };
        var data = Map.<String, Object>of("people", List.of(Map.of("name", "Kim", "ref", 1)));
        for (var reviewed : List.<BaseInputElement<?>>of(list("people", "people", text("name", "Name")), table("people", "name"))) {
            for (var internal : List.<BaseInputElement<?>>of(list("internalPeople", "people", text("internalName", "Interner Name", "name")), withKey(table("internalPeople", "name"), "people"),
                    text("internalPeople", "internalPeople", "people[0].name"))) {
                configuration.internalInformation = group("internal", internal);
                ReviewEdit add = update -> {
                    switch (internal) {
                        case TextInputElement text -> update.putLiteral("internalPeople", "Tom");
                        case TableInputElement table -> addTableRow(update, "internalPeople", Map.of("name", "Tom"));
                        default -> listRows(update, "internalPeople").add(newRow("internalName", "Tom"));
                    }
                };
                ReviewEdit remove = update -> correct(update, "people", List.of());
                for (var isParticipant : List.of(false, true)) {
                    startRounds(data, List.of(reviewed));
                    staffRound(EVENT_REQUEST_CORRECTION, isParticipant ? nothing : remove);
                    participantRound(isParticipant ? remove : nothing);
                    for (var event : List.of(EVENT_REQUEST_CORRECTION, EVENT_ACCEPT, EVENT_REJECT)) {
                        assertStaffStopped(event, add, "people", "Interne Zusatzinformationen › internalPeople");
                    }
                    staffRound(EVENT_ACCEPT, nothing);
                    assertEquals(Map.of("people", List.of()), task.getProcessData());
                }
            }
        }
    }

    /** A locked list or table that is not saved shows reviewed data as well. */
    @Test
    void theInternalInformationCannotChangeWhatALockedReviewedTableShows() throws Exception {
        var data = Map.<String, Object>of("people", List.of(Map.of("name", "Kim", "ref", 1), Map.of("name", "Robin", "ref", 2)));
        configuration.internalInformation = group("internal", list("internalList", "people", text("internalName", "Interner Name", "name"), text("remark", "Vermerk")));
        var edits = Map.<String, ReviewEdit>of(
                "add", update -> listRows(update, "internalList").add(newRow("internalName", "Tom")),
                "remove", update -> listRows(update, "internalList").removeLast(),
                "move", update -> Collections.reverse(listRows(update, "internalList")),
                "rename", update -> listRows(update, "internalList").getFirst().getValues().putLiteral("internalName", "Kimberly"));
        var first = text("first", "Erste Person", "people[0].name");
        for (var people : List.<BaseFormElement>of(computed(table("people", "name"), "$.people.map(person => ({name: person.name}))"), computed(table("people", "name"), "[{name: 'Kim'}]"))) {
            // A correction in another field for the same records changes nothing about it.
            for (var isCorrected : List.of(false, true)) {
                startRounds(data, isCorrected ? List.of(first, people) : List.of(people));
                staffRound(EVENT_REQUEST_CORRECTION, update -> {
                    if (isCorrected) {
                        correct(update, "first", "Kimmy");
                    }
                });
                participantRound(answer -> { });
                for (var edit : edits.entrySet()) {
                    for (var event : List.of(EVENT_REQUEST_CORRECTION, EVENT_ACCEPT)) {
                        assertStaffStopped(event, edit.getValue(), edit.getKey().equals("rename") && isCorrected ? "Erste Person" : "people",
                                "Interne Zusatzinformationen › internalList" + (edit.getKey().equals("rename") ? " › Interner Name" : ""));
                    }
                }
                staffRound(EVENT_ACCEPT, update -> listRows(update, "internalList").getLast().getValues().putLiteral("remark", "Wichtig"));
                assertEquals(json(Map.of("people", List.of(Map.of("name", isCorrected ? "Kimmy" : "Kim", "ref", 1), Map.of("name", "Robin", "ref", 2, "remark", "Wichtig")))), json(task.getProcessData()));
            }
        }
    }

    /** Nobody can edit a computed value, so it must not block the decision. */
    @Test
    void aComputedValueOfTheInternalInformationGivesWayToTheReviewedData() throws Exception {
        ReviewEdit nothing = update -> { };
        var kim = Map.<String, Object>of("name", "Kim", "ref", 1);
        for (var people : List.of(List.of(), List.of(kim))) {
            var data = Map.<String, Object>of("city", "Musterstadt", "people", people);
            for (var reviewed : List.<BaseInputElement<?>>of(list("people", "people", text("name", "Name")), withKey(table("people", "name"), "people"))) {
                for (var column : List.of("name", "code")) {
                    configuration.internalInformation = group("internal", computed(text("computed", "Berechnet", "people[" + people.size() + "]." + column), "'X'"));
                    // It adds no person, but it can belong to one that the reviewed data add.
                    assertSavedAfterRounds(data, data, List.of(reviewed), nothing);
                    var tom = column.equals("name") ? Map.of("name", "Tom") : Map.of("name", "Tom", "code", "X");
                    ReviewEdit add = update -> {
                        if (reviewed instanceof TableInputElement) {
                            addTableRow(update, "people", Map.of("name", "Tom"));
                        } else {
                            editedRows(update, "people").add(newRow("name", "Tom"));
                        }
                    };
                    var expected = withPerson(data, people, people.size(), new HashMap<>(tom));
                    assertSavedAfterRounds(data, expected, List.of(reviewed), add);
                    assertSavedAfterRounds(data, expected, List.of(reviewed), add, nothing, nothing);
                }
                if (!people.isEmpty()) {
                    configuration.internalInformation = group("internal", computed(text("computed", "Berechnet", "people[0].name"), "'X'"));
                    assertSavedAfterRounds(data, Map.of("city", "Musterstadt", "people", List.of()), List.of(reviewed), update -> correct(update, "people", List.of()), nothing, nothing);
                }
            }
            for (var internal : List.<BaseInputElement<?>>of(computed(text("computed", "Berechnet", "people[0].name"), "'X'"), computed(withKey(table("computed", "name"), "people"), "[{name: 'X'}]"))) {
                configuration.internalInformation = group("internal", internal);
                var locked = computed(table("people", "name"), "[{name: 'Kim'}]");
                assertSavedAfterRounds(data, people.isEmpty() ? Map.of("city", "Musterstadt", "people", List.of(Map.of("name", "Kim"))) : data, List.of(locked), nothing);
            }
        }
        // The reviewed field shows that there is no value.
        configuration.internalInformation = group("internal", computed(text("computed", "Berechnet", "note"), "'X'"));
        assertSavedAfterRounds(Map.of("city", "Musterstadt"), Map.of("city", "Musterstadt"), List.of(text("note", "Notiz")), nothing);
        assertSavedAfterRounds(Map.of("city", "Musterstadt"), Map.of("city", "Musterstadt", "note", "Neu"), List.of(text("note", "Notiz")), update -> correct(update, "note", "Neu"));
    }

    /** An empty list or table of the reviewed data shows that there are no records. */
    @Test
    void theInternalInformationCannotAddRecordsToAnEmptyReviewedArray() throws Exception {
        for (var reviewed : List.<BaseInputElement<?>>of(list("people", "people", text("name", "Name")), table("people", "name"))) {
            for (var data : List.of(Map.<String, Object>of("city", "Musterstadt"), Map.<String, Object>of("people", List.of()))) {
                configuration.internalInformation = group("internal", list("internalList", "people", text("internalName", "Interner Name", "name"), text("remark", "Vermerk")));
                startRounds(data, List.of(reviewed));
                ReviewEdit add = update -> listRows(update, "internalList").add(newRow("internalName", "Tom", "remark", "Wichtig"));
                for (var event : List.of(EVENT_REQUEST_CORRECTION, EVENT_ACCEPT)) {
                    assertStaffStopped(event, add, "people", "Interne Zusatzinformationen › internalList");
                }
                staffRound(EVENT_REQUEST_CORRECTION, update -> { });
                participantRound(answer -> correct(answer, "people", reviewed instanceof TableInputElement ? List.of(Map.of("name", "Ada")) : List.of(newRow("name", "Ada"))));
                staffRound(EVENT_ACCEPT, update -> listRows(update, "internalList").getFirst().getValues().putLiteral("remark", "Wichtig"));
                assertEquals(json(Map.of("people", List.of(Map.of("name", "Ada", "remark", "Wichtig")))).get("people"), json(task.getProcessData()).get("people"));
            }
        }
    }

    @Test
    void theInternalInformationCannotClearWhatAnEarlierRoundAdded() throws Exception {
        configuration.internalInformation = group("internal", text("internalNote", "Interne Notiz", "note"), list("internalList", "people", text("internalAge", "Internes Alter", "age")));
        for (var fields : inBothOrders(text("note", "Notiz"), list("list", "people", text("name", "Name"), text("age", "Alter")))) {
            startRounds(Map.of("people", List.of(Map.of("name", "Kim"))), fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> {
                correct(update.putLiteral("internalNote", "Neu"), "note", "Neu");
                correct(listRows(update, "list").getFirst().getValues(), "age", "7");
                listRows(update, "internalList").getFirst().getValues().putLiteral("internalAge", "7");
            });
            participantRound(answer -> { });
            assertStaffStopped(EVENT_ACCEPT, update -> update.putLiteral("internalNote", null), "Notiz", "Interne Zusatzinformationen › Interne Notiz");
            assertStaffStopped(EVENT_ACCEPT, update -> listRows(update, "internalList").getFirst().getValues().putLiteral("internalAge", null),
                    "list › Alter", "Interne Zusatzinformationen › internalList › Internes Alter");
            staffRound(EVENT_ACCEPT, update -> assertEquals("Neu", update.getLiteral("internalNote")));
            assertEquals(json(Map.of("note", "Neu", "people", List.of(Map.of("name", "Kim", "age", "7")))), json(task.getProcessData()));
        }
    }

    /** Tom gets a nickname, but Robin has none. Both lists then show an empty place for Robin. */
    @Test
    void anEmptyPlaceInAnArrayOfSingleValuesStopsNoDecision() throws Exception {
        var people = List.of(Map.<String, Object>of("name", "Kim"), Map.<String, Object>of("name", "Robin"));
        var data = Map.<String, Object>of("people", people, "names", List.of("Kimmy"));
        var nextPeople = List.of(people.getFirst(), people.getLast(), Map.of("name", "Tom"));
        ReviewEdit add = update -> editedRows(update, "joined").add(newRow("joinedName", "Tom", "nickname", "Tommy"));
        for (var fields : inBothOrders(list("joined", null, text("joinedName", "Name", "people[*].name"), text("nickname", "Rufname", "names[*]")), list("list", null, text("item", "Rufname", "names[*]")))) {
            for (var isParticipant : List.of(false, true)) {
                startRounds(data, fields);
                staffRound(EVENT_REQUEST_CORRECTION, isParticipant ? update -> { } : add);
                participantRound(isParticipant ? add : answer -> { });
                var nodeData = json(task.getNodeData());
                staffRound(EVENT_ACCEPT, update -> assertEquals(Arrays.asList("Kimmy", null, "Tommy"), values(update, "list", "item")));
                assertEquals(json(Map.of("people", nextPeople, "names", Arrays.asList("Kimmy", null, "Tommy"))), json(task.getProcessData()));

                startReview(data);
                task.setNodeData(json(nodeData));
                staffRound(EVENT_REJECT, update -> update.putLiteral(choice("request"), "correction_needed").putLiteral(note("request"), "Nicht belegt"));
                assertEquals(ProcessTaskStatus.AwaitingStaff, task.getStatus());

                startReview(data);
                task.setNodeData(json(nodeData));
                staffRound(EVENT_ACCEPT, update -> correct(listRows(update, "joined").get(1).getValues(), "nickname", "Rob"));
                assertEquals(json(Map.of("people", nextPeople, "names", List.of("Kimmy", "Rob", "Tommy"))), json(task.getProcessData()));
            }
        }
    }

    @Test
    void aDefaultForARecordWithAnIndexFollowsItsSourceUntilTheDecision() throws Exception {
        for (var index : List.of(0, 1)) {
            for (var isLocked : List.of(false, true)) {
                var copy = withDefault(text("copy", "Kopie", "people[" + index + "].name"), "name", isLocked);
                var name = text("name", "Name");
                var list = list("list", "people", text("listName", "Name", "name"));
                // A default only finds a source that comes before it.
                for (var fields : List.<List<BaseFormElement>>of(List.of(name, copy), List.of(name, copy, list), List.of(list, name, copy))) {
                    startRounds(Map.of("name", "Ida"), fields);
                    staffRound(EVENT_REQUEST_CORRECTION, update -> { });
                    participantRound(answer -> {
                        assertTrue(DataReviewForm.rowIds(answer.getLiteral("list")).isEmpty(), "Nobody added a record");
                        correct(answer, "name", "Ada");
                    });
                    staffRound(EVENT_ACCEPT, update -> { });
                    assertEquals(json(Map.of("name", "Ada", "people", index == 0 ? List.of(Map.of("name", "Ada")) : List.of(Map.of(), Map.of("name", "Ada")))), json(task.getProcessData()),
                            index + " " + isLocked + " " + fields.stream().map(BaseFormElement::getId).toList());
                }
            }
        }
    }

    /** As long as another field shows the corrected value, it is also saved and needs the agreement. */
    @Test
    void anObjectionMovesToAnotherFieldForTheSameData() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        var kind = text("kind", "Art");
        var firstName = visibleFor(text("firstName", "Vorname", "name"), "kind", "person");
        var shownName = text("shownName", "Anzeigename", "name");
        var hidden = List.<List<BaseFormElement>>of(List.of(kind, firstName, shownName), List.of(kind, shownName, firstName));
        var replaced = List.<BaseFormElement>of(kind, dynamic("details", "[{...element.children[0], id: ctx.effectiveValues.kind === 'person' ? 'firstName' : 'contactName', label: 'Name', destinationKey: 'name'}]",
                text("placeholder", "Platzhalter", null)));
        for (var fields : List.of(hidden.getFirst(), hidden.getLast(), replaced)) {
            var isHidden = hidden.contains(fields);
            var correctedId = isHidden ? "firstName" : "details";
            var nextId = isHidden ? "shownName" : "details";
            // Staff would first have to rate the field that replaces the group.
            for (var isSameTurn : isHidden ? List.of(true, false) : List.of(true)) {
                startRounds(Map.of("kind", "person", "name", "Kim"), fields);
                staffRound(EVENT_REQUEST_CORRECTION, update -> correct(update.putLiteral("firstName", "Kimberly"), correctedId, isHidden ? "Kimberly" : null));
                participantAnswers(answer -> {
                    answer.putLiteral(note(correctedId), "Ich heiße Kim");
                    if (isSameTurn) {
                        answer.putLiteral("kind", "firma").putLiteral(choice("kind"), "changed");
                    }
                });
                if (!isSameTurn) {
                    staffRound(EVENT_REQUEST_CORRECTION, update -> correct(update.putLiteral(choice(nextId), "correction_needed").putLiteral(note(nextId), "Laut Ausweis"), "kind", "firma"));
                    participantAnswers(answer -> answer.putLiteral(choice("kind"), "agreed").putLiteral(note(nextId), "Ich heiße Kim"));
                }
                var accept = staffView().data();
                assertEquals("Kimberly", accept.getLiteral(isHidden ? "shownName" : "contactName"));
                rateOthersCorrect(configuration.dataDefinition.getChildren(), accept);
                assertErrors(staffErrors(EVENT_ACCEPT, accept), choice(nextId));

                // The participant can settle it where the value is now.
                var nodeData = json(task.getNodeData());
                for (var answerChoice : List.of("agreed", "changed")) {
                    task.setNodeData(json(nodeData)).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(json(Map.of("kind", "person", "name", "Kim")));
                    staffRound(EVENT_REQUEST_CORRECTION, update -> update.putLiteral(choice(nextId), "correction_needed").putLiteral(note(nextId), "Laut Ausweis"));
                    assertTrue(options(participantView().layout(), choice(nextId)).contains("agreed"));
                    participantAnswers(answer -> answer.putLiteral(choice(nextId), answerChoice)
                            .putLiteral(isHidden ? "shownName" : "contactName", answerChoice.equals("changed") ? "Kimba" : "Kimberly"));
                    staffRound(EVENT_ACCEPT, update -> { });
                    assertEquals(Map.of("kind", "firma", "name", answerChoice.equals("agreed") ? "Kimberly" : "Kimba"), task.getProcessData());
                }
            }
        }
    }

    /** The records stay changed as long as the form shows anything in their array, so a field for it has to ask for the consent. */
    @Test
    void aDisputedChangeOfTheRecordsMovesToAFieldForTheSameArray() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        var kim = Map.<String, Object>of("name", "Kim", "ref", 1);
        var robin = Map.<String, Object>of("name", "Robin", "ref", 2);
        var changes = Map.<String, ReviewEdit>of(
                "add", update -> editedRows(update, "people").add(newRow("name", "Tom", "age", "7")),
                "remove", update -> editedRows(update, "people").removeFirst(),
                "move", update -> Collections.reverse(editedRows(update, "people")));
        for (var key : List.of("people[0].name", "people[1].name", "people[*].status")) {
            for (var fields : inBothOrders(text("fixed", "Feste Angabe", key), visibleFor(list("people", "people", text("name", "Name"), text("age", "Alter")), "kind", "person"))) {
                var form = Stream.concat(Stream.of(text("kind", "Art")), fields.stream()).toList();
                for (var change : changes.entrySet()) {
                    for (var isSameTurn : List.of(true, false)) {
                        var name = key + " " + change.getKey() + " " + isSameTurn;
                        startRounds(Map.of("kind", "person", "people", List.of(kim, robin)), form);
                        staffRound(EVENT_REQUEST_CORRECTION, change.getValue());
                        participantAnswers(answer -> {
                            answer.putLiteral(note("people"), "Das stimmt nicht");
                            if (isSameTurn) {
                                answer.putLiteral("kind", "firma").putLiteral(choice("kind"), "changed");
                            }
                        });
                        ReviewEdit presentAgain = update -> update.putLiteral(choice("fixed"), "correction_needed").putLiteral(note("fixed"), "Laut Register");
                        if (!isSameTurn) {
                            staffRound(EVENT_REQUEST_CORRECTION, update -> presentAgain.apply(correct(update, "kind", "firma")));
                            participantAnswers(answer -> answer.putLiteral(choice("kind"), "agreed").putLiteral(note("fixed"), "Das stimmt nicht"));
                        }
                        var accept = staffView().data();
                        rateOthersCorrect(configuration.dataDefinition.getChildren(), accept);
                        assertErrors(staffErrors(EVENT_ACCEPT, accept), choice("fixed"));

                        staffRound(EVENT_REQUEST_CORRECTION, presentAgain);
                        participantAnswers(answer -> answer.putLiteral(choice("fixed"), "agreed"));
                        staffRound(EVENT_ACCEPT, update -> { });
                        // The new record also keeps the values that the form no longer shows.
                        var people = switch (change.getKey()) {
                            case "add" -> List.of(kim, robin, Map.of("name", "Tom", "age", "7"));
                            case "remove" -> List.of(robin);
                            default -> List.of(robin, kim);
                        };
                        assertEquals(json(Map.of("kind", "firma", "people", people)), json(task.getProcessData()), name);
                    }
                }
            }
        }
    }

    /** The table only shows the order and the names, so what else the hidden list changed is not saved. That is no answer to what is still saved. */
    @Test
    void hidingAListIsNoAnswerToItsCorrection() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        var kim = Map.of("name", "Kim");
        var robin = Map.of("name", "Robin");
        var pets = List.of(Map.of("pet", "Hund"), Map.of("pet", "Katze"));
        for (var fields : inBothOrders(visibleFor(list("both", null, text("firstName", "Name", "people[*].name"), text("city", "Ort", "people[*].city"), text("pet", "Tier", "pets[*].pet")), "kind", "person"),
                visibleFor(table("people", "name"), "kind", "firma"))) {
            for (var start : List.of("person", "firma")) {
                startRounds(Map.of("kind", start, "people", List.of(kim, robin), "pets", pets), Stream.concat(Stream.of(text("kind", "Art")), fields.stream()).toList());
                staffRound(EVENT_REQUEST_CORRECTION, update -> {
                    // If the list only appears in this turn, each of its rows counts as corrected.
                    Collections.reverse(editedRows(start.equals("person") ? update : correct(update, "kind", "person"), "both"));
                    listRows(update, "both").forEach(row -> correct(row.getValues(), "city", "Musterstadt"));
                });
                participantAnswers(answer -> answer.putLiteral("kind", "firma").putLiteral(choice("kind"), "changed"));
                var accept = staffView().data();
                rateOthersCorrect(configuration.dataDefinition.getChildren(), accept);
                assertErrors(staffErrors(EVENT_ACCEPT, accept), choice("people"));

                staffRound(EVENT_REQUEST_CORRECTION, update -> update.putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Laut Register"));
                participantAnswers(answer -> answer.putLiteral(choice("people"), "agreed"));
                staffRound(EVENT_ACCEPT, update -> { });
                assertEquals(json(Map.of("kind", "firma", "people", List.of(robin, kim), "pets", pets)), json(task.getProcessData()), start);
            }
        }
    }

    /** The record moved, and the fixed list shows the jobs of another person. The correction is still saved, so it still needs the consent. */
    @Test
    void aDisputedCorrectionInARowStaysOpenWhenItsListShowsAnotherRecord() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        for (var robin : List.of(Map.<String, Object>of("name", "Robin", "jobs", List.of(Map.of("title", "Lehrer"))), Map.<String, Object>of("name", "Robin"))) {
            for (var fields : inBothOrders(list("people", "people", text("name", "Name")), list("jobs", "people[0].jobs", text("title", "Titel")))) {
                startRounds(Map.of("people", List.of(Map.of("name", "Kim", "jobs", List.of(Map.of("title", "Arzt"), Map.of("title", "Koch"))), robin)), fields);
                staffRound(EVENT_REQUEST_CORRECTION, update -> correct(listRows(update, "jobs").getLast().getValues(), "title", "Köchin"));
                participantAnswers(answer -> {
                    listRows(answer, "jobs").getLast().getValues().putLiteral(note("title"), "Das stimmt nicht");
                    Collections.reverse(listRows(answer.putLiteral(choice("people"), "changed"), "people"));
                });
                var accept = staffView().data();
                assertEquals(robin.containsKey("jobs") ? List.of("Lehrer") : List.of(), values(accept, "jobs", "title"));
                rateOthersCorrect(configuration.dataDefinition.getChildren(), accept);
                var errors = assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, accept).getDetails()).getElementStates();
                assertTrue(errors.get(choice("jobs")).getError().contains("nicht zugestimmt"));

                staffRound(EVENT_REQUEST_CORRECTION, update -> update.putLiteral(choice("jobs"), "correction_needed").putLiteral(note("jobs"), "Laut Vertrag"));
                participantAnswers(answer -> answer.putLiteral(choice("jobs"), "agreed"));
                staffRound(EVENT_ACCEPT, update -> { });
                assertEquals(json(Map.of("people", List.of(robin, Map.of("name", "Kim", "jobs", List.of(Map.of("title", "Arzt"), Map.of("title", "Köchin")))))), json(task.getProcessData()));
            }
        }
    }

    /** Nobody asks the participant about the internal information, so it must not keep what they disputed. */
    @Test
    void theInternalInformationDoesNotKeepADisputedCorrection() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        var kim = Map.<String, Object>of("name", "Kim", "ref", 1);
        ReviewEdit hide = update -> correct(update, "kind", "firma");
        ReviewEdit agree = answer -> answer.putLiteral(choice("kind"), "agreed");
        for (var isHiddenLater : List.of(true, false)) {
            for (var id : List.of("firstName", "listName", "people")) {
                var isField = id.equals("firstName");
                configuration.internalInformation = group("internal", list("internalList", "people", text("internalName", "Interner Name", "name"), text("remark", "Vermerk")),
                        text("internalFirst", "Erste Person", "people[0].name"));
                startRounds(Map.of("kind", "person", "people", List.of(kim)), List.of(text("kind", "Art"),
                        visibleFor(isField ? text("firstName", "Vorname", "people[0].name") : list("people", "people", text("listName", "Name", "name")), "kind", "person")));
                staffRound(EVENT_REQUEST_CORRECTION, update -> {
                    switch (id) {
                        case "firstName" -> correct(update, "firstName", "Kimberly");
                        case "listName" -> correct(listRows(update, "people").getFirst().getValues(), "listName", "Kimberly");
                        default -> editedRows(update, "people").addFirst(newRow("listName", "Tom"));
                    }
                });
                ReviewEdit object = answer -> (id.equals("listName") ? listRows(answer, "people").getFirst().getValues() : answer).putLiteral(note(id), "Das stimmt nicht");
                participantAnswers(object);
                assertEquals(id.equals("people") ? "Tom" : "Kimberly", staffView().data().getLiteral("internalFirst"));
                staffRound(EVENT_REQUEST_CORRECTION, hide);
                participantAnswers(isHiddenLater ? agree : answer -> answer.putLiteral("kind", "person").putLiteral(choice("kind"), "changed"));
                staffRound(EVENT_ACCEPT, update -> assertEquals("Kim", update.getLiteral("internalFirst")));
                assertEquals(json(Map.of("kind", isHiddenLater ? "firma" : "person", "people", List.of(kim))), json(task.getProcessData()), id);
            }
        }

        // An edit in the internal information of a record that is gone with the list would get lost. All others stay.
        configuration.internalInformation = group("internal", list("internalList", "people", text("internalName", "Interner Name", "name"), text("remark", "Vermerk")));
        startRounds(Map.of("kind", "person", "people", List.of(kim)), List.of(text("kind", "Art"), visibleFor(list("people", "people", text("listName", "Name", "name")), "kind", "person")));
        staffRound(EVENT_REQUEST_CORRECTION, update -> editedRows(update, "people").addFirst(newRow("listName", "Tom")));
        participantAnswers(answer -> answer.putLiteral(note("people"), "Das stimmt nicht"));
        var nodeData = json(task.getNodeData());
        assertStaffStopped(EVENT_REQUEST_CORRECTION, update -> listRows(correct(update, "kind", "firma"), "internalList").getFirst().getValues().putLiteral("remark", "Wichtig"),
                "Interne Zusatzinformationen › internalList › Vermerk");
        var edits = Map.<String, ReviewEdit>of(
                "remark", update -> listRows(update, "internalList").getLast().getValues().putLiteral("remark", "Wichtig"),
                "add", update -> listRows(update, "internalList").add(newRow("internalName", "Ada")),
                "remove", update -> listRows(update, "internalList").removeLast());
        for (var edit : edits.entrySet()) {
            startReview(Map.of("kind", "person", "people", List.of(kim)));
            task.setNodeData(json(nodeData));
            staffRound(EVENT_REQUEST_CORRECTION, update -> edit.getValue().apply(correct(update, "kind", "firma")));
            participantAnswers(agree);
            staffRound(EVENT_ACCEPT, update -> { });
            var people = switch (edit.getKey()) {
                case "remark" -> List.of(Map.of("name", "Kim", "ref", 1, "remark", "Wichtig"));
                case "add" -> List.of(kim, Map.of("name", "Ada"));
                default -> List.of();
            };
            assertEquals(json(Map.of("kind", "firma", "people", people)), json(task.getProcessData()), edit.getKey());
        }
    }

    /** The ID of a row comes from the browser. It must neither look like something else in the stored review nor like another record. */
    @Test
    void onlyAUuidNamesANewRecord() throws Exception {
        var table = table("table", "firstName");
        table.setDestinationKey("children");
        var data = Map.<String, Object>of("name", "Ida", "children", List.of(child("Kim", 1)));
        for (var fields : inBothOrders(text("name", "Name"), list("list", "children", text("firstName", "Vorname")), table)) {
            startRounds(data, fields);
            staffRound(EVENT_REQUEST_CORRECTION, update -> { });
            var nodeData = json(task.getNodeData());
            for (var id : List.of("*", "0", "1", "+1", "#0", "", "abc", "[\"name\"],\"value\":\"XXXXXXXXXXXXXXXXXX", "019B4A00-0000-7000-8000-000000000001")) {
                var view = participantView();
                var inList = view.data();
                editedRows(inList, "list").add(newRow("firstName", "Neu").setId(id));
                var inTable = view.data();
                tableRows(inTable, "table").add(new HashMap<>(Map.of("firstName", "Neu", TableInputElement.RECORD_KEY, "/children/" + id)));
                correct(inTable, "table", inTable.getLiteral("table"));
                for (var answer : Map.of("list", inList, "table", inTable).entrySet()) {
                    answerOthers(configuration.dataDefinition.getChildren(), answer.getValue());
                    var error = participantErrors(view, answer.getValue());
                    assertNotNull(error, answer.getKey() + " " + id);
                    var message = assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates().get(answer.getKey()).getError();
                    assertTrue(message.startsWith("Die Datensätze konnten nicht zugeordnet werden"), id + " " + message);
                }
            }
            assertEquals(nodeData, json(task.getNodeData()));
        }

        // The same applies to staff. Nobody rates the internal information, so the error belongs to its list.
        configuration.internalInformation = group("internal", list("internalList", "children", text("internalName", "Interner Name", "firstName")));
        startRounds(data, List.of(list("list", "children", text("firstName", "Vorname"))));
        for (var listId : List.of("list", "internalList")) {
            var update = staffView().data();
            editedRows(update, listId).add(newRow().setId("*"));
            rateOthersCorrect(configuration.dataDefinition.getChildren(), update);
            var message = assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, update).getDetails()).getElementStates().get(listId).getError();
            assertTrue(message.startsWith("Die Datensätze konnten nicht zugeordnet werden"), listId + " " + message);
        }
    }

    /** Several fields can add the same record. Its rows then get the same ID, but a text with this ID stays as it is. */
    @Test
    void theIdOfARowIsNotReplacedInTexts() throws Exception {
        for (var fields : listsOfTheSameChildren()) {
            var ids = List.of("019b4a00-0000-7000-8000-000000000001", "019b4a00-0000-7000-8000-000000000002");
            startRounds(Map.of("children", List.of(child("Kim", 1))), Stream.concat(fields.stream(), Stream.of(text("name", "Name"))).toList());
            staffRound(EVENT_REQUEST_CORRECTION, update -> correct(update, "name", String.join(" ", ids)).putLiteral(note("name"), String.join(" ", ids)));
            participantRound(answer -> {
                editedRows(answer, "first").add(newRow("firstName", "Tom").setId(ids.getFirst()));
                editedRows(answer, "second").add(newRow("otherName", "Tom").setId(ids.getLast()));
            });
            var notes = DataReviewState.from(task.getNodeData()).history().stream().filter(entry -> entry.elementId().equals("name")).map(DataReviewState.Entry::note).toList();
            assertEquals(List.of(String.join(" ", ids)), notes);
            staffRound(EVENT_ACCEPT, update -> {
                assertEquals(rowIds(update, "first").getLast(), rowIds(update, "second").getLast());
                assertEquals(String.join(" ", ids), update.getLiteral("name"));
            });
            assertEquals(json(Map.of("name", String.join(" ", ids), "children", List.of(child("Kim", 1), Map.of("firstName", "Tom")))), json(task.getProcessData()));
        }
    }

    /** A record can contain more than the form shows, for example an internal note or a key of another system. */
    @Test
    void dataThatTheFormDoesNotShowStayOnTheServer() throws Exception {
        var notes = table("notes", "note");
        notes.setDestinationKey("children");
        notes.getFields().getFirst().setOptional(true);
        configuration.internalInformation = group("internal", notes);
        var period = new DateRangeInputElement();
        period.setId("period");
        period.setLabel("Zeitraum");
        period.setDestinationKey("period");
        Object contact = Map.of("phone", "geheim-5");
        startRounds(Map.of(
                "children", List.of(Map.of("firstName", "Kim", "ref", "geheim-1", "note", "geheim-2", "pets", List.of(Map.of("petName", "Bello", "chip", "geheim-3"))),
                        Map.of("firstName", "Robin", "ref", "geheim-4", "contact", contact)),
                "period", Map.of("start", "2026-01-01", "end", "2026-01-31", "ref", "geheim-6"),
                "other", Map.of("key", "geheim-7")), List.of(
                table("children", "firstName"), table("contacts", "contact"), period, table("other", "key"), list("otherList", "other", text("value", "Wert", "key")),
                list("rows", "children", text("rowName", "Name", "firstName"), table("pets", "petName"))));
        var contacts = element(configuration.dataDefinition, "contacts", TableInputElement.class);
        contacts.setDestinationKey("children");
        contacts.getFields().getFirst().setOptional(true);
        var staff = JsonMapperFactory.getInstance().writeValueAsString(staffView().data());
        assertTrue(staff.contains("geheim-2"), "Staff see the note");
        Stream.of(1, 3, 4, 5, 6, 7).forEach(secret -> assertFalse(staff.contains("geheim-" + secret), staff));

        staffRound(EVENT_REQUEST_CORRECTION, update -> {
            tableRows(update, "children").getFirst().put("firstName", "Kimberly");
            correct(update, "children", update.getLiteral("children"));
            tableRows(update, "notes").getLast().put("note", "geheim-8");
        });
        var view = participantView();
        var answer = view.data();
        assertEquals("Kimberly", tableRows(answer, "children").getFirst().get("firstName"));
        var shown = new ArrayList<Object>(List.of(view.data(), view.layout(), view.trustedData(), deriveLikeTheController(view, answer.clone())));
        // A rejected submission returns the derived values as well.
        shown.add(participantErrors(view, answer.clone()).getDetails());
        shown.forEach(response -> assertFalse(JsonMapperFactory.getInstance().writeValueAsString(response).contains("geheim"), response.toString()));
        participantRound(other -> {
            var row = tableRows(other, "children").getLast();
            row.put("firstName", "Robyn");
            // The table does not have this column.
            row.put("note", "Eingeschleust");
            correct(other, "children", other.getLiteral("children"));
        });
        var history = JsonMapperFactory.getInstance().writeValueAsString(frame(staffView().layout(), "children").getHistory());
        assertTrue(history.contains("Robyn") && !history.contains("geheim"), history);

        staffRound(EVENT_ACCEPT, update -> { });
        assertEquals(json(Map.of(
                "children", List.of(Map.of("firstName", "Kimberly", "ref", "geheim-1", "note", "geheim-2", "pets", List.of(Map.of("petName", "Bello", "chip", "geheim-3"))),
                        Map.of("firstName", "Robyn", "ref", "geheim-4", "note", "geheim-8", "contact", contact)),
                "period", Map.of("start", "2026-01-01", "end", "2026-01-31", "ref", "geheim-6"),
                "other", Map.of("key", "geheim-7"))), json(task.getProcessData()));
    }

    /** An edit would replace data that the field does not show. */
    @Test
    void aFieldForDataOfAnotherKindCannotReplaceThem() throws Exception {
        var data = Map.<String, Object>of("object", Map.of("name", "Ida"), "mixed", List.of(Map.of("name", "Ida"), "Kim"), "people", List.of(Map.of("pets", List.of(Map.of("name", "Bello", "chip", 1)))));
        for (var key : List.of("object", "mixed", "people[*].pets")) {
            var table = table("field", "name");
            table.setDestinationKey(key);
            for (var field : key.equals("mixed") ? List.<BaseFormElement>of(table) : List.of(table, list("field", key, text("name", "Name")))) {
                assertAccepted(data, data, update -> { }, field);
                configuration.dataDefinition = group("data", field);
                startReview(data);
                var update = staffView().data();
                correct(update, "field", field instanceof TableInputElement ? List.of(Map.of("name", "Neu")) : List.of(newRow("name", "Neu")));
                rateOthersCorrect(configuration.dataDefinition.getChildren(), update);
                var message = assertThrows(ResponseException.class, () -> staffEvent(EVENT_ACCEPT, update), key).getMessage();
                assertTrue(message.contains("„" + field.getId() + "“ lassen sich nicht speichern"), message);
                assertEquals(json(data), json(task.getProcessData()));
            }
        }
    }

    /** Before the review stored its changes, the values of the last hand-over were all that was left of them. */
    @Test
    void aReviewFromAnEarlierVersionStopsInsteadOfLosingItsCorrections() throws Exception {
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Laut Register")
                .putLiteral("city", "Neustadt").putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")));
        var nodeData = new HashMap<>(task.getNodeData());
        assertNotNull(nodeData.remove("changes"));
        // Proposals had another name for their parts.
        nodeData.put("proposals", json(JsonMapperFactory.getInstance().readValue(JsonMapperFactory.getInstance().writeValueAsString(nodeData.get("proposals")).replace("openParts", "parts"), Map.class)));
        task.setNodeData(nodeData);

        var view = participantView();
        assertEquals(List.of(), view.events());
        assertTrue(element(view.layout(), "data-review-receipt", AlertContentElement.class).getText().contains("früheren Version"));
        assertEquals(new AuthoredElementValues(), view.data());
        deriveLikeTheController(view, view.data());
        var earlierTab = new AuthoredElementValues().putLiteral(REVISION, "1").putLiteral("name", "Ida Muster");
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseException.class,
                () -> node.prepareCustomerTaskViewDerivation(participantContext(), earlierTab, new ElementDerivationOptions())).getStatus());

        task.setStatus(ProcessTaskStatus.AwaitingStaff);
        var staff = staffView();
        assertEquals(List.of(EVENT_DISCARD), staff.events().stream().map(TaskViewEvent::event).toList());
        assertTrue(element(staff.layout(), "data-review-outdated", AlertContentElement.class).getText().contains("erneut aus"));
        for (var event : List.of(EVENT_ACCEPT, EVENT_REJECT, EVENT_REQUEST_CORRECTION)) {
            assertThrows(IllegalStateException.class, () -> node.onEventFromStaffTaskView(staffContext(), staff.data(), event), event);
        }
        // Only a failed task can start again.
        var failure = assertThrows(ProcessNodeExecutionExceptionTaskInvalidated.class, () -> staffEvent(EVENT_DISCARD, staff.data()));
        assertTrue(failure.getMessage().contains("erneut aus") && failure.getHistoryMessage().contains("früheren Version"));
        assertEquals("Ida Mustr", task.getProcessData().get("name"));

        // A review that is already completed keeps its summary.
        assertTrue(node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "rejected")).contains("endgültig abgelehnt"));
    }

    @Test
    void draftsAndPreparedRequestsFromAnEarlierVersionAreDiscarded() throws Exception {
        staffSave(staffView().data().putLiteral(choice("name"), "correct"));
        assertEquals("correct", staffView().data().getLiteral(choice("name")));
        task.setRuntimeData(Map.of(STAFF_TASK_VIEW_DATA_RUNTIME_KEY, draft().putLiteral(REVISION, "1")));
        assertNull(staffView().data().getLiteral(choice("name")));

        useManualMessage();
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
        var request = new HashMap<>(task.getRuntimeData());
        assertEquals(List.of(EVENT_SEND_MESSAGE, EVENT_BACK_TO_REVIEW), staffView().events().stream().map(TaskViewEvent::event).toList());
        request.put("dataReviewRequest", new AuthoredElementValues().putLiteral(REVISION, "1").putLiteral(choice("city"), "correction_needed"));
        task.setRuntimeData(request);
        var view = staffView();
        assertEquals(EVENT_ACCEPT, view.events().getFirst().event());
        assertNull(view.data().getLiteral(choice("city")));
        staffEvent(EVENT_ACCEPT, othersCorrect(view.data()));
        assertEquals("accepted", task.getNodeData().get("decision"));
    }

    private static List<String> rowIds(AuthoredElementValues data, String id) {
        return listRows(data, id).stream().map(ReplicatingContainerLayoutElementValue::getId).toList();
    }

    private static List<Object> values(AuthoredElementValues data, String id, String field) {
        return listRows(data, id).stream().map(row -> row.getValues().getLiteral(field)).toList();
    }

    /** Somebody edits, somebody else reviews, and staff decide. */
    private enum Course {
        /** Staff edit and decide at once. */
        Direct,
        /** The same with the fields in another order. */
        Reversed,
        /** Staff edit, and the participant leaves everything as it is. */
        HandedOver,
        /** The participant makes the same edits. */
        ByParticipant,
        /** Staff, the participant and staff again edit one field after the other. */
        Spread,
        /** Nobody edits anything in any round. */
        Unedited
    }

    /**
     * Applies random edits to fields that share data, and compares the complete data with what the edits have to result in.
     * A review has to keep every record and value that nobody removed or edited, or to reject edits that contradict each
     * other without changing anything. The result must neither depend on the order of the fields nor on the rounds.
     */
    @Test
    void randomEditsInFieldsThatShareDataLoseNothing() throws Exception {
        var problems = new ArrayList<String>();
        var acceptedCounts = new EnumMap<Course, Integer>(Course.class);
        var count = 20;
        for (var seed = 0; seed < count; seed++) {
            Object direct = null;
            for (var course : Course.values()) {
                // Participants cannot make the same edits if some of them are internal.
                if (course == Course.ByParticipant && isInternal(seed)) {
                    continue;
                }
                var edits = new SharedListEdits(seed);
                var result = reviewRandomly(seed, course, edits, problems);
                direct = course == Course.Direct ? result : direct;
                if (course != Course.Spread && course != Course.Unedited && !result.equals(direct)) {
                    problems.add(name(seed, course, edits) + result + " instead of " + direct);
                }
                acceptedCounts.merge(course, result instanceof Map ? 1 : 0, Integer::sum);
            }
        }
        assertEquals("", String.join("\n", problems));
        assertEquals(count, acceptedCounts.get(Course.Unedited));
        // Most of the others contain two contradicting edits.
        assertTrue(acceptedCounts.get(Course.Direct) > count / 3 && acceptedCounts.get(Course.Spread) > count / 2, acceptedCounts.toString());
    }

    private static boolean isInternal(long seed) {
        return seed % 4 == 1;
    }

    private static String name(long seed, Course course, SharedListEdits edits) {
        return "Seed " + seed + " " + course + ", " + edits;
    }

    /** @return the process data after the decision, or the message that stopped it */
    private Object reviewRandomly(long seed, Course course, SharedListEdits edits, List<String> problems) throws Exception {
        var fields = edits.randomFields();
        var internal = isInternal(seed) ? fields.get(1) : null;
        var reviewed = new ArrayList<>(fields);
        reviewed.remove(internal);
        // A group rates a list as a whole.
        var group = seed % 3 == 0 ? reviewed.getFirst() : null;
        if (group != null) {
            reviewed.set(0, dynamic("firstGroup", "element.children", group));
        }
        if (course == Course.Reversed) {
            Collections.reverse(reviewed);
        }
        // Another array appears with the other mode. A structure only sees the values of the fields before it.
        var mode = reviewed.stream().map(BaseElement::getId).toList().indexOf("mode");
        if (mode >= 0) {
            reviewed.add(mode + 1, dynamic("switch", "[{...element.children[0], children: [{...element.children[0].children[0], destinationKey: ctx.effectiveValues.mode === 'addresses' ? 'addresses[*].city' : 'people[*].age'}]}]",
                    list("switched", null, text("switchedText", "Wert", null))));
        }
        configuration.internalInformation = internal == null ? null : group("internal", internal);
        startRounds(SharedListEdits.data(), reviewed);

        var roundCount = switch (course) {
            case Direct, Reversed -> 1;
            case HandedOver, ByParticipant, Spread -> 3;
            case Unedited -> 5;
        };
        for (var round = 1; ; round++) {
            var isStaff = round % 2 == 1;
            var isDecision = round == roundCount;
            var view = isStaff ? null : participantView();
            var update = isStaff ? staffView().data() : view.data();
            var editRound = course == Course.ByParticipant ? 2 : 1;
            edits.startTurn(course == Course.Spread || course != Course.Unedited && round == editRound);
            for (var field : fields) {
                var isActive = switch (course) {
                    case Direct, Reversed, HandedOver, ByParticipant -> round == editRound;
                    case Spread -> fields.indexOf(field) == round - 1 && (isStaff || field != internal);
                    case Unedited -> false;
                };
                var isEdited = edits.edit(field, update, isActive);
                if (field == group) {
                    SharedListEdits.rate(update, configuration.dataDefinition.getChildren().stream().filter(other -> other.getId().equals("firstGroup")).findFirst().orElseThrow(), isEdited);
                }
            }
            var name = name(seed, course, edits);
            if (!isStaff) {
                requireNothingHidden(problems, name, view.layout(), view.data(), deriveLikeTheController(view, update.clone()));
            }
            var nodeData = json(task.getNodeData());
            try {
                if (!isStaff) {
                    answerOthers(configuration.dataDefinition.getChildren(), update);
                    submitRandomEdits(update, () -> participantEvent(view, update));
                } else if (isDecision) {
                    return decideRandomly(edits, update, problems, name);
                } else {
                    update.putLiteral(choice("request"), "correction_needed").putLiteral(note("request"), "Bitte prüfen");
                    submitRandomEdits(update, () -> staffEvent(EVENT_REQUEST_CORRECTION, update));
                }
            } catch (ResponseException e) {
                if (!e.getMessage().contains("lassen sich nicht zusammen speichern") || !json(SharedListEdits.data()).equals(task.getProcessData()) || !nodeData.equals(json(task.getNodeData()))) {
                    problems.add(name + e.getMessage());
                }
                return "stopped";
            }
        }
    }

    /** Both decisions save the same data, which are the complete data with the edits. */
    private Map<String, Object> decideRandomly(SharedListEdits edits, AuthoredElementValues update, List<String> problems, String name) throws Exception {
        var nodeData = task.getNodeData();
        var runtimeData = task.getRuntimeData();
        var rejection = update.clone().putLiteral(choice("request"), "correction_needed").putLiteral(note("request"), "Fehlt");
        submitRandomEdits(rejection, () -> staffEvent(EVENT_REJECT, rejection));
        var rejected = json(task.getProcessData());
        task.setNodeData(nodeData).setRuntimeData(runtimeData).setProcessData(json(SharedListEdits.data()));
        submitRandomEdits(update, () -> staffEvent(EVENT_ACCEPT, update));
        var accepted = json(task.getProcessData());
        edits.findProblems(accepted).forEach(problem -> problems.add(name + problem + " in " + accepted));
        // The history also stores the original values with their IDs, but only shows the texts.
        var shown = DataReviewState.from(task.getNodeData()).history().stream().flatMap(entry -> entry.changes().stream()).map(change -> change.oldText() + change.newText());
        if (Stream.concat(Stream.of(task.getNodeData().get("data").toString()), shown).anyMatch(text -> text.contains(TableInputElement.RECORD_KEY))) {
            problems.add(name + "shows internal keys");
        }
        if (!accepted.equals(rejected)) {
            problems.add(name + "rejected with " + rejected + ", accepted with " + accepted);
        }
        return accepted;
    }

    /** The first attempt fails if another array appeared. The form then shows it. */
    private void submitRandomEdits(AuthoredElementValues update, Executable event) throws Exception {
        for (var attempt = 1; ; attempt++) {
            try {
                rateOthersCorrect(configuration.dataDefinition.getChildren(), update);
                event.execute();
                return;
            } catch (ResponseException e) {
                if (attempt > 1 || !e.getMessage().contains("jetzt andere Daten")) {
                    throw e;
                }
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static void requireNothingHidden(List<String> problems, String name, Object... responses) {
        for (var response : responses) {
            if (JsonMapperFactory.getInstance().writeValueAsString(response).contains(SharedListEdits.HIDDEN)) {
                problems.add(name + "shows hidden data");
            }
        }
    }

    private static List<Map<?, ?>> withoutEmptyValues(Object records) {
        return ((List<?>) records).stream().<Map<?, ?>>map(item -> {
            var copy = new HashMap<Object, Object>(item == null ? Map.of() : (Map<?, ?>) item);
            copy.values().removeAll(Collections.singleton(null));
            return copy;
        }).toList();
    }

    private static List<ReplicatingContainerLayoutElementValue> addressRows(AuthoredElementValues data) {
        var rows = ReplicatingContainerLayoutElement._formatValue(data.getLiteral("addresses"));
        data.putLiteral("addresses", rows);
        return rows;
    }

    @Test
    void rowsWithoutAValueLeaveNoGapsInArrays() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        rows.setChildren(List.of(text("name", "Name", "people[*].name"), text("street", "Straße", "addresses[*].street")));
        configuration.dataDefinition = group("data", rows);
        task.setProcessData(new HashMap<>(Map.of(
                "people", List.of(Map.of("name", "Ada"), Map.of("name", "Kim"), Map.of("name", "Robin")),
                "addresses", List.of(Map.of("street", "Weg 1")))));
        var update = staffView().data().putLiteral(choice("children"), "correct");
        rows(update).forEach(row -> List.of("name", "street").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
        putInRow(update, 1, "name", null);
        putInRow(update, 2, "street", "Weg 3");
        Map.of(1, "name", 2, "street").forEach((index, id) -> {
            putInRow(update, index, choice(id), "corrected");
            putInRow(update, index, note(id), "Laut Register");
        });
        staffEvent(EVENT_ACCEPT, update);

        // Scripts read the fields of each record, so an array must not contain null instead of a record.
        var people = List.of(Map.of("name", "Ada"), Collections.singletonMap("name", null), Map.of("name", "Robin"));
        var addresses = List.of(Map.of("street", "Weg 1"), Map.of(), Map.of("street", "Weg 3"));
        assertEquals(Map.of("people", people, "addresses", addresses), task.getProcessData());
        assertEquals(Map.of("people", people, "addresses", addresses), task.getNodeData().get("data"));
    }

    @Test
    void ratingsAndHistoryStayWithTheirRow() throws Exception {
        useChildren();
        var update = staffView().data().putLiteral(choice("name"), "correct")
                .putLiteral(choice("children"), "correction_needed").putLiteral(note("children"), "Ein Kind zu viel");
        putInRow(update, 0, choice("firstName"), "correct");
        putInRow(update, 1, choice("firstName"), "correction_needed");
        putInRow(update, 1, note("firstName"), "Schreibweise?");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        var view = participantView();
        var input = view.data().putLiteral(choice("children"), "changed");
        rows(input).removeFirst();
        putInRow(input, 0, choice("firstName"), "kept");
        putInRow(input, 0, note("firstName"), "Stimmt so");
        participantEvent(view, input);

        var staff = staffView();
        var row = deriveStaffInputs(staff, staff.data()).getElementStates().get("children").getSubStates().getFirst().getStates();
        var frame = assertInstanceOf(ReviewFrameLayoutElement.class, row.get(choice("firstName")).getOverride());
        assertEquals("Stimmt so", frame.getParticipantComment());
        assertNull(frame(staff.layout(), "children").getParticipantComment());
        assertEquals("Stimmt so", frame.getHistory().getFirst().comment());
        assertEquals("Schreibweise?", frame.getHistory().getLast().comment());
        var changes = frame(staff.layout(), "children").getHistory().getFirst().changes();
        assertEquals(1, changes.size());
        assertEquals("Datensatz 1 entfernt", changes.getFirst().label());
        assertEquals("Vorname: Kim", changes.getFirst().before());
        assertNull(changes.getFirst().after());
        assertTrue(row.get("firstName").getDisabled(), "The remaining row is locked until staff choose to correct it");
    }

    @Test
    void ratesTheRowsThatADefaultSupplies() throws Exception {
        useDefaultRow(new NoCodeStaticValue(List.of(Map.of("firstName", "Ada"))));
        var update = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
        showDerivedRows(update);
        putInRow(update, 0, choice("firstName"), "correct");
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of(Map.of("firstName", "Ada")), task.getProcessData().get("children"));

        // Staff can also correct a single field of the row, or rate it with the remaining fields.
        useDefaultRow(new NoCodeStaticValue(List.of(Map.of("firstName", "Ada"))));
        task.setNodeData(Map.of());
        assertTrue(deriveStaffInputs(staffView(), update).getElementStates().get("children").getSubStates().getFirst().getStates()
                .get("firstName").getDisabled(), "The row is locked like one from the process data");
        putInRow(update, 0, "firstName", "Adele");
        putInRow(update, 0, choice("firstName"), "corrected");
        putInRow(update, 0, note("firstName"), "Voller Vorname");
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of(Map.of("firstName", "Adele")), task.getProcessData().get("children"));
        assertEquals("Ada", DataReviewState.from(task.getNodeData()).history().stream()
                .filter(entry -> entry.action() == DataReviewState.Action.Corrected).findFirst().orElseThrow().changes().getFirst().oldValue());

        useDefaultRow(new NoCodeStaticValue(List.of(Map.of("firstName", "Ada"))));
        task.setNodeData(Map.of());
        staffEvent(EVENT_CONFIRM_REMAINING, staffView().data());
        staffEvent(EVENT_ACCEPT, staffView().data());
        assertEquals(List.of(Map.of("firstName", "Ada")), task.getProcessData().get("children"));
    }

    @Test
    void defaultRowsFollowACorrection() throws Exception {
        usePeople("Ada");
        var update = rateDerivedRows(staffView().data(), "correct");
        correctPeople(update, "Adele");

        assertEquals(List.of("Adele"), firstNames(deriveStaffInputs(staffView(), update)));
        assertEquals(1, unratedRows(update).size(), "The rating of the earlier row says nothing about the new one");
        rateDerivedRows(update, "correct");
        staffEvent(EVENT_ACCEPT, update);

        assertEquals(List.of(Map.of("firstName", "Adele")), task.getProcessData().get("children"));
    }

    @Test
    void correctionsStayWithTheirRowWhenAnotherComputedRowIsRemoved() throws Exception {
        usePeople("Ada", "Kim", "Tom");
        var update = correctKim();

        correctPeople(update, "Kim", "Tom");
        assertEquals(List.of("Kimberly", "Tom"), firstNames(deriveStaffInputs(staffView(), update)));
        staffEvent(EVENT_ACCEPT, update);

        assertEquals(List.of(Map.of("firstName", "Kimberly"), Map.of("firstName", "Tom")), task.getProcessData().get("children"));
        var changed = DataReviewState.from(task.getNodeData()).history().stream()
                .filter(entry -> entry.elementId().endsWith("/firstName") && !entry.changes().isEmpty())
                .toList();
        assertEquals(1, changed.size(), "The history does not mix up the persons either");
        assertEquals("Kim", changed.getFirst().changes().getFirst().oldValue());
        assertEquals("Kimberly", changed.getFirst().changes().getFirst().newValue());
    }

    @Test
    void addedAndMovedComputedRowsLeaveTheOtherRatingsInPlace() throws Exception {
        usePeople("Ada", "Kim", "Tom");
        var update = correctKim();

        correctPeople(update, "Tom", "Eve", "Kim", "Ada");
        var derived = deriveStaffInputs(staffView(), update);
        assertEquals(List.of("Tom", "Eve", "Kimberly", "Ada"), firstNames(derived));
        assertEquals(List.of(DataReviewForm.rowIds(derived.getEffectiveValues().get("children")).get(1)),
                unratedRows(update).stream().map(ComputedElementSubState::getId).toList(), "Only the new row needs a rating");

        rateDerivedRows(update, "correct");
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of("Tom", "Eve", "Kimberly", "Ada"), acceptedNames());
    }

    @Test
    void aChangedComputedRowLosesItsCorrectionAndNeedsAnotherReview() throws Exception {
        usePeople("Ada", "Kim", "Tom");
        var update = correctKim();
        assertNull(changedRowsNotice(update));

        correctPeople(update, "Ada", "Kai", "Tom");
        assertEquals(List.of("Ada", "Kai", "Tom"), firstNames(deriveStaffInputs(staffView(), update)));
        assertTrue(changedRowsNotice(update).contains("Bewerten Sie"), "Staff learn why a rating is missing");
        assertEquals(1, unratedRows(update).size());
        staffSave(update);
        assertNotNull(changedRowsNotice(staffView().data()), "The notice survives a reload");

        // The form only sends the rows that it shows as soon as someone rates one of them.
        rateDerivedRows(update, "correct");
        assertNull(changedRowsNotice(update));
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of("Ada", "Kai", "Tom"), acceptedNames());
    }

    @Test
    void equalComputedRowsNeedAnotherReviewAfterAnyChange() throws Exception {
        usePeople("Kim", "Kim", "Tom");
        var update = correctKim();
        assertEquals(List.of("Kimberly", "Kim", "Tom"), firstNames(deriveStaffInputs(staffView(), update)));

        // Nobody can tell which of the two was removed.
        correctPeople(update, "Kim", "Tom");
        assertEquals(List.of("Kim", "Tom"), firstNames(deriveStaffInputs(staffView(), update)));
        assertEquals(1, unratedRows(update).size());

        // The first one could also have been removed and another one added.
        correctPeople(update, "Tom", "Kim", "Kim");
        assertEquals(List.of("Tom", "Kim", "Kim"), firstNames(deriveStaffInputs(staffView(), update)));
        assertEquals(2, unratedRows(update).size());
    }

    @Test
    void computedRowsKeepTheirReviewWhileTheirSourceStaysTheSame() throws Exception {
        usePeople("Ada", "Kim", "Kim", "Tom");
        var update = correctKim();
        // The table sends cells that nobody filled in as empty values.
        update.putLiteral("people", List.of("Ada", "Kim", "Kim", "Tom").stream()
                        .map(name -> new HashMap<>(Map.of("remark", "", "firstName", name))).toList())
                .putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Bitte prüfen");
        staffSave(update);

        var reloaded = staffView().data();
        assertNull(changedRowsNotice(reloaded));
        assertEquals("Rufname", rows(reloaded).get(1).getValues().getLiteral(note("firstName")));
        staffEvent(EVENT_REQUEST_CORRECTION, reloaded);

        var participant = participantView();
        var answer = participant.data().putLiteral(choice("people"), "kept").putLiteral(note("people"), "Stimmt so");
        putInRow(answer, 1, choice("firstName"), "kept");
        participantEvent(participant, answer);
        var accept = staffView().data();
        assertEquals(List.of("Ada", "Kimberly", "Kim", "Tom"), rows(accept).stream().map(row -> row.getValues().getLiteral("firstName")).toList());
        rows(accept).forEach(row -> assertEquals("correct", row.getValues().getLiteral(choice("firstName"))));
        staffEvent(EVENT_ACCEPT, accept.putLiteral(choice("people"), "correct"));
        assertEquals(List.of("Ada", "Kimberly", "Kim", "Tom"), acceptedNames());
    }

    @Test
    void computedRowsWithTheirOwnIdKeepTheirReviewWhenTheirSourceChanges() throws Exception {
        usePeople("Ada", "Kim", "Tom");
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setValue(new ElementValueFunctions()
                .setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of(
                        "ctx.effectiveValues.people.map(row => ({id: 'person-' + row.firstName[0], values: {firstName: row.firstName}}))")));
        var update = correctKim();

        correctPeople(update, "Kai", "Tim");
        var derived = deriveStaffInputs(staffView(), update);

        assertEquals(List.of("Kimberly", "Tim"), firstNames(derived));
        assertEquals(List.of("person-K", "person-T"), DataReviewForm.rowIds(derived.getEffectiveValues().get("children")));
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of("Kimberly", "Tim"), acceptedNames());
    }

    @Test
    void ownRowsOfStaffMustNotContainRowsThatAreNoLongerComputed() throws Exception {
        usePeople("Ada", "Kim", "Tom");
        var update = correctKim().putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Eine Person fehlt");
        rows(update).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral("firstName", "Eve").putLiteral(choice("firstName"), "correct")));
        assertNull(changedRowsNotice(update));

        correctPeople(update, "Kai", "Tom");
        assertTrue(changedRowsNotice(update).contains("(Datensatz 1, Datensatz 2)"), changedRowsNotice(update));
        assertEquals(changedRowsNotice(update), listError(EVENT_ACCEPT, update));
        assertEquals(changedRowsNotice(update), listError(EVENT_REJECT, update));

        rows(update).subList(0, 2).clear();
        assertNull(changedRowsNotice(update));
        assertEquals(1, unratedRows(update).size(), "Nobody has seen the new row before, so nobody removed it");
        rows(update).getLast().getValues().putLiteral(choice("firstName"), "correct");
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of("Tom", "Eve", "Kai"), acceptedNames());

        // Without any computed row left, the earlier ones are outdated as well.
        usePeople("Ada", "Kim");
        task.setNodeData(Map.of());
        var emptied = correctKim().putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Eigene Liste");
        correctPeople(emptied);
        assertTrue(listError(EVENT_ACCEPT, emptied).contains("(Datensatz 1, Datensatz 2)"));
    }

    @Test
    void rowsThatAreComputedWithAUuidV7DoNotCountAsAddedByStaff() throws Exception {
        usePeople("Ada", "Kim", "Tom");
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setValue(new ElementValueFunctions()
                .setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of("""
                        ctx.effectiveValues.people.map(row => ({
                            id: '019b4a00-0000-7000-8000-00000000000' + {A: 1, K: 2, T: 3}[row.firstName[0]], values: {firstName: row.firstName}
                        }))""")));
        var update = correctKim().putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Eine Person fehlt");
        rows(update).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000009")
                .setValues(new AuthoredElementValues().putLiteral("firstName", "Eve").putLiteral(choice("firstName"), "correct")));
        assertNull(changedRowsNotice(update));

        // A changed name keeps the ID that the computation returns.
        correctPeople(update, "Ada", "Kai", "Tom");
        assertNull(changedRowsNotice(update));
        assertEquals(List.of("Ada", "Kimberly", "Tom", "Eve"), firstNames(deriveStaffInputs(staffView(), update)));

        correctPeople(update, "Ada", "Tom");
        assertEquals(changedRowsNotice(update), listError(EVENT_ACCEPT, update));
        assertTrue(changedRowsNotice(update).contains("(Datensatz 2)"), changedRowsNotice(update));
        rows(update).remove(1);
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of("Ada", "Tom", "Eve"), acceptedNames());
    }

    @Test
    void correctionsStayWithTheirRowInComputedListsInsideRows() throws Exception {
        usePets();
        var children = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        var pets = (ReplicatingContainerLayoutElement) children.getChildren().getLast();
        pets.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference("register")));
        children.setChildren(List.of(text("firstName", "Vorname"), table("register", "petName"), pets));
        task.getProcessData().put("children", List.of(
                Map.of("firstName", "Robin", "register", List.of(Map.of("petName", "Bello"), Map.of("petName", "Mia"), Map.of("petName", "Rex"))),
                Map.of("firstName", "Kim", "register", List.of(Map.of("petName", "Mia")))));
        staffEvent(EVENT_CONFIRM_REMAINING, staffView().data());
        var update = draft();
        pets(update, 0).get(1).getValues().putLiteral("petName", "Mila").putLiteral(choice("petName"), "corrected").putLiteral(note("petName"), "Laut Pass");

        var robin = rows(update).getFirst().getValues();
        robin.putLiteral("register", List.of(Map.of("petName", "Mia"), Map.of("petName", "Rexy")))
                .putLiteral(choice("register"), "corrected").putLiteral(note("register"), "Laut Register");
        var derived = deriveStaffInputs(staffView(), update).getElementStates().get("children").getSubStates();
        assertNotNull(notice(derived.getFirst().getStates(), "pets"), "The notice belongs to the list of this row");
        assertNull(notice(derived.getLast().getStates(), "pets"));
        var errors = assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, update).getDetails()).getElementStates()
                .get("children").getSubStates();
        assertEquals(1, errors.getFirst().getStates().get("pets").getSubStates().stream().filter(row -> !row.getStates().isEmpty()).count());

        staffEvent(EVENT_CONFIRM_REMAINING, update);
        staffEvent(EVENT_ACCEPT, draft());
        assertEquals(List.of(List.of(Map.of("petName", "Mila"), Map.of("petName", "Rexy")), List.of(Map.of("petName", "Mia"))),
                ((List<?>) task.getProcessData().get("children")).stream().map(row -> ((Map<?, ?>) row).get("pets")).toList());
    }

    @Test
    void defaultRowsIgnoreDiscardedEditsInAnotherList() throws Exception {
        useChildren();
        var guests = new ReplicatingContainerLayoutElement();
        guests.setId("guests");
        guests.setLabel("Gäste");
        guests.setDestinationKey("guests");
        guests.setChildren(List.of(text("guestName", "Name")));
        guests.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(
                JavascriptCode.of("ctx.effectiveValues.children.map(row => ({guestName: row.values.firstName}))")));
        configuration.dataDefinition.addChild(guests);

        // Staff changed the first child and removed the second one, then left both as they are.
        var update = staffView().data();
        putInRow(update, 0, "firstName", "Verworfen");
        rows(update).removeLast();
        staffEvent(EVENT_CONFIRM_REMAINING, update);
        staffEvent(EVENT_ACCEPT, staffView().data());

        assertEquals(List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")), task.getProcessData().get("children"));
        assertEquals(List.of(Map.of("guestName", "Kim"), Map.of("guestName", "Robin")), task.getProcessData().get("guests"));
    }

    @Test
    void ratesDefaultRowsThatAppearThroughAChangeOfTheParticipant() throws Exception {
        useDefaultRow(new NoCodeStaticValue(List.of(Map.of("firstName", "Ada"))));
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setVisibility(ElementVisibilityFunctions
                .of(NoCodeExpression.of("equals", new NoCodeReference("name"), new NoCodeStaticValue("Ida Muster"))).recalculateReferencedIds());
        staffEvent(EVENT_CONFIRM_REMAINING, staffView().data());
        assertFalse(staffView().data().containsKey("children"), "The hidden list must not lose its default");
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Tippfehler"));
        var view = participantView();
        participantEvent(view, view.data().putLiteral("name", "Ida Muster").putLiteral(choice("name"), "changed"));

        var accept = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
        putInRow(accept, 0, choice("firstName"), "correct");
        staffEvent(EVENT_ACCEPT, accept);

        assertEquals(List.of(Map.of("firstName", "Ada")), task.getProcessData().get("children"));
    }

    @Test
    void ratesListsThatTheDefinitionLocksAsAWhole() throws Exception {
        useChildren();
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setDisabled(true);

        var list = element(staffView().layout(), "children", ReplicatingContainerLayoutElement.class);

        assertInstanceOf(TextInputElement.class, list.getChildren().getFirst(), "The form would disable choices inside the list");
        staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct"));
    }

    @Test
    void recognizesUnchangedValuesOfAllKindsAndDescribesChangedOnes() throws Exception {
        var table = new TableInputElement().setFields(List.of(
                new TableInputElementColumn().setKey("item").setLabel("Posten").setDatatype(TableColumnDataType.String),
                new TableInputElementColumn().setKey("price").setLabel("Preis").setDatatype(TableColumnDataType.Number).setOptional(true)));
        var fields = new LinkedHashMap<String, BaseInputElement<?>>();
        fields.put("amount", new NumberInputElement().setDecimalPlaces(2));
        fields.put("birthday", new DateInputElement());
        fields.put("period", new DateRangeInputElement());
        fields.put("meeting", new DateTimeInputElement());
        fields.put("opening", new TimeInputElement());
        fields.put("consent", new CheckboxInputElement());
        fields.put("refused", new CheckboxInputElement());
        fields.put("empty", new TextInputElement());
        fields.put("files", new FileUploadInputElement());
        fields.put("table", table);
        configuration.dataDefinition = group("data");
        fields.forEach((id, field) -> {
            field.setId(id);
            field.setLabel(id);
            field.setDestinationKey(id);
            configuration.dataDefinition.addChild(field);
        });
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        var file = Map.of("name", "ausweis.pdf", "uri", "/api/process-instance-attachments/0b8f5c0e-6a3c-4a51-9d7e-0c5d5a3c9f10/", "size", 1024);
        task.setProcessData(new HashMap<>(Map.of(
                "amount", 12.5, "birthday", "1990-02-01", "period", Map.of("start", "2026-01-01", "end", "2026-01-31"),
                "meeting", "2026-12-16T10:00:00Z", "opening", "08:30:00", "consent", true,
                "files", List.of(file), "table", List.of(Map.of("item", "Stift")))));

        var update = staffView().data();
        fields.keySet().stream().filter(id -> !id.equals("amount")).forEach(id -> update.putLiteral(choice(id), "correct"));
        staffEvent(EVENT_REQUEST_CORRECTION, update
                .putLiteral(choice("amount"), "correction_needed").putLiteral(note("amount"), "Zu hoch"));
        assertTrue(DataReviewState.from(task.getNodeData()).history().stream().allMatch(entry -> entry.changes().isEmpty()));

        var view = participantView();
        participantEvent(view, rateOpen(view.layout(), view.data().putLiteral("amount", "9.5").putLiteral(choice("amount"), "changed")
                .putLiteral("files", List.of()).putLiteral(choice("files"), "changed"), "kept"));

        var answers = DataReviewState.from(task.getNodeData()).history().stream().filter(entry -> !entry.staff()).toList();
        assertEquals(List.of("amount", "files"), answers.stream().map(DataReviewState.Entry::elementId).toList());
        assertTrue(answers.getLast().changes().getFirst().oldText().contains("ausweis.pdf"), "A removed file stays traceable");
        assertEquals("correct", staffView().data().getLiteral(choice("table")));
    }

    @Test
    void asksForACommentOnlyWhereItIsRequired() throws Exception {
        var view = staffView();
        var update = view.data().putLiteral(choice("name"), "correct").putLiteral(choice("city"), "corrected");

        var states = derivationService.derive(new ElementDerivationRequest((BaseElement) view.layout(), update, executionData())).getElementStates();

        assertFalse(states.get(note("name")).getVisible());
        assertTrue(states.get(note("city")).getVisible());
    }

    @Test
    void ratesADynamicStructureAsAWholeAndLocksItForParticipants() throws Exception {
        var dynamic = group("person", text("placeholder", "Platzhalter"));
        dynamic.setName("Person");
        dynamic.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("""
                ({...element, children: [{...element.children[0], id: 'name', label: 'Vollständiger Name', destinationKey: 'name', disabled: false}]})
                """)));
        configuration.dataDefinition = group("data", dynamic, text("city", "Ort"));

        var staffView = staffView();
        assertTrue(((GroupLayoutElement) staffView.layout()).findChild(choice("person"), ReviewFrameLayoutElement.class).isPresent());
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView.data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));

        var view = participantView();
        var update = changeCity(view).putLiteral("name", "Manipuliert");
        assertTrue(deriveLikeTheController(view, update).getElementStates().get("name").getDisabled(), "The structure cannot unlock itself");
        participantEvent(view, update);
        assertFalse(task.getNodeData().get("unmapped").toString().contains("Manipuliert"));
    }

    @Test
    void anUnchangedReviewKeepsTheValuesOfFieldsThatADynamicStructureAdds() throws Exception {
        configuration.dataDefinition = group("data", dynamic("person", "[{...element.children[0], id: 'name', destinationKey: 'name'}]",
                text("placeholder", "Platzhalter")), text("city", "Ort"));
        configuration.internalInformation = group("internal", dynamic("notes", "[{...element.children[0], id: 'note', destinationKey: 'untouched'}]",
                text("notePlaceholder", "Platzhalter", null)));
        var processData = Map.copyOf(task.getProcessData());

        assertEquals("Ida Mustr", staffView().data().getLiteral("name"));
        assertEquals("bleibt", staffView().data().getLiteral("note"));
        requestCityCorrection();
        assertEquals("Ida Mustr", DataReviewState.from(task.getNodeData()).values().get("name"));
        assertEquals("bleibt", DataReviewState.from(task.getNodeData()).internalValues().get("note"));

        var view = participantView();
        assertEquals("Ida Mustr", view.data().getLiteral("name"));
        assertFalse(view.data().containsKey("note"));
        assertEquals("Ida Mustr", deriveLikeTheController(view, view.data()).getEffectiveValues().get("name"));
        participantEvent(view, view.data().putLiteral(choice("city"), "kept").putLiteral(note("city"), "Stimmt so"));
        assertTrue(DataReviewState.from(task.getNodeData()).history().stream().allMatch(entry -> entry.changes().isEmpty()));

        assertEquals("Ida Mustr", staffView().data().getLiteral("name"));
        var result = staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));

        assertEquals(processData, result.getProcessData());
        assertEquals(Map.of("name", "Ida Mustr", "city", "Musterstadt"), result.getNodeData().get("data"));
    }

    @Test
    void longChainsOfDynamicStructuresKeepTheirValues() throws Exception {
        useChain(11);
        var processData = Map.copyOf(task.getProcessData());

        assertEquals("Stufe 11", staffView().data().getLiteral("field11"));
        assertEquals(processData, staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData());
    }

    @Test
    void structuresThatDoNotSettleAllowNoDecision() throws Exception {
        for (var definition : List.<Runnable>of(
                () -> useChain(30),
                () -> configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("details",
                        "[{...element.children[0], id: 'name', destinationKey: 'name' + Math.floor(Math.random() * 1e9)}]", text("placeholder", "Platzhalter", null))))) {
            definition.run();
            for (var event : List.of(EVENT_ACCEPT, EVENT_REJECT, EVENT_REQUEST_CORRECTION)) {
                var error = staffErrors(event, othersCorrect(staffView().data()));
                assertTrue(error.getMessage().contains("nicht vollständig geladen"), error.getMessage());
            }
        }

        // The participant's changes can also lead to such a structure.
        task.setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Musterstadt")));
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("details",
                "ctx.effectiveValues.city === 'Neustadt' ? [{...element.children[0], id: 'name', destinationKey: 'name' + Math.floor(Math.random() * 1e9)}] : element.children",
                text("placeholder", "Platzhalter", null)));
        requestCityCorrection();
        var view = participantView();
        var error = assertThrows(ResponseException.class, () -> participantEvent(view, changeCity(view)));
        assertTrue(error.getMessage().contains("nicht vollständig geladen"), error.getMessage());
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
    }

    @Test
    void participantsCanSubmitWhileADynamicStructureIsHidden() throws Exception {
        for (var visibleCity : List.of("Musterstadt", "Altdorf")) {
            configuration.dataDefinition = group("data", text("city", "Ort"), visibleFor(dynamic("details",
                    "[{...element.children[0], id: 'name', destinationKey: 'name'}]", text("placeholder", "Platzhalter", null)), "city", visibleCity));
            task.setNodeData(new HashMap<>()).setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Musterstadt")));
            requestCityCorrection();
            var view = participantView();
            participantEvent(view, changeCity(view));

            assertEquals(Map.of("name", "Ida Mustr", "city", "Neustadt"), staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData());
        }
    }

    @Test
    void onlyTheInputsOfADynamicStructureHaveToSettle() throws Exception {
        configuration.dataDefinition = group("data", dynamic("person",
                "[{...element.children[0], id: 'name', destinationKey: 'name', label: 'Name um ' + Math.random()}]", text("placeholder", "Platzhalter", null)));
        assertEquals("Ida Mustr", staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData().get("name"));
    }

    @Test
    void loadsTheRowsOfAListWhoseFieldsGetTheirDataKeyOutsideOfTheRows() throws Exception {
        useChildren();
        var people = List.of(Map.of("name", "Kim", "ref", 1), Map.of("name", "Robin", "ref", 2));
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setDestinationKey(null);
        list.setChildren(List.of(text("firstName", "Vorname", null)));
        var bindName = ".children.map(field => ({...field, destinationKey: 'people[*].name'}))";

        for (var definition : List.<Runnable>of(
                () -> configuration.dataDefinition = group("data", dynamic("details", "element.children.map(list => ({...list, children: list" + bindName + "}))", list)),
                () -> {
                    list.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("({...element, children: element" + bindName + "})")));
                    configuration.dataDefinition = group("data", list);
                })) {
            definition.run();
            task.setNodeData(new HashMap<>()).setProcessData(new HashMap<>(Map.of("people", people)));

            assertEquals(List.of("Kim", "Robin"), firstNames(deriveStaffInputs(staffView(), staffView().data())));
            var update = othersCorrect(staffView().data());
            rows(update).forEach(row -> row.getValues().putLiteral(choice("firstName"), "correct"));
            assertEquals(people, staffEvent(EVENT_ACCEPT, update).getProcessData().get("people"));
        }
    }

    @Test
    void internalValuesNeverReplaceReviewedOnesWithTheSameId() throws Exception {
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("public",
                "[{...element.children[0], id: 'note', label: 'Hinweis', destinationKey: 'publicNote'}]", text("publicPlaceholder", "Platzhalter", null)));
        configuration.internalInformation = group("internal", dynamic("private",
                "[{...element.children[0], id: 'note', label: 'Vermerk', destinationKey: 'privateNote'}]", text("privatePlaceholder", "Platzhalter", null)));
        task.getProcessData().putAll(Map.of("publicNote", "Allgemein", "privateNote", "Vertraulich"));
        assertNull(validateConfiguration(), "The IDs are only known at runtime");

        assertEquals("Allgemein", staffView().data().getLiteral("note"));
        for (var event : List.of(EVENT_ACCEPT, EVENT_REJECT, EVENT_REQUEST_CORRECTION)) {
            var error = staffErrors(event, othersCorrect(staffView().data()
                    .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
            assertTrue(error.getMessage().contains("„Hinweis“, „Vermerk“"), error.getMessage());
        }

        // The same applies inside one section, where the second field would get the value of the first one.
        configuration.dataDefinition = group("data", ((GroupLayoutElement) configuration.dataDefinition).getChildren().getLast(),
                configuration.internalInformation.getChildren().getFirst());
        configuration.internalInformation = null;
        assertTrue(staffErrors(EVENT_ACCEPT, othersCorrect(staffView().data())).getMessage().contains("„Hinweis“, „Vermerk“"));
    }

    @Test
    void valuesDoNotMoveToAnotherDataKeyInLaterRounds() throws Exception {
        configuration.dataDefinition = group("data", text("city", "Ort"), text("kind", "Art"), dynamic("person",
                "[{...element.children[0], id: 'proof', label: 'Nachweis', destinationKey: ctx.effectiveValues.kind}]", text("placeholder", "Platzhalter", null)));
        for (var isParticipant : List.of(false, true)) {
            task.setNodeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                    .setProcessData(new HashMap<>(Map.of("city", "Musterstadt", "kind", "school", "school", "ABC", "employer", "DEF")));
            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                    .putLiteral(choice("kind"), "correction_needed").putLiteral(note("kind"), "Bitte prüfen")));
            var view = participantView();
            var input = isParticipant ? view.data().putLiteral(choice("kind"), "changed").putLiteral("kind", "employer")
                    : view.data().putLiteral(choice("kind"), "kept").putLiteral(note("kind"), "Stimmt so");
            participantEvent(view, input);

            var accept = staffView().data().putLiteral(choice("person"), "correct");
            if (isParticipant) {
                accept.putLiteral(choice("kind"), "correct");
            } else {
                accept.putLiteral(choice("kind"), "corrected").putLiteral(note("kind"), "Laut Akte").putLiteral("kind", "employer");
            }
            if (!isParticipant) {
                assertReplaced(EVENT_ACCEPT, accept, "person");
                accept.putLiteral(choice("person"), "correct");
            }
            assertEquals(Map.of("city", "Musterstadt", "kind", "employer", "school", "ABC", "employer", "DEF"),
                    staffEvent(EVENT_ACCEPT, accept).getProcessData());
        }
    }

    @Test
    void valuesInRowsDoNotMoveToAnotherDataKeyInLaterRounds() throws Exception {
        useChildren();
        var kind = text("kind", "Art", "kind");
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setChildren(List.of(kind, dynamic("person",
                "[{...element.children[0], id: 'proof', label: 'Nachweis', destinationKey: ctx.effectiveValues.kind}]", text("placeholder", "Platzhalter", null))));
        // The internal information uses other IDs, but the same rule applies.
        configuration.internalInformation = group("internal", dynamic("internalPerson",
                "[{...element.children[0], id: 'file', label: 'Akte', destinationKey: ctx.effectiveValues.name === 'Neu' ? 'newFile' : 'oldFile'}]", text("internalPlaceholder", "Platzhalter", null)));
        task.setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "oldFile", "A-1", "newFile", "B-2", "children", List.of(
                Map.of("kind", "school", "school", "ABC", "employer", "DEF"), Map.of("kind", "school", "school", "GHI", "employer", "JKL")))));
        staffEvent(EVENT_REQUEST_CORRECTION, rateRow(1, rateRow(0, othersCorrect(staffView().data()
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")))));
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "changed").putLiteral("name", "Neu"));

        var accept = othersCorrect(staffView().data());
        putInRow(accept, 1, "kind", "employer");
        putInRow(accept, 1, choice("kind"), "corrected");
        putInRow(accept, 1, note("kind"), "Laut Akte");
        assertReplaced(EVENT_ACCEPT, accept, "person");
        putInRow(accept, 1, choice("person"), "correct");
        assertEquals(Map.of("name", "Neu", "oldFile", "A-1", "newFile", "B-2", "children", List.of(
                        Map.of("kind", "school", "school", "ABC", "employer", "DEF"), Map.of("kind", "employer", "school", "GHI", "employer", "JKL"))),
                staffEvent(EVENT_ACCEPT, accept).getProcessData());
    }

    /** The file number belongs to other data as soon as the name is "Neu". */
    private static GroupLayoutElement fileOf(String groupId) {
        return dynamic(groupId, "[{...element.children[0], id: 'file', label: 'Aktenzeichen', destinationKey: ctx.effectiveValues.name === 'Neu' ? 'newFile' : 'oldFile'}]",
                text(groupId + "Placeholder", "Platzhalter", null));
    }

    private void useFiles() {
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                .setProcessData(new HashMap<>(Map.of("name", "Alt", "city", "Musterstadt", "oldFile", "A-1", "newFile", "B-2")));
    }

    private static AuthoredElementValues correctName(AuthoredElementValues update, String name) {
        return update.putLiteral("name", name).putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Laut Akte");
    }

    private void assertFiles(String oldFile, String newFile) {
        assertEquals(Arrays.asList(oldFile, newFile), Arrays.asList(task.getProcessData().get("oldFile"), task.getProcessData().get("newFile")));
    }

    @Test
    void aFieldWithOtherDataIsReviewedAgainFromPrefillToAcceptance() throws Exception {
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), fileOf("person"));

        for (var isMovedBack : List.of(false, true)) {
            useFiles();
            // Prefill: the old destination applies.
            var update = othersCorrect(staffView().data());
            assertEquals("A-1", update.getLiteral("file"));

            // Edit: the new destination has its own value, which nobody has rated yet.
            correctName(update, "Neu");
            assertReplaced(EVENT_REQUEST_CORRECTION, update, "person");
            assertEquals("B-2", update.getLiteral("file"));
            assertNull(update.getLiteral(choice("person")));
            assertErrors(staffErrors(EVENT_REQUEST_CORRECTION, deriveAgain(update)), choice("person"));

            // Handover: the participant sees and corrects the value of the new destination.
            staffEvent(EVENT_REQUEST_CORRECTION, update.putLiteral(choice("person"), "correction_needed").putLiteral(note("person"), "Aktuell?"));
            assertEquals("newFile", DataReviewState.from(task.getNodeData()).dataKeys().get("file"));
            var view = participantView();
            assertEquals("B-2", view.data().getLiteral("file"));
            participantEvent(view, view.data().putLiteral("file", "B-9").putLiteral(choice("person"), "changed").putLiteral(choice("name"), "kept"));

            // Return: staff see the correction, and only decide about the destination that it belongs to.
            var accept = othersCorrect(staffView().data());
            assertEquals("B-9", accept.getLiteral("file"));
            if (isMovedBack) {
                correctName(accept, "Alt");
                assertReplaced(EVENT_ACCEPT, accept, "person");
                assertEquals("A-1", accept.getLiteral("file"));
                accept.putLiteral(choice("person"), "correct");
            }

            // Acceptance: only the destination whose value was shown can change.
            staffEvent(EVENT_ACCEPT, accept);
            assertFiles("A-1", isMovedBack ? "B-2" : "B-9");
        }
    }

    @Test
    void aReplyIsOnlyHighlightedWithTheDataThatItIsAbout() throws Exception {
        // The group can contain another value that stays the same, and use another ID for the other data.
        for (var children : List.of("[file]", "[element.children[0], file]", "[element.children[0], {...file, id: isNew ? 'file' : 'earlierFile'}]")) {
            configuration.dataDefinition = group("data", text("name", "Name"), dynamic("person", "(() => { const isNew = ctx.effectiveValues.name === 'Neu'; "
                    + "const file = {...element.children[0], id: 'file', label: 'Aktenzeichen', destinationKey: isNew ? 'newFile' : 'oldFile'}; return " + children + "; })()", text("city", "Ort")));
            useFiles();
            var request = correctName(othersCorrect(staffView().data()), "Neu").putLiteral(choice("person"), "correction_needed").putLiteral(note("person"), "Aktuell?");
            deriveAgain(request);
            staffEvent(EVENT_REQUEST_CORRECTION, request.putLiteral(choice("person"), "correction_needed").putLiteral(note("person"), "Aktuell?"));
            var view = participantView();
            participantEvent(view, view.data().putLiteral("file", "B-9").putLiteral(choice("person"), "changed").putLiteral(changeNote("person"), "B-9 ist richtig").putLiteral(choice("name"), "kept"));

            var staffView = staffView();
            assertEquals("B-9 ist richtig", frame(staffView.layout(), "person").getParticipantComment(), children);
            var update = othersCorrect(staffView.data());
            for (var name : List.of("Alt", "Neu")) {
                var frame = displayedStaffFrame(staffView, deriveStaffInputs(staffView, correctName(update, name)), "person");
                assertEquals(name.equals("Neu") ? "B-9 ist richtig" : null, frame.getParticipantComment(), children + " " + name);
                assertEquals("B-9 ist richtig", frame.getHistory().getFirst().comment(), "The reply stays in the history");
            }
        }
    }

    /** In a group with a single rating, the structure inside a row shows the first name or the surname. */
    @Test
    void aReplyAboutARowIsNotHighlightedWithOtherDataInTheSameRow() throws Exception {
        useChildren();
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setChildren(List.of(text("kind", "Art"), dynamic("person", "ctx.effectiveValues.kind === 'Ohne' ? [] : "
                + "[(id => ({...element.children[0], id, destinationKey: id}))(ctx.effectiveValues.kind === 'Nachname' ? 'surname' : 'firstName')]", text("placeholder", "Name", null))));
        configuration.dataDefinition = group("data", dynamic("family", "element.children", list));
        task.getProcessData().put("children", List.of(Map.of("kind", "Vorname", "firstName", "Kim", "surname", "Muster"), Map.of("kind", "Vorname", "firstName", "Robin")));
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("family"), "correction_needed").putLiteral(note("family"), "Schreibweise?"));
        var view = participantView();
        var input = view.data().putLiteral(choice("family"), "changed").putLiteral(changeNote("family"), "Kimberly ist richtig");
        putInRow(input, 0, "firstName", "Kimberly");
        participantEvent(view, input);

        for (var kind : List.of("Vorname", "Nachname", "Ohne")) {
            var update = staffView().data().putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Andere Art");
            putInRow(update, 0, "kind", kind);
            var frame = displayedStaffFrame(staffView(), deriveStaffInputs(staffView(), update), "family");
            assertEquals(kind.equals("Vorname") ? "Kimberly ist richtig" : null, frame.getParticipantComment(), kind);
            assertEquals("Kimberly ist richtig", frame.getHistory().getFirst().comment(), "The reply stays in the history");
        }

        // A removed row takes its inputs with it, but the group still shows the data that the reply is about.
        var removal = staffView().data().putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Zu viel");
        rows(removal).removeLast();
        assertEquals("Kimberly ist richtig", displayedStaffFrame(staffView(), deriveStaffInputs(staffView(), removal), "family").getParticipantComment());
    }

    private static ReviewFrameLayoutElement displayedStaffFrame(ProcessNodeStaffView view, DerivedRuntimeElementData derived, String fieldId) {
        return derived.getElementStates().get(choice(fieldId)).getOverride() instanceof ReviewFrameLayoutElement replaced ? replaced : frame(view.layout(), fieldId);
    }

    /** Derives like the form, which then has the inputs of the server. */
    private AuthoredElementValues deriveAgain(AuthoredElementValues update) throws Exception {
        node.prepareStaffTaskViewDerivation(staffContext(), update, new ElementDerivationOptions());
        return update;
    }

    @Test
    void valuesOfAnInternalFieldWithOtherDataAreLoadedAgain() throws Exception {
        configuration.internalInformation = group("internal", fileOf("internalPerson"));
        for (var entered : Arrays.asList(null, "B-3")) {
            useFiles();
            var update = correctName(othersCorrect(staffView().data()).putLiteral("file", "A-7"), "Neu");
            assertReplaced(EVENT_ACCEPT, update, "internalPerson");
            assertEquals("B-2", update.getLiteral("file"));
            if (entered != null) {
                update.putLiteral("file", entered);
            }
            staffEvent(EVENT_ACCEPT, update);
            assertFiles("A-1", entered == null ? "B-2" : entered);
        }

        // Saving does not decide anything, so it works, and the draft contains the current data.
        useFiles();
        staffSave(correctName(othersCorrect(staffView().data()), "Neu"));
        assertEquals("B-2", staffView().data().getLiteral("file"));
    }

    @Test
    void participantsOnlyChangeTheDataThatTheyWereShown() throws Exception {
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), fileOf("person"));
        useFiles();
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")
                .putLiteral(choice("person"), "correction_needed").putLiteral(note("person"), "Bitte prüfen")));
        var view = participantView();
        var input = view.data().putLiteral("file", "A-7").putLiteral(choice("person"), "changed")
                .putLiteral("name", "Neu").putLiteral(choice("name"), "changed");

        var error = participantErrors(view, input);
        assertTrue(error.getMessage().contains("„person“ jetzt andere Daten"), error.getMessage());
        assertEquals("B-2", input.getLiteral("file"));

        participantEvent(view, input.putLiteral("file", "B-7"));
        var accept = staffView().data();
        assertEquals("B-7", accept.getLiteral("file"));
        staffEvent(EVENT_ACCEPT, accept.putLiteral(choice("name"), "correct").putLiteral(choice("person"), "correct"));
        assertFiles("A-1", "B-7");
    }

    @Test
    void aLockedFieldWithOtherDataOfTheSameValueNeedsAnotherRating() throws Exception {
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), fileOf("person"));
        useFiles();
        task.getProcessData().put("newFile", "A-1");
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")));
        var view = participantView();
        participantEvent(view, view.data().putLiteral("name", "Neu").putLiteral(choice("name"), "changed"));

        assertNull(staffView().data().getLiteral(choice("person")));
        assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct")), choice("person"));
    }

    @Test
    void internalValuesNeverReachAFieldForParticipantsWithTheSameId() throws Exception {
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), dynamic("public",
                "[element.children[0], ...(ctx.effectiveValues.name === 'Neu' ? [{...element.children[0], id: 'note', label: 'Hinweis', destinationKey: 'publicNote'}] : [])]",
                text("street", "Straße")));
        configuration.internalInformation = group("internal", dynamic("private",
                "ctx.effectiveValues.name === 'Neu' ? [] : [{...element.children[0], id: 'note', label: 'Vermerk', destinationKey: 'privateNote'}]", text("privatePlaceholder", "Platzhalter", null)));
        task.setProcessData(new HashMap<>(Map.of("name", "Alt", "city", "Musterstadt", "street", "Weg 1", "publicNote", "Allgemein", "privateNote", "Vertraulich")));

        var update = correctName(staffView().data(), "Neu").putLiteral("street", "Weg 2").putLiteral(choice("public"), "corrected").putLiteral(note("public"), "Laut Register")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen");
        assertEquals("Vertraulich", update.getLiteral("note"));
        assertReplaced(EVENT_REQUEST_CORRECTION, update, "public");
        assertEquals("Allgemein", update.getLiteral("note"));
        assertEquals("Weg 2", update.getLiteral("street"));
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        var view = participantView();
        assertEquals("Allgemein", view.data().getLiteral("note"));
        assertFalse(json(Map.of("view", view, "derived", deriveLikeTheController(view, view.data()))).toString().contains("Vertraulich"));
        participantEvent(view, changeCity(view).putLiteral(choice("name"), "kept").putLiteral(choice("public"), "kept"));
        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
        assertEquals(Map.of("name", "Neu", "city", "Neustadt", "street", "Weg 2", "publicNote", "Allgemein", "privateNote", "Vertraulich"), task.getProcessData());
    }

    @Test
    void anObjectionStaysOpenWhenOtherFieldsOfItsGroupChange() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("person",
                "[element.children[0], ...(ctx.effectiveValues.city === 'Neustadt' ? [{...element.children[0], id: 'district', label: 'Bezirk', destinationKey: 'district'}] : [])]",
                text("name", "Name")));
        task.getProcessData().put("district", "Nord");
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral("name", "Ida Muster").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Tippfehler")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));
        var view = participantView();
        participantEvent(view, changeCity(view).putLiteral(choice("person"), "kept").putLiteral(note("person"), "Ich heiße Mustr"));

        var entry = DataReviewState.from(task.getNodeData()).history().stream()
                .filter(history -> !history.staff() && history.elementId().equals("person")).findFirst().orElseThrow();
        assertEquals(DataReviewState.Action.Objected, entry.action());
        assertEquals(List.of("district"), entry.changes().stream().map(DataReviewState.Change::elementId).toList());
        var accept = staffView().data().putLiteral(choice("city"), "correct").putLiteral(choice("person"), "correct");
        assertErrors(staffErrors(EVENT_ACCEPT, accept), choice("person"));

        // The participant settles it.
        accept.putLiteral("name", "Ida Mustr").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Wie angegeben");
        staffEvent(EVENT_REQUEST_CORRECTION, accept);
        participantEvent(participantView(), participantView().data().putLiteral(choice("person"), "agreed"));
        assertEquals("Ida Mustr", staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData().get("name"));
    }

    @Test
    void answersToACorrectionDoNotApplyToOtherDataOfTheField() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), fileOf("person"));
        for (var answer : List.of("kept", "agreed")) {
            useFiles();
            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")
                    .putLiteral("file", "A-7").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Tippfehler")));
            var view = participantView();
            var input = view.data().putLiteral(choice("person"), answer).putLiteral(note("person"), "Wie besprochen")
                    .putLiteral("name", "Neu").putLiteral(choice("name"), "changed");

            // The answer was about the earlier data, and there is no question about the new data.
            assertTrue(participantErrors(view, input).getMessage().contains("jetzt andere Daten"));
            assertEquals("B-2", input.getLiteral("file"));
            assertNull(input.getLiteral(choice("person")));
            assertNull(input.getLiteral(note("person")));
            participantEvent(view, input);

            // Staff rate the other data, and the correction is not written to either of them.
            assertNull(staffView().data().getLiteral(choice("person")));
            staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("city"), "correct").putLiteral(choice("person"), "correct"));
            assertFiles("A-1", "B-2");
        }
    }

    @Test
    void aRatingOnlyCoversTheInputsThatItsGroupContained() throws Exception {
        // The group contains the name, the district or both.
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("person",
                "({Musterstadt: [element.children[0]], Neustadt: [element.children[1]]})[ctx.effectiveValues.city] ?? element.children", text("name", "Name"), text("district", "Bezirk")));
        var definition = configuration.dataDefinition;
        for (var city : List.of("Neustadt", "Altdorf")) {
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>())
                    .setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Musterstadt", "district", "Nord")));
            var update = othersCorrect(staffView().data()).putLiteral("city", city).putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Laut Akte");
            assertReplaced(EVENT_ACCEPT, update, "person");
            assertErrors(staffErrors(EVENT_ACCEPT, deriveAgain(update)), choice("person"));

            // The rating does not come back with the earlier input either, and it does not cover the other one.
            deriveAgain(update.putLiteral("city", "Musterstadt"));
            assertNull(update.getLiteral(choice("person")));
            update.putLiteral(choice("person"), "correct").putLiteral("city", city);
            assertReplaced(EVENT_ACCEPT, update, "person");

            staffEvent(EVENT_ACCEPT, update.putLiteral(choice("person"), "correct"));
            assertEquals(Map.of("name", "Ida Mustr", "city", city, "district", "Nord"), task.getProcessData());
        }

        // Staff can also have corrected the earlier input. A correction in the group that adds another input keeps the group open.
        for (var city : List.of("Neustadt", "Altdorf")) {
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>())
                    .setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Musterstadt", "district", "Nord")));
            var update = staffView().data().putLiteral("name", "Ida Muster").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Laut Ausweis")
                    .putLiteral("city", city).putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Laut Akte");
            if (city.equals("Neustadt")) {
                assertReplaced(EVENT_ACCEPT, update, "person");
                assertErrors(staffErrors(EVENT_ACCEPT, deriveAgain(update)), choice("person"));
                update.putLiteral(choice("person"), "correct");
            }
            staffEvent(EVENT_ACCEPT, update);
            assertEquals(Map.of("name", city.equals("Neustadt") ? "Ida Mustr" : "Ida Muster", "city", city, "district", "Nord"), task.getProcessData());
        }

        // An input that was hidden and a new one in the rows of a list are not covered either.
        var districts = new ReplicatingContainerLayoutElement();
        districts.setId("districts");
        districts.setLabel("Bezirke");
        districts.setDestinationKey("districts");
        districts.setChildren(List.of(text("code", "Kürzel"), text("district", "Bezirk")));
        for (var group : List.of(
                dynamic("person", "element.children", text("name", "Name"), visibleFor(text("district", "Bezirk"), "city", "Neustadt")),
                dynamic("person", "[{...element.children[0], children: element.children[0].children.slice(0, ctx.effectiveValues.city === 'Neustadt' ? 2 : 1)}]", districts))) {
            configuration.dataDefinition = group("data", text("city", "Ort"), group);
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(Map.of(
                    "name", "Ida Mustr", "city", "Musterstadt", "district", "Nord", "districts", List.of(Map.of("code", "N", "district", "Nord")))));
            var update = othersCorrect(staffView().data()).putLiteral("city", "Neustadt").putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Laut Akte");
            assertReplaced(EVENT_ACCEPT, update, "person");
            staffEvent(EVENT_ACCEPT, update.putLiteral(choice("person"), "correct"));
        }

        // Everything that is left in the group has been rated.
        configuration.dataDefinition = definition;
        task.setNodeData(new HashMap<>()).setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Altdorf", "district", "Nord")));
        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()).putLiteral("city", "Neustadt").putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Laut Akte"));
        assertEquals("Neustadt", task.getProcessData().get("city"));

        // The same applies after a participant round, also if the new input has no value.
        for (var district : Arrays.asList("Nord", null)) {
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                    .setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Musterstadt")));
            task.getProcessData().put("district", district);
            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
            var view = participantView();
            participantEvent(view, view.data().putLiteral("city", "Altdorf").putLiteral(choice("city"), "changed"));
            assertNull(staffView().data().getLiteral(choice("person")));
        }
    }

    @Test
    void theReviewStatusBelongsToTheDataThatItWasGivenFor() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), fileOf("person"));
        for (var rating : List.of("correct", "corrected", "correction_needed")) {
            useFiles();
            var request = othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")
                    .putLiteral(choice("person"), rating).putLiteral(note("person"), "Zu A-1"));
            staffEvent(EVENT_REQUEST_CORRECTION, rating.equals("corrected") ? request.putLiteral("file", "A-7") : request);
            var view = participantView();
            var input = view.data().putLiteral("name", "Neu").putLiteral(choice("name"), "changed");

            var derived = deriveLikeTheController(view, input);
            assertEquals("B-2", derived.getEffectiveValues().get("file"));
            var frame = shownFrame(view, derived, "person");
            assertEquals("Neue Angabe", frame.getPending().label());
            assertNull(frame.getRequest());
            assertEquals(List.of(), frame.getOptions());

            // The status of the earlier data comes back with them.
            derived = deriveLikeTheController(view, input.putLiteral("name", "Alt"));
            assertEquals(rating.equals("corrected") ? "A-7" : "A-1", derived.getEffectiveValues().get("file"));
            assertEquals(Map.of("correct", "Von der Prüfung bestätigt", "corrected", "Wert wurde korrigiert", "correction_needed", "Korrektur nötig").get(rating),
                    shownFrame(view, derived, "person").getPending().label());

            deriveLikeTheController(view, input.putLiteral("name", "Neu"));
            participantEvent(view, input.putLiteral("file", "B-3"));
            assertNull(staffView().data().getLiteral(choice("person")));
            staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
            assertFiles("A-1", "B-3");
        }
    }

    @Test
    void aGroupIsOnlyConfirmedAsLongAsAllOfItsInputsAre() throws Exception {
        // One input of the group keeps its data, the other one belongs to other data or is new.
        for (var structure : List.of(
                "[element.children[0], {...element.children[0], id: 'file', label: 'Aktenzeichen', destinationKey: ctx.effectiveValues.name === 'Neu' ? 'newFile' : 'oldFile'}]",
                "[element.children[0], {...element.children[0], id: 'file', label: 'Aktenzeichen', destinationKey: 'newFile'}].slice(0, ctx.effectiveValues.name === 'Neu' ? 2 : 1)")) {
            configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), dynamic("person", structure, text("street", "Straße")));
            for (var rating : List.of("correct", "correction_needed")) {
                useFiles();
                task.getProcessData().put("street", "Weg 1");
                staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")
                        .putLiteral(choice("person"), rating).putLiteral(note("person"), "Hausnummer fehlt")));
                var view = participantView();
                var input = view.data().putLiteral("name", "Neu").putLiteral(choice("name"), "changed").putLiteral("street", "Weg 9");
                var derived = deriveLikeTheController(view, input);
                var frame = shownFrame(view, derived, "person");
                assertEquals(List.of("Weg 1", "B-2"), List.of(derived.getEffectiveValues().get("street"), derived.getEffectiveValues().get("file")));
                if (rating.equals("correct")) {
                    assertEquals("Neue Angabe", frame.getPending().label());
                    assertEquals(List.of(), frame.getOptions(), "The other input is still confirmed, so the group stays locked");
                } else {
                    assertEquals(List.of("Korrektur nötig", "Hausnummer fehlt"), List.of(frame.getPending().label(), frame.getRequest()));
                    assertErrors(participantErrors(view, input), choice("person"));
                    input.putLiteral(choice("person"), "changed").putLiteral("street", "Weg 1a");
                }
                participantEvent(view, input);
                assertNull(staffView().data().getLiteral(choice("person")));
            }
        }
    }

    @Test
    void aGroupInARowThatSwitchesToALongerArrayKeepsItsCompleteRecords() throws Exception {
        useChildren();
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setDestinationKey(null);
        list.setChildren(List.of(text("name", "Name", "people[*].name"), dynamic("work",
                "[{...element.children[0], destinationKey: (ctx.effectiveValues.name === 'Kim' ? 'jobs' : 'next') + '[*].title'}]", text("title", "Beruf"))));
        configuration.dataDefinition = group("data", list);
        var jobs = List.of(Map.of("title", "Bäckerei", "ref", 1));
        var next = List.of(Map.of("title", "Schule", "ref", 1), Map.of("title", "Amt", "ref", 2));

        for (var ratesEachField : List.of(true, false)) {
            task.setProcessData(new HashMap<>(Map.of("people", List.of(Map.of("name", "Kim", "ref", 1)), "jobs", jobs, "next", next)))
                    .setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>());
            var update = staffView().data().putLiteral(choice("children"), "correct");
            putInRow(update, 0, "name", "Robin");
            putInRow(update, 0, choice("name"), "corrected");
            putInRow(update, 0, note("name"), "Laut Register");
            putInRow(update, 0, choice("work"), "correct");
            var shown = DataReviewForm.rows(deriveStaffInputs(staffView(), update).getEffectiveValues().get("children"));
            assertEquals(List.of("Schule", "Amt"), shown.stream().map(row -> row.getValues().get("title")).toList());

            if (ratesEachField) {
                // The form sends a row once somebody rates one of its fields.
                var entered = rows(update);
                shown.stream().filter(row -> entered.stream().noneMatch(known -> known.getId().equals(row.getId())))
                        .forEach(row -> entered.add(new ReplicatingContainerLayoutElementValue().setId(row.getId()).setValues(new AuthoredElementValues())));
                rows(update).forEach(row -> List.of("name", "work").forEach(id -> {
                    if (row.getValues().getLiteral(choice(id)) == null) row.getValues().putLiteral(choice(id), "correct");
                }));
            } else {
                staffEvent(EVENT_CONFIRM_REMAINING, update);
                update = staffView().data();
            }
            staffEvent(EVENT_ACCEPT, update);

            assertEquals(List.of(Map.of("name", "Robin", "ref", 1)), withoutEmptyRecords(task.getProcessData().get("people")));
            assertEquals(jobs, task.getProcessData().get("jobs"));
            assertEquals(next, task.getProcessData().get("next"));
        }
    }

    @Test
    void arraysOfAListInsideARowStayCompleteWhenAGroupSwitchesBetweenThem() throws Exception {
        for (var placeholderKey : Arrays.asList(null, "children[*].jobs[*].title")) {
            useChildren();
            var friends = new ReplicatingContainerLayoutElement();
            friends.setId("friends");
            friends.setLabel("Freunde");
            friends.setChildren(List.of(text("name", "Name", "children[*].people[*].name"), dynamic("work",
                    "[{...element.children[0], destinationKey: 'children[*].' + (ctx.effectiveValues.name === 'Kim' ? 'jobs' : 'next') + '[*].title'}]", text("title", "Beruf", placeholderKey))));
            var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
            list.setDestinationKey(null);
            list.setChildren(List.of(text("firstName", "Vorname", "children[*].firstName"), friends));
            configuration.dataDefinition = group("data", list);
            for (var isParticipant : List.of(false, true)) {
                for (var peopleCount : List.of(1, 2)) {
                    for (var jobCount : List.of(1, 3)) {
                        var people = records("name", "Kim", peopleCount);
                        var jobs = records("title", "Job", jobCount);
                        var next = records("title", "Next", 4 - jobCount);
                        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                                .setProcessData(new HashMap<>(Map.of("children", List.of(Map.of("firstName", "Ida", "people", people, "jobs", jobs, "next", next)))));
                        var update = staffView().data();
                        putInFriend(update, choice("name"), isParticipant ? "correction_needed" : "corrected");
                        putInFriend(update, note("name"), "Laut Register");
                        if (isParticipant) {
                            staffEvent(EVENT_CONFIRM_REMAINING, update);
                            staffEvent(EVENT_REQUEST_CORRECTION, staffView().data());
                            var view = participantView();
                            var input = view.data();
                            putInFriend(input, choice("name"), "changed");
                            putInFriend(input, "name", "Robin");
                            // The first attempt shows the data of the other array.
                            participantErrors(view, input);
                            participantEvent(view, input);
                            update = staffView().data();
                        } else {
                            putInFriend(update, "name", "Robin");
                        }
                        var name = placeholderKey + (isParticipant ? " participant " : " staff ") + people.size() + jobs.size() + next.size();
                        staffEvent(EVENT_CONFIRM_REMAINING, deriveAgain(update));
                        var nodeData = task.getNodeData();
                        var runtimeData = task.getRuntimeData();
                        for (var event : List.of(EVENT_REJECT, EVENT_ACCEPT)) {
                            task.setNodeData(nodeData).setRuntimeData(runtimeData)
                                    .setProcessData(new HashMap<>(Map.of("children", List.of(Map.of("firstName", "Ida", "people", people, "jobs", jobs, "next", next)))));
                            var decision = staffView().data();
                            if (event.equals(EVENT_REJECT)) {
                                putInRow(decision, 0, choice("firstName"), "correction_needed");
                                putInRow(decision, 0, note("firstName"), "Stimmt nicht");
                            }
                            staffEvent(event, decision);

                            var expected = new ArrayList<>(people);
                            expected.set(0, Map.of("name", "Robin", "ref", 1));
                            var row = (Map<?, ?>) ((List<?>) task.getProcessData().get("children")).getFirst();
                            assertEquals(expected, withoutEmptyRecords(row.get("people")), name);
                            assertEquals(List.of(jobs, next), List.of(row.get("jobs"), row.get("next")), name);
                        }
                    }
                }
            }
        }
    }

    private static void putInFriend(AuthoredElementValues data, String key, Object value) {
        var values = rows(data).getFirst().getValues();
        var friends = ReplicatingContainerLayoutElement._formatValue(values.getLiteral("friends"));
        friends.getFirst().getValues().putLiteral(key, value);
        values.putLiteral("friends", friends);
    }

    /** The arrays before and after the switch have different lengths, and all of their records contain a reference. */
    @Test
    void arraysOfAnyLengthStayCompleteWhenAGroupInARowSwitchesBetweenThem() throws Exception {
        useChildren();
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setDestinationKey(null);
        list.setChildren(List.of(text("name", "Name", "people[*].name"), dynamic("work",
                "[{...element.children[0], destinationKey: (ctx.effectiveValues.name === 'Kim' ? 'jobs' : 'next') + '[*].title'}]", text("title", "Beruf"))));
        for (var isGrouped : List.of(false, true)) {
            configuration.dataDefinition = group("data", isGrouped ? dynamic("household", "element.children", list) : list);
            for (var isParticipant : List.of(false, true)) {
                for (var peopleCount : List.of(1, 2)) {
                    for (var jobCount : List.of(1, 3)) {
                        var people = records("name", "Kim", peopleCount);
                        var jobs = records("title", "Job", jobCount);
                        var next = records("title", "Next", 4 - jobCount);
                        task.setProcessData(new HashMap<>(Map.of("people", people, "jobs", jobs, "next", next)))
                                .setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff);
                        var update = staffView().data();
                        if (isGrouped) {
                            update.putLiteral(choice("household"), isParticipant ? "correction_needed" : "corrected").putLiteral(note("household"), "Laut Register");
                        } else {
                            putInRow(update, 0, choice("name"), isParticipant ? "correction_needed" : "corrected");
                            putInRow(update, 0, note("name"), "Laut Register");
                        }
                        if (isParticipant) {
                            staffEvent(EVENT_CONFIRM_REMAINING, update);
                            staffEvent(EVENT_REQUEST_CORRECTION, staffView().data());
                            var view = participantView();
                            var input = view.data();
                            if (isGrouped) {
                                input.putLiteral(choice("household"), "changed");
                            } else {
                                putInRow(input, 0, choice("name"), "changed");
                            }
                            putInRow(input, 0, "name", "Robin");
                            // The first attempt shows the data of the other array.
                            participantErrors(view, input);
                            participantEvent(view, input);
                            update = staffView().data();
                        } else {
                            putInRow(update, 0, "name", "Robin");
                        }
                        var name = (isGrouped ? "grouped " : "") + (isParticipant ? "participant " : "staff ") + people.size() + jobs.size() + next.size();
                        staffEvent(EVENT_CONFIRM_REMAINING, deriveAgain(update));
                        staffEvent(EVENT_ACCEPT, staffView().data());

                        var expected = new ArrayList<>(people);
                        expected.set(0, Map.of("name", "Robin", "ref", 1));
                        assertEquals(expected, withoutEmptyRecords(task.getProcessData().get("people")), name);
                        assertEquals(List.of(jobs, next), List.of(task.getProcessData().get("jobs"), task.getProcessData().get("next")), name);
                    }
                }
            }
        }
    }

    private static List<Map<?, ?>> records(String key, String value, int count) {
        return IntStream.rangeClosed(1, count).<Map<?, ?>>mapToObj(index -> Map.of(key, key.equals("name") ? value : value + index, "ref", index)).toList();
    }

    private static List<Map<?, ?>> withoutEmptyRecords(Object records) {
        return withoutEmptyValues(records).stream().filter(record -> !record.isEmpty()).toList();
    }

    @Test
    void ratingsOfRowsDoNotApplyToTheRowsOfAnotherArray() throws Exception {
        useChildren();
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setDestinationKey(null);
        list.setChildren(List.of(text("firstName", "Vorname", "children[*].firstName")));
        list.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of(
                "({...element, children: [{...element.children[0], destinationKey: (ctx.effectiveValues.name === 'Neu' ? 'next' : 'children') + '[*].firstName'}]})")));
        var children = List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin"));
        var next = List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Tom"), Map.of("firstName", "Eve"));
        task.setProcessData(new HashMap<>(Map.of("name", "Alt", "children", children, "next", next)));
        var request = othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
        rateRows(request, "correct");
        staffEvent(EVENT_REQUEST_CORRECTION, request);

        var view = participantView();
        var input = view.data().putLiteral("name", "Neu").putLiteral(choice("name"), "changed");
        var derived = deriveLikeTheController(view, input);
        assertEquals(List.of("Kim", "Tom", "Eve"), firstNames(derived));
        assertEquals("Neue Angabe", shownFrame(view, derived, "children").getPending().label());
        derived.getElementStates().get("children").getSubStates().forEach(row ->
                assertEquals("Neue Angabe", displayedFrame(row.getStates(), "firstName").getPending().label()));
        participantEvent(view, input);

        // The first row has the same position and value as the one that staff rated.
        var accept = othersCorrect(staffView().data());
        assertTrue(rows(accept).stream().noneMatch(row -> row.getValues().containsKey(choice("firstName"))));
        rateRows(accept, "correct");
        assertEquals(Map.of("name", "Neu", "children", children, "next", next), staffEvent(EVENT_ACCEPT, accept).getProcessData());
    }

    @Test
    void anAgreementOnlyBelongsToTheDataThatItWasGivenFor() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), fileOf("person"));
        useFiles();
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("file", "A-7").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Tippfehler")));
        var participantView = participantView();
        participantEvent(participantView, participantView.data().putLiteral(choice("person"), "agreed"));

        var view = staffView();
        for (var name : List.of("Alt", "Neu")) {
            var states = deriveStaffInputs(view, name.equals("Neu") ? correctName(view.data(), name) : view.data()).getElementStates();
            var frame = states.get(choice("person")).getOverride() instanceof ReviewFrameLayoutElement replaced ? replaced : frame(view.layout(), "person");
            assertEquals(name.equals("Alt") ? "Geeint" : "Korrekt", frame.getOptions().getFirst().label());
        }
    }

    @Test
    void aCorrectionThatLeftItsGroupNeedsNoAgreement() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("person",
                "[element.children[ctx.effectiveValues.city === 'Neustadt' ? 1 : 0]]", text("name", "Name"), text("district", "Bezirk")));
        task.getProcessData().put("district", "Nord");
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral("name", "Ida Muster").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Tippfehler")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));
        var view = participantView();
        participantEvent(view, changeCity(view).putLiteral(choice("person"), "kept").putLiteral(note("person"), "Ich heiße Mustr"));

        var accepted = staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData();
        assertEquals(List.of("Ida Mustr", "Nord"), List.of(accepted.get("name"), accepted.get("district")));
    }

    private static String note(String label, String destinationKey) {
        return "{...element.children[0], id: 'note', label: '" + label + "', destinationKey: '" + destinationKey + "'}";
    }

    /** The ID "note" is internal for "Alt", reviewed for "Neu" and in neither section for "Mitte". */
    private void useNotes() {
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), dynamic("public",
                "[element.children[0], ...(ctx.effectiveValues.name === 'Neu' ? [" + note("Hinweis", "publicNote") + "] : [])]", text("street", "Straße")));
        configuration.internalInformation = group("internal", dynamic("private",
                "({Alt: [" + note("Vermerk", "privateNote") + "], Extern: [" + note("Hinweis", "publicNote") + "]})[ctx.effectiveValues.name] ?? []",
                text("privatePlaceholder", "Platzhalter", null)));
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(
                Map.of("name", "Alt", "city", "Musterstadt", "street", "Weg 1", "publicNote", "Allgemein", "privateNote", "Vertraulich")));
    }

    private void changeNameAsParticipant(AuthoredElementValues staffInputs, String name) throws Exception {
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffInputs.putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")));
        var view = participantView();
        participantEvent(view, view.data().putLiteral("name", name).putLiteral(choice("name"), "changed"));
    }

    @Test
    void internalValuesNeverReachParticipantsAfterARoundWithoutTheirField() throws Exception {
        useNotes();
        changeNameAsParticipant(staffView().data(), "Mitte");

        var update = correctName(staffView().data(), "Neu").putLiteral("street", "Weg 2").putLiteral(choice("public"), "corrected").putLiteral(note("public"), "Laut Register")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        assertEquals("Allgemein", participantView().data().getLiteral("note"));
        assertFalse(json(Map.of("view", participantView())).toString().contains("Vertraulich"));
    }

    @Test
    void internalValuesStayWithTheirDataWhenParticipantsHandOverTheSameId() throws Exception {
        for (var name : List.of("Alt", "Extern")) {
            useNotes();
            changeNameAsParticipant(staffView().data().putLiteral("note", "Vertraulich 2"), "Neu");

            var update = correctName(othersCorrect(staffView().data()), name);
            assertEquals("Allgemein", update.getLiteral("note"));
            assertReplaced(EVENT_ACCEPT, update, "private");
            staffEvent(EVENT_ACCEPT, othersCorrect(update));
            assertEquals(List.of("Allgemein", name.equals("Alt") ? "Vertraulich 2" : "Vertraulich"),
                    List.of(task.getProcessData().get("publicNote"), task.getProcessData().get("privateNote")));
        }
    }

    @Test
    void inputsThatTheFormNeverShowedTakeTheValueOfTheirOwnData() throws Exception {
        // The structure leaves out the input with the old destination before it displays the one with the new destination.
        var file = dynamic("person", "ctx.effectiveValues.name === 'Neu' ? [{...element.children[0], destinationKey: 'newFile'}] : []", text("file", "Aktenzeichen", "oldFile"));
        for (var isInternal : List.of(false, true)) {
            configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"));
            configuration.internalInformation = isInternal ? group("internal", file) : null;
            if (!isInternal) {
                configuration.dataDefinition.addChild(file);
            }
            useFiles();
            var update = othersCorrect(correctName(staffView().data(), "Neu"));
            if (!isInternal) {
                // The rating was given while the group was still empty.
                assertReplaced(EVENT_ACCEPT, update, "person");
                assertEquals("B-2", update.getLiteral("file"));
            }
            staffEvent(EVENT_ACCEPT, othersCorrect(update));
            assertFiles("A-1", "B-2");
        }

        // The other section can display the ID that one section leaves out.
        configuration.dataDefinition.addChild(file);
        configuration.internalInformation = group("internal", dynamic("internalPerson",
                "ctx.effectiveValues.name === 'Neu' ? [] : [{...element.children[0], id: 'file', destinationKey: 'internalFile'}]", text("internalPlaceholder", "Platzhalter", null)));
        useFiles();
        assertNull(staffView().data().getLiteral("file"));
        task.getProcessData().put("internalFile", "C-3");
        assertEquals("C-3", staffView().data().getLiteral("file"));
    }

    @Test
    void anObjectionStaysOpenWhenStaffCorrectAnotherFieldOfTheGroup() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("person", "element.children", text("name", "Name"), text("street", "Straße")));
        task.getProcessData().put("street", "Weg 1");
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral("name", "Ida Muster").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Tippfehler")));
        participantEvent(participantView(), participantView().data().putLiteral(choice("person"), "kept").putLiteral(note("person"), "Ich heiße Mustr"));
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral("street", "Weg 2").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Laut Register")));
        participantEvent(participantView(), participantView().data().putLiteral("street", "Weg 3").putLiteral(choice("person"), "changed"));

        assertErrors(staffErrors(EVENT_ACCEPT, othersCorrect(staffView().data())), choice("person"));
    }

    /** Only a change of what staff corrected settles their correction, however the list is rated. */
    @Test
    void aCorrectionInAListStaysOpenUntilTheParticipantChangesExactlyThat() throws Exception {
        for (var isGroup : List.of(true, false)) {
            for (var correction : List.of("rename", "add", "remove", "reverse")) {
                for (var answer : List.of("other value", "other row", "replace", "clear", "undo")) {
                    // Only a value can be replaced or cleared. In a list with single ratings it has its own field.
                    if (List.of("replace", "clear").contains(answer) && !correction.equals("rename") && !(isGroup && correction.equals("add"))) {
                        continue;
                    }
                    var name = (isGroup ? "group, " : "list, ") + correction + ", " + answer;
                    var error = acceptAfterObjection(isGroup, correction, answer);
                    if (List.of("other value", "other row").contains(answer)) {
                        assertNotNull(error, name);
                        assertTrue(String.valueOf(DataReviewState.toJsonValue(error.getDetails())).contains("nicht zugestimmt"), name);
                    } else {
                        assertNull(error, name);
                    }
                }
            }
        }
    }

    @Test
    void theCorrectionsInAGroupAreSettledOneByOne() throws Exception {
        usePets();
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", dynamic("family", "element.children", configuration.dataDefinition.getChildren().getLast()));
        var children = new ArrayList<>((List<Map<String, Object>>) task.getProcessData().get("children"));
        children.add(Map.of("firstName", "Kim"));
        task.getProcessData().put("children", children);

        // Staff rename an animal and remove both children with the same name.
        var update = staffView().data().putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Register");
        pets(update, 0).getLast().getValues().putLiteral("petName", "Mila");
        rows(update).subList(1, 3).clear();
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        // The participant takes back one correction in each round.
        for (var round = 1; round <= 3; round++) {
            var view = participantView();
            var input = view.data().putLiteral(choice("family"), "changed").putLiteral(note("family"), "Bitte so");
            if (round == 1) {
                pets(input, 0).getLast().getValues().putLiteral("petName", "Mia");
            } else {
                rows(input).add(newChild("Kim").setId("019b4a00-0000-7000-8000-00000000000" + round));
            }
            participantEvent(view, input);
            if (round < 3) {
                assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("family"), "correct")), choice("family"));
                staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("family"), "correction_needed").putLiteral(note("family"), "Doch"));
            }
        }
        staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice("family"), "correct"));
        assertEquals(List.of("Robin", "Kim", "Kim"), acceptedNames());
        assertEquals(children.getFirst(), ((List<?>) task.getProcessData().get("children")).getFirst());
    }

    /**
     * Staff correct something in the list, the participant objects, and staff present it again. Then the participant edits the
     * list, and staff consider everything correct.
     */
    private ResponseException acceptAfterObjection(boolean isGroup, String correction, String answer) throws Exception {
        useChildren();
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        var list = configuration.dataDefinition.getChildren().getLast();
        configuration.dataDefinition = group("data", isGroup ? dynamic("family", "element.children", list) : list);
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(Map.of(
                "children", List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin"), Map.of("firstName", "Tom")))));
        // A changed value in a list with single ratings has its own field.
        var isValue = !isGroup && correction.equals("rename");
        var id = isGroup ? "family" : isValue ? "firstName" : "children";

        var update = staffView().data();
        editChildren(update, correction);
        (isValue ? childRow(update, "Kimberly") : update).putLiteral(choice(id), "corrected").putLiteral(note(id), "Laut Register");
        requestAgreement(update);
        var view = participantView();
        var objection = view.data();
        (isValue ? childRow(objection, "Kimberly") : objection).putLiteral(choice(id), "kept").putLiteral(note(id), "Das stimmt nicht");
        participantEvent(view, isGroup ? objection : keepOthers(objection));
        update = staffView().data();
        (isValue ? childRow(update, "Kimberly") : update).putLiteral(choice(id), "correction_needed").putLiteral(note(id), "Doch");
        requestAgreement(update);

        view = participantView();
        var input = view.data();
        var row = isValue ? childRow(input, "Kimberly") : input;
        // The edit is in another field than the correction if the values and rows have their own ratings.
        var isElsewhere = !isGroup && (answer.equals("other value") || answer.equals("other row") && isValue);
        row.putLiteral(choice(id), isElsewhere ? "kept" : "changed").putLiteral(note(id), "Bitte so");
        switch (answer) {
            case "other value" -> childRow(input, "Tom").putLiteral("firstName", "Tomas").putLiteral(choice("firstName"), "changed");
            case "other row" -> {
                rows(input).add(newChild("Zoe"));
                input.putLiteral(choice(isGroup ? "family" : "children"), "changed");
            }
            case "replace" -> childRow(input, correction.equals("add") ? "Bob" : "Kimberly").putLiteral("firstName", "Kimmy");
            case "clear" -> childRow(input, correction.equals("add") ? "Bob" : "Kimberly").putLiteral("firstName", null);
            default -> editChildren(input, "undo " + correction);
        }
        participantEvent(view, isGroup ? input : keepOthers(input));

        var accept = staffView().data().putLiteral(choice(isGroup ? "family" : "children"), "correct");
        rows(accept).forEach(child -> child.getValues().putLiteral(choice("firstName"), "correct"));
        try {
            staffEvent(EVENT_ACCEPT, accept);
            return null;
        } catch (ResponseException e) {
            return e;
        }
    }

    /** The same for values without rows that have an ID, as a field of its own and in a group with a single rating. */
    @Test
    void aCorrectionInAValueWithPartsStaysOpenUntilTheParticipantChangesExactlyThat() throws Exception {
        var people = new TableInputElement().setFields(List.of(
                new TableInputElementColumn().setKey("name").setLabel("Name").setDatatype(TableColumnDataType.String),
                new TableInputElementColumn().setKey("age").setLabel("Alter").setDatatype(TableColumnDataType.Number)));
        var table = List.of(person("Kim", 7), person("Robin", 8));
        var renamed = List.of(person("Kimberly", 7, 0), person("Robin", 8, 1));
        assertOpen(people, table, renamed, List.of(person("Kimberly", 7, 0), person("Bobby", 8, 1)));
        assertOpen(people, table, renamed, List.of(person("Kimberly", 9, 0), person("Robin", 8, 1)));
        assertOpen(people, table, renamed, List.of(person("Kimberly", 7, 0), person("Robin", 8, 1), person("Tom", 9)));
        assertOpen(people, table, renamed, List.of(person("Robin", 7, 1), person("Kimberly", 8, 0)));
        assertOpen(people, table, renamed, List.of(person("Kimberly", 7, 0)));
        assertSettled(people, table, renamed, List.of(person("Kim", 7, 0), person("Robin", 8, 1)));
        assertSettled(people, table, renamed, List.of(person("Kimmy", 7, 0), person("Kimberly", 8, 1)));
        assertSettled(people, table, renamed, List.of(person("Robin", 8, 1)));
        assertOpen(people, table, List.of(person("Robin", 8, 1)), List.of(person("Bobby", 8, 1)));
        assertSettled(people, table, List.of(person("Robin", 8, 1)), List.of(person("Robin", 8, 1), person("Kim", 7)));
        assertOpen(people, table, null, List.of(person("Tom", 9)));

        assertOpen(new DateRangeInputElement(), Map.of("start", "2026-01-01", "end", "2026-01-31"), Map.of("start", "2026-01-05", "end", "2026-01-31"),
                Map.of("start", "2026-01-05", "end", "2026-02-28"));
        assertSettled(new DateRangeInputElement(), Map.of("start", "2026-01-01", "end", "2026-01-31"), Map.of("start", "2026-01-05", "end", "2026-01-31"),
                Map.of("start", "2026-01-02", "end", "2026-01-31"));

        // A point has no parts. Its address can stay the same after a small move.
        var point = Map.of("latitude", 52.1, "longitude", 10.1, "address", "Weg 1");
        var movedPoint = Map.of("latitude", 52.2, "longitude", 10.2, "address", "Weg 2");
        assertSettled(new MapPointInputElement(), point, movedPoint, Map.of("latitude", 52.3, "longitude", 10.2, "address", "Weg 2"));

        assertOpen(new ChipInputElement(), List.of("a"), List.of("a", "c"), List.of("a", "c", "d"));
        assertSettled(new ChipInputElement(), List.of("a"), List.of("a", "c"), List.of("a", "d"));

        var files = List.of(file(UUID.randomUUID(), "ausweis.pdf"), file(UUID.randomUUID(), "antrag.pdf"));
        assertOpen(upload("files").setIsMultifile(true), files, files.subList(1, 2), List.of(files.getLast(), file(UUID.randomUUID(), "foto.pdf")));
        // The participant selects the removed file again, which is stored as a new one.
        assertSettled(upload("files").setIsMultifile(true), files, files.subList(1, 2), List.of(files.getLast(), file(UUID.randomUUID(), "ausweis.pdf")));
    }

    /** Kim gets another address and Robin gets the one of Kim, so the contents of the rows do not say which one is which. */
    @Test
    void anObjectionToACellStaysWithTheRowOfATable() throws Exception {
        for (var isGroup : List.of(true, false)) {
            for (var answer : List.of("move", "move and swap", "remove", "change")) {
                var people = new TableInputElement().setFields(Stream.of("name", "age", "street", "postalCode", "city").map(key -> new TableInputElementColumn()
                        .setKey(key).setLabel(key).setDatatype(key.equals("age") ? TableColumnDataType.Number : TableColumnDataType.String)).toList());
                people.setId("people");
                people.setLabel("Personen");
                people.setDestinationKey("people");
                configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
                configuration.dataDefinition = group("data", isGroup ? dynamic("person", "element.children", people) : people);
                task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(Map.of("people", List.of(
                        Map.of("name", "Kim", "age", 7, "street", "Weg 1", "postalCode", "11111", "city", "A-Stadt", "ref", 1),
                        Map.of("name", "Robin", "age", 8, "street", "Weg 2", "postalCode", "22222", "city", "B-Stadt", "ref", 2)))));
                var id = isGroup ? "person" : "people";
                var update = staffView().data().putLiteral(choice(id), "corrected").putLiteral(note(id), "Laut Register");
                tableRows(update, "people").getFirst().put("age", 8);
                staffEvent(EVENT_REQUEST_CORRECTION, update);
                participantEvent(participantView(), participantView().data().putLiteral(choice(id), "kept").putLiteral(note(id), "Das stimmt nicht"));
                staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice(id), "correction_needed").putLiteral(note(id), "Doch"));

                var input = participantView().data().putLiteral(choice(id), "changed");
                var rows = tableRows(input, "people");
                switch (answer) {
                    case "remove" -> rows.removeFirst();
                    case "change" -> rows.getFirst().put("age", 7);
                    default -> {
                        rows.getFirst().putAll(Map.of("street", "Weg 3", "postalCode", "33333", "city", "C-Stadt"));
                        rows.getLast().putAll(Map.of("street", "Weg 1", "postalCode", "11111", "city", "A-Stadt", "age", 9));
                        if (answer.equals("move and swap")) {
                            Collections.swap(rows, 0, 1);
                        }
                    }
                }
                participantEvent(participantView(), input);

                var accept = staffView().data().putLiteral(choice(id), "correct");
                if (answer.startsWith("move")) {
                    assertErrors(staffErrors(EVENT_ACCEPT, accept), choice(id));
                } else {
                    staffEvent(EVENT_ACCEPT, accept);
                    assertFalse(json(task.getProcessData()).toString().contains(TableInputElement.RECORD_KEY));
                }
            }
        }
    }

    @Test
    void aTableThatRepeatsARecordOrNamesAnUnknownOneIsRejected() throws Exception {
        usePeople("Ada", "Kim");
        for (var key : List.of("/people/0", "/people/7")) {
            var update = staffView().data().putLiteral(choice("people"), "corrected").putLiteral(note("people"), "Laut Register");
            tableRows(update, "people").getLast().put(TableInputElement.RECORD_KEY, key);
            var error = staffErrors(EVENT_ACCEPT, rateDerivedRows(update, "correct"));
            assertTrue(assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates().get("people").getError().startsWith("Die Datensätze konnten nicht zugeordnet werden"));
        }
    }

    @Test
    void functionsSeeTheCompleteRecordsOfATable() throws Exception {
        usePeople("Ada", "Kim");
        var reference = text("reference", "Aktenzeichen");
        reference.setDisabled(true);
        reference.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of("$.people.map(row => row.ref + row.firstName + Object.keys(row).length).join()")));
        configuration.dataDefinition = group("data", table("people", "firstName"), reference);
        task.getProcessData().put("people", List.of(Map.of("firstName", "Ada", "ref", 1), Map.of("firstName", "Kim", "ref", 2)));
        var update = staffView().data().putLiteral(choice("people"), "corrected").putLiteral(note("people"), "Laut Register");
        update.putLiteral("people", List.of(Map.of(TableInputElement.RECORD_KEY, "/people/1", "firstName", "Kimberly"), Map.of("firstName", "Tom"),
                Map.of(TableInputElement.RECORD_KEY, "/other/0", "firstName", "Eve")));
        assertEquals("2Kimberly2,undefinedTom1,undefinedEve1", deriveStaffInputs(staffView(), update).getEffectiveValues().get("reference"));
    }

    @Test
    void aTableAndAFileInARowAreAnsweredByPartAsWell() throws Exception {
        useUploads();
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setChildren(List.of(table("people", "firstName"), upload("proof")));
        configuration.dataDefinition = group("data", dynamic("family", "element.children", list));
        task.getProcessData().put("children", List.of(Map.of("people", people("Kim", "Robin")), Map.of("proof", List.of(file(UUID.randomUUID(), "ausweis.pdf")))));
        var update = staffView().data().putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Register");
        rows(update).removeLast();
        putInRow(update, 0, "people", recordsOf("/children/0/people", people("Kimberly", "Robin")));
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        for (var isTakenBack : List.of(false, true)) {
            var view = participantView();
            var input = view.data().putLiteral(choice("family"), "changed");
            putInRow(input, 0, "people", recordsOf("/children/0/people", people(isTakenBack ? "Kim" : "Kimberly", "Bobby")));
            if (!isTakenBack) {
                // The participant selects the file of the removed row again.
                rows(input).add(new ReplicatingContainerLayoutElementValue().setId(UUID.randomUUID().toString())
                        .setValues(new AuthoredElementValues().putLiteral("proof", List.of(file(UUID.randomUUID(), "ausweis.pdf")))));
            }
            participantEvent(view, input);
            if (!isTakenBack) {
                assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("family"), "correct")), choice("family"));
                staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("family"), "correction_needed").putLiteral(note("family"), "Doch"));
            }
        }
        staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice("family"), "correct"));
    }

    private static Map<String, Object> person(String name, int age) {
        return Map.of("name", name, "age", age);
    }

    /** The form keeps the record with each row. */
    private static Map<String, Object> person(String name, int age, int index) {
        return Map.of("name", name, "age", age, TableInputElement.RECORD_KEY, "/field/" + index);
    }

    private static List<Map<String, Object>> recordsOf(String array, List<Map<String, Object>> rows) {
        return IntStream.range(0, rows.size()).mapToObj(index -> {
            var row = new HashMap<>(rows.get(index));
            row.put(TableInputElement.RECORD_KEY, array + "/" + index);
            return (Map<String, Object>) row;
        }).toList();
    }

    private void assertOpen(BaseInputElement<?> field, Object value, Object corrected, Object answer) throws Exception {
        for (var isGroup : List.of(true, false)) {
            var id = objectAndAnswer(field, isGroup, value, corrected, answer);
            assertErrors(staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice(id), "correct")), choice(id));
            // Agreeing still settles it.
            staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice(id), "correction_needed").putLiteral(note(id), "Doch"));
            participantEvent(participantView(), participantView().data().putLiteral(choice(id), "agreed"));
            staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice(id), "correct"));
        }
    }

    private void assertSettled(BaseInputElement<?> field, Object value, Object corrected, Object answer) throws Exception {
        for (var isGroup : List.of(true, false)) {
            var id = objectAndAnswer(field, isGroup, value, corrected, answer);
            staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice(id), "correct"));
        }
    }

    /** Its source can change such a value in every round, also while the participant objects to the field that contains it. */
    @Test
    void aCorrectionOfALockedComputedValueStaysOpenUntilTheParticipantAgrees() throws Exception {
        for (var isTable : List.of(true, false)) {
            for (var isGroup : List.of(true, false)) {
                for (var isCorrectedAgain : List.of(false, true)) {
                    for (var answer : isGroup ? List.of("changed", "kept", "agreed") : List.of("kept", "agreed")) {
                        BaseInputElement<?> source = isTable ? table("source", "firstName") : new ChipInputElement();
                        source.setId("source");
                        source.setLabel("Quelle");
                        source.setDestinationKey("source");
                        BaseInputElement<?> copy = isTable ? table("copy", "firstName") : new ChipInputElement();
                        copy.setId("copy");
                        copy.setLabel("Kopie");
                        copy.setDestinationKey("copy");
                        copy.setDisabled(true);
                        copy.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(new NoCodeReference("source")));
                        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
                        configuration.dataDefinition = isGroup
                                ? group("data", (BaseFormElement) source, dynamic("person", "element.children", text("name", "Name"), (BaseFormElement) copy))
                                : group("data", (BaseFormElement) source, (BaseFormElement) copy);
                        Function<List<String>, Object> names = values -> isTable ? people(values.toArray(String[]::new)) : values;
                        // The form keeps the record of Ada.
                        Function<List<String>, Object> edited = values -> !isTable ? values : Stream.concat(
                                recordsOf("/source", people("Ada")).stream().filter(row -> values.contains("Ada")),
                                people(values.stream().filter(name -> !name.equals("Ada")).toArray(String[]::new)).stream()).toList();
                        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                                .setProcessData(new HashMap<>(Map.of("source", names.apply(List.of("Ada")), "copy", names.apply(List.of("Ada")), "name", "Ida")));
                        var id = isGroup ? "person" : "copy";

                        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral("source", edited.apply(List.of("Ada", "Kim", "Tom"))).putLiteral("name", "Eva")
                                .putLiteral(choice("source"), "corrected").putLiteral(note("source"), "Laut Register").putLiteral(choice(id), "corrected").putLiteral(note(id), "Laut Register"));
                        participantEvent(participantView(), participantView().data().putLiteral("source", edited.apply(List.of("Ada"))).putLiteral(choice("source"), "changed")
                                .putLiteral(choice(id), "kept").putLiteral(note(id), "Das stimmt nicht"));
                        var again = staffView().data().putLiteral(note("source"), "Doch").putLiteral(note(id), "Doch");
                        if (isCorrectedAgain) {
                            again.putLiteral("source", edited.apply(List.of("Ada", "Zoe"))).putLiteral("name", "Evi");
                        }
                        List.of("source", id).forEach(field -> again.putLiteral(choice(field), isCorrectedAgain ? "corrected" : "correction_needed"));
                        staffEvent(EVENT_REQUEST_CORRECTION, again);
                        participantEvent(participantView(), participantView().data().putLiteral("source", edited.apply(List.of("Bob"))).putLiteral(choice("source"), "changed")
                                .putLiteral("name", "changed".equals(answer) ? "Ute" : participantView().data().getLiteral("name"))
                                .putLiteral(choice(id), answer).putLiteral(note(id), "Das stimmt nicht"));

                        var message = "table: %s, group: %s, corrected again: %s, answer: %s".formatted(isTable, isGroup, isCorrectedAgain, answer);
                        assertEquals(!"agreed".equals(answer), DataReviewState.from(task.getNodeData()).proposals().containsKey("copy"), message);
                        if ("agreed".equals(answer)) {
                            staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice("source"), "correct").putLiteral(choice(id), "correct"));
                            assertEquals(json(Map.of("copy", names.apply(List.of("Bob")))).get("copy"), json(task.getProcessData()).get("copy"), message);
                        }
                    }
                }
            }
        }
    }

    /**
     * Staff correct the value, the participant objects, and staff present it again. Then the participant changes the value.
     *
     * @return the ID of the field with the rating
     */
    private String objectAndAnswer(BaseInputElement<?> field, boolean isGroup, Object value, Object corrected, Object answer) throws Exception {
        field.setId("field");
        field.setLabel("Feld");
        field.setDestinationKey("field");
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", isGroup ? dynamic("person", "element.children", (BaseFormElement) field) : (BaseFormElement) field);
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).setProcessData(new HashMap<>(Map.of("field", value)));
        var id = isGroup ? "person" : "field";
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral("field", corrected).putLiteral(choice(id), "corrected").putLiteral(note(id), "Laut Register"));
        participantEvent(participantView(), participantView().data().putLiteral(choice(id), "kept").putLiteral(note(id), "Das stimmt nicht"));
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice(id), "correction_needed").putLiteral(note(id), "Doch"));
        participantEvent(participantView(), participantView().data().putLiteral("field", answer).putLiteral(choice(id), "changed"));
        return id;
    }

    /** The participant keeps the list and the names without another answer. */
    private static AuthoredElementValues keepOthers(AuthoredElementValues input) {
        rows(input).stream().map(ReplicatingContainerLayoutElementValue::getValues).filter(row -> row.getLiteral(choice("firstName")) == null)
                .forEach(row -> row.putLiteral(choice("firstName"), "kept"));
        return input.getLiteral(choice("children")) == null ? input.putLiteral(choice("children"), "kept") : input;
    }

    /** Everything without a rating is correct. */
    private void requestAgreement(AuthoredElementValues update) throws Exception {
        staffEvent(EVENT_CONFIRM_REMAINING, update);
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data());
    }

    @Test
    void aCorrectionInARowWhoseIdContainsASlashStaysOpen() throws Exception {
        useFamily();
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript)
                .setJavascriptCode(JavascriptCode.of("ctx.effectiveValues.people.map(row => ({id: '2026/' + row.firstName, values: {firstName: row.firstName}}))")));
        var update = staffView().data();
        showDerivedRows(update);
        childRow(update, "Kim").putLiteral("firstName", "Kimberly");
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(update.putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Register")));
        for (var name : List.of("Kimberly", "Kim")) {
            var view = participantView();
            var input = view.data().putLiteral(choice("family"), "changed").putLiteral("street", "Weg " + name);
            childRow(input, "Kimberly").putLiteral("firstName", name);
            participantEvent(view, input);
            if (name.equals("Kimberly")) {
                assertErrors(staffErrors(EVENT_ACCEPT, othersCorrect(staffView().data())), choice("family"));
                staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("family"), "correction_needed").putLiteral(note("family"), "Doch")));
            }
        }
        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
        assertEquals(List.of("Ada", "Kim"), acceptedNames());
    }

    @Test
    void aCorrectionStaysWithItsRowWhenTheIdsOfTwoRowsLookAlike() throws Exception {
        useFamily();
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript)
                .setJavascriptCode(JavascriptCode.of("ctx.effectiveValues.people.map((row, index) => ({id: ['2026/A', '2026%2FA'][index], values: {firstName: row.firstName}}))")));
        var update = staffView().data();
        showDerivedRows(update);
        childRow(update, "Kim").putLiteral("firstName", "Kimberly");
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(update.putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Register")));
        participantEvent(participantView(), participantView().data().putLiteral(choice("family"), "kept").putLiteral(note("family"), "Das stimmt nicht"));
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("family"), "correction_needed").putLiteral(note("family"), "Doch")));

        // The participant edits the other row.
        var view = participantView();
        var input = view.data().putLiteral(choice("family"), "changed");
        childRow(input, "Ada").putLiteral("firstName", "Adele");
        participantEvent(view, input);

        assertErrors(staffErrors(EVENT_ACCEPT, othersCorrect(staffView().data())), choice("family"));
        // A row without an ID is named by its place.
        assertNotEquals(DataReviewForm.rowKey("children", null, 0), DataReviewForm.rowKey("children", "#0", 0));
    }

    @Test
    void anUnchangedListOfValuesNextToACorrectionInARowIsReadyForTheParticipant() throws Exception {
        useChildren();
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        var tags = new ChipInputElement();
        tags.setId("tags");
        tags.setLabel("Schlagworte");
        tags.setDestinationKey("tags");
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setChildren(List.of(text("firstName", "Vorname"), tags));
        configuration.dataDefinition = group("data", dynamic("family", "element.children", list));
        task.getProcessData().put("children", List.of(Map.of("firstName", "Kim", "tags", List.of("A"))));
        var update = staffView().data().putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Register");
        putInRow(update, 0, "firstName", "Kimberly");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        var rowId = rows(participantView().data()).getFirst().getId();
        assertEquals(Set.of("children/" + rowId + "/firstName"), DataReviewState.from(task.getNodeData()).proposals().keySet());
    }

    /** Edits Kim, Robin and Tom like staff, or takes such an edit back. */
    private static void editChildren(AuthoredElementValues data, String edit) {
        var rows = rows(data);
        switch (edit) {
            case "rename" -> childRow(data, "Kim").putLiteral("firstName", "Kimberly");
            case "undo rename" -> childRow(data, "Kimberly").putLiteral("firstName", "Kim");
            case "add" -> rows.add(newChild("Bob"));
            case "undo add" -> rows.removeIf(row -> "Bob".equals(row.getValues().getLiteral("firstName")));
            case "remove" -> rows.removeFirst();
            // A browser cannot restore a row, so it adds another one.
            case "undo remove" -> rows.add(newChild("Kim"));
            default -> Collections.reverse(rows);
        }
        if (!edit.endsWith("rename")) {
            data.putLiteral("children", rows);
        }
    }

    private static ReplicatingContainerLayoutElementValue newChild(String name) {
        return new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-" + String.format("%012d", name.hashCode() & 0xffff))
                .setValues(new AuthoredElementValues().putLiteral("firstName", name));
    }

    private static AuthoredElementValues childRow(AuthoredElementValues data, String name) {
        return rows(data).stream().map(ReplicatingContainerLayoutElementValue::getValues).filter(row -> name.equals(row.getLiteral("firstName"))).findFirst().orElseThrow();
    }

    @Test
    void anObjectionFollowsTheCorrectedValueToAnotherGroup() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"),
                visibleFor(dynamic("person", "ctx.effectiveValues.city === 'Neustadt' ? [] : element.children", text("name", "Name")), "city", "Musterstadt"),
                dynamic("contact", "ctx.effectiveValues.city === 'Neustadt' ? [{...element.children[0], id: 'name', label: 'Name', destinationKey: 'name'}] : []", text("placeholder", "Platzhalter", null)));
        for (var answer : List.of("agreed", "changed")) {
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                    .setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "city", "Musterstadt")));
            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                    .putLiteral("name", "Ida Muster").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Tippfehler")
                    .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
            var view = participantView();
            participantEvent(view, changeCity(view).putLiteral(choice("person"), "kept").putLiteral(note("person"), "Ich heiße Mustr"));

            var accept = othersCorrect(staffView().data());
            assertEquals("Ida Muster", accept.getLiteral("name"));
            assertErrors(staffErrors(EVENT_ACCEPT, accept), choice("contact"));

            // The participant can settle it where the value is now.
            staffEvent(EVENT_REQUEST_CORRECTION, accept.putLiteral(choice("contact"), "correction_needed").putLiteral(note("contact"), "Laut Ausweis"));
            view = participantView();
            var input = view.data().putLiteral(choice("contact"), answer);
            if (answer.equals("changed")) {
                input.putLiteral("name", "Ida Mustr");
            }
            participantEvent(view, input);
            assertEquals(answer.equals("changed") ? "Ida Mustr" : "Ida Muster",
                    staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData().get("name"));
        }
    }

    @Test
    void anObjectionFollowsTheCorrectedValueOutOfItsGroup() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"),
                dynamic("person", "ctx.effectiveValues.city === 'Neustadt' ? [element.children[0]] : element.children", text("name", "Name"), text("street", "Straße")),
                dynamic("contact", "ctx.effectiveValues.city === 'Neustadt' ? [{...element.children[0], id: 'street', label: 'Straße', destinationKey: 'street'}] : []", text("placeholder", "Platzhalter", null)));
        for (var correctsName : List.of(false, true)) {
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                    .setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "street", "Weg 1", "city", "Musterstadt")));
            var correction = staffView().data().putLiteral("street", "Weg 2").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Laut Register")
                    .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen");
            if (correctsName) {
                correction.putLiteral("name", "Ida Muster");
            }
            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(correction));
            var view = participantView();
            participantEvent(view, changeCity(view).putLiteral(choice("person"), "kept").putLiteral(note("person"), "Stimmt nicht"));

            var again = othersCorrect(staffView().data().putLiteral(choice("person"), "correction_needed").putLiteral(note("person"), "Laut Register"));
            assertErrors(staffErrors(EVENT_REQUEST_CORRECTION, again), choice("contact"));
            staffEvent(EVENT_REQUEST_CORRECTION, again.putLiteral(choice("contact"), "correction_needed").putLiteral(note("contact"), "Laut Register"));

            // Each group offers the agreement to the values that it contains.
            view = participantView();
            assertEquals(correctsName, options(view.layout(), choice("person")).contains("agreed"));
            assertTrue(options(view.layout(), choice("contact")).contains("agreed"));
            participantEvent(view, view.data().putLiteral(choice("person"), correctsName ? "agreed" : "kept").putLiteral(note("person"), "In Ordnung")
                    .putLiteral(choice("contact"), "kept").putLiteral(note("contact"), "Stimmt immer noch nicht"));
            assertErrors(staffErrors(EVENT_ACCEPT, othersCorrect(staffView().data())), choice("contact"));

            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("contact"), "correction_needed").putLiteral(note("contact"), "Laut Register")));
            view = participantView();
            participantEvent(view, view.data().putLiteral(choice("contact"), "agreed"));
            var accepted = staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData();
            assertEquals(List.of(correctsName ? "Ida Muster" : "Ida Mustr", "Weg 2"), List.of(accepted.get("name"), accepted.get("street")));
        }
    }

    @Test
    void participantsCanChangeAGroupSoThatItLosesItsCorrectedValue() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        var street = text("street", "Straße");
        street.setVisibility(new ElementVisibilityFunctions().setJavascriptCode(JavascriptCode.of("ctx.effectiveValues.name !== 'Neu'")));
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("person", "element.children", text("name", "Name"), street));
        task.setProcessData(new HashMap<>(Map.of("name", "Alt", "street", "Weg 1", "city", "Musterstadt")));
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("street", "Weg 2").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Laut Register")));
        var view = participantView();
        participantEvent(view, view.data().putLiteral("name", "Neu").putLiteral(choice("person"), "changed"));
        assertEquals(Map.of("name", "Neu", "street", "Weg 1", "city", "Musterstadt"),
                staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData());
    }

    @Test
    void anAgreementDoesNotSettleACorrectionThatLeftTheGroup() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"),
                dynamic("person", "ctx.effectiveValues.city === 'Neustadt' ? [element.children[0]] : element.children", text("name", "Name"), text("street", "Straße")),
                dynamic("contact", "ctx.effectiveValues.city === 'Neustadt' ? [{...element.children[0], id: 'street', label: 'Straße', destinationKey: 'street'}] : []", text("placeholder", "Platzhalter", null)));
        task.setProcessData(new HashMap<>(Map.of("name", "Ida Mustr", "street", "Weg 1", "city", "Musterstadt")));
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("street", "Weg 2").putLiteral(choice("person"), "corrected").putLiteral(note("person"), "Laut Register")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
        var view = participantView();
        var input = changeCity(view).putLiteral(choice("person"), "agreed");
        // The street is in the other group by now, so this group has nothing left to agree to.
        var frame = shownFrame(view, deriveLikeTheController(view, input), "person");
        assertEquals("Noch offen", frame.getPending().label());
        assertEquals(List.of("changed", "kept"), frame.getOptions().stream().map(ReviewFrameStatus::value).toList());
        assertErrors(participantErrors(view, input), choice("person"));
        participantEvent(view, input.putLiteral(choice("person"), "kept"));
        assertErrors(staffErrors(EVENT_ACCEPT, othersCorrect(staffView().data())), choice("contact"));

        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("contact"), "correction_needed").putLiteral(note("contact"), "Laut Register")));
        view = participantView();
        participantEvent(view, view.data().putLiteral(choice("contact"), "agreed"));
        assertEquals("Weg 2", staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData().get("street"));
    }

    @Test
    void anotherArrayOfAListInAGroupKeepsAllOfItsRows() throws Exception {
        useChildren();
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        list.setDestinationKey(null);
        list.setChildren(List.of(text("firstName", "Vorname", "children[*].firstName")));
        configuration.dataDefinition = group("data", text("name", "Name"), dynamic("person",
                "[{...element.children[0], children: [{...element.children[0].children[0], destinationKey: (ctx.effectiveValues.name === 'Neu' ? 'next' : 'children') + '[*].firstName'}]}]", list));
        var children = List.of(Map.of("firstName", "Kim", "ref", 1), Map.of("firstName", "Robin", "ref", 2));
        for (var next : List.of(
                List.of(Map.of("firstName", "Ada", "ref", 1), Map.of("firstName", "Tom", "ref", 2), Map.of("firstName", "Eve", "ref", 3)),
                List.of(Map.of("firstName", "Ada", "ref", 1)),
                List.<Map<String, Object>>of())) {
            for (var isParticipant : List.of(true, false)) {
                task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                        .setProcessData(new HashMap<>(Map.of("name", "Alt", "children", children, "next", next)));
                if (isParticipant) {
                    staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")));
                    var view = participantView();
                    var input = view.data().putLiteral(choice("name"), "changed").putLiteral("name", "Neu");
                    assertEquals(next.stream().map(row -> row.get("firstName")).toList(), firstNames(deriveLikeTheController(view, input)));
                    participantEvent(view, input);
                    staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
                } else {
                    var update = correctName(othersCorrect(staffView().data()), "Neu");
                    assertReplaced(EVENT_ACCEPT, update, "person");
                    staffEvent(EVENT_ACCEPT, othersCorrect(update));
                }
                assertEquals(Map.of("name", "Neu", "children", children, "next", next), task.getProcessData());
            }
        }
    }

    @Test
    void anotherArrayOfAListInsideARowKeepsAllOfItsRows() throws Exception {
        useChildren();
        var hobbies = new ReplicatingContainerLayoutElement();
        hobbies.setId("hobbies");
        hobbies.setLabel("Hobbys");
        hobbies.setChildren(List.of(text("hobby", "Hobby", "summer[*].name")));
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setChildren(List.of(text("season", "Jahreszeit", "season"), dynamic("group",
                "[{...element.children[0], children: [{...element.children[0].children[0], destinationKey: ctx.effectiveValues.season + '[*].name'}]}]", hobbies)));
        var summer = List.of(Map.of("name", "Schwimmen", "ref", 1), Map.of("name", "Rudern", "ref", 2));
        var winter = List.of(Map.of("name", "Rodeln", "ref", 3));
        for (var isLonger : List.of(false, true)) {
            var row = Map.of("season", "summer", "summer", isLonger ? winter : summer, "winter", isLonger ? summer : winter);
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                    .setProcessData(new HashMap<>(Map.of("name", "Alt", "children", List.of(row, row))));
            var update = othersCorrect(staffView().data());
            for (var index : List.of(0, 1)) {
                putInRow(update, index, choice("season"), "correct");
                putInRow(update, index, choice("group"), "correct");
            }
            putInRow(update, 1, "season", "winter");
            putInRow(update, 1, choice("season"), "corrected");
            putInRow(update, 1, note("season"), "Laut Akte");
            assertReplaced(EVENT_ACCEPT, update, "group");
            putInRow(update, 1, choice("group"), "correct");
            staffEvent(EVENT_ACCEPT, update);
            assertEquals(List.of(row, Map.of("season", "winter", "summer", row.get("summer"), "winter", row.get("winter"))), task.getProcessData().get("children"));
        }
    }

    @Test
    void anotherListInAGroupKeepsTheHiddenDataOfItsOwnRows() throws Exception {
        useChildren();
        var list = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        configuration.dataDefinition = group("data", text("name", "Name"), dynamic("person",
                "[{...element.children[0], destinationKey: ctx.effectiveValues.name === 'Neu' ? 'next' : 'children'}]", list));
        var next = List.of(Map.of("firstName", "Ada", "ref", 1), Map.of("firstName", "Tom", "ref", 2), Map.of("firstName", "Eve", "ref", 3));
        task.getProcessData().put("next", next);
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")));
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "changed").putLiteral("name", "Neu"));

        var accepted = staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data())).getProcessData();
        assertEquals(next, accepted.get("next"));
        assertEquals(List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")), accepted.get("children"));
    }

    @Test
    void removedRowsOnlyLeaveListsThatTheirFieldsWrite() throws Exception {
        useChildren();
        var rows = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        rows.setDestinationKey(null);
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.addChild(text("shown", "Angezeigt", "unrelated[*].title"));
        var placeholder = dynamic("details", "[{...element.children[0], id: 'title', destinationKey: 'jobs[*].title'}]", text("placeholder", "Platzhalter", "unrelated[*].title"));
        var people = List.of(Map.of("name", "Kim"), Map.of("name", "Robin"));
        var jobs = List.of(Map.of("title", "Bäckerei"), Map.of("title", "Schule"));
        var unrelated = List.of(Map.of("title", "Erster"), Map.of("title", "Zweiter"));

        for (var other : List.of(summary, placeholder)) {
            rows.setChildren(List.of(text("name", "Name", "people[*].name"), other));
            configuration.dataDefinition = group("data", rows);
            for (var kept : List.of(List.of(1), List.<Integer>of())) {
                task.setProcessData(new HashMap<>(Map.of("people", people, "jobs", jobs, "unrelated", unrelated))).setNodeData(new HashMap<>());
                var update = staffView().data().putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Nicht im Haushalt");
                var keptRows = kept.stream().map(rows(update)::get).toList();
                update.putLiteral("children", keptRows.isEmpty() ? null : keptRows);
                keptRows.forEach(row -> List.of("name", "details").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
                staffEvent(EVENT_ACCEPT, update);

                assertEquals(Map.of("people", kept.stream().map(people::get).toList(), "unrelated", unrelated,
                        "jobs", other == summary ? jobs : kept.stream().map(jobs::get).toList()), task.getProcessData());
            }
        }
    }

    @Test
    void computedRowsFollowACorrectionOfTheParticipant() throws Exception {
        usePeople("Ada", "Kim", "Tom");
        // Kim becomes Kimberly and stays so in the next round.
        staffEvent(EVENT_REQUEST_CORRECTION, correctKim().putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Wer wohnt dort?"));
        assertEquals(List.of("Ada", "Kimberly", "Tom"), firstNames(deriveStaffInputs(staffView(), staffView().data())));

        var view = participantView();
        var input = view.data().putLiteral("people", people("Kim", "Tom", "Eve")).putLiteral(choice("people"), "changed");
        assertEquals(List.of("Kimberly", "Tom", "Eve"), firstNames(deriveLikeTheController(view, input)));
        rows(input).getFirst().getValues().putLiteral(choice("firstName"), "kept");
        participantEvent(view, input);

        var staffView = staffView();
        var update = staffView.data().putLiteral(choice("people"), "correct");
        assertEquals(List.of("Kimberly", "Tom", "Eve"), firstNames(deriveStaffInputs(staffView, update)));
        assertNull(update.getLiteral(choice("children")), "The list has other rows, so it needs another rating");
        assertNotNull(listError(EVENT_ACCEPT, update));
        staffEvent(EVENT_ACCEPT, rateDerivedRows(update, "correct"));
        assertEquals(List.of("Kimberly", "Tom", "Eve"), acceptedNames());
        assertEquals(people("Kim", "Tom", "Eve"), task.getProcessData().get("people"));
    }

    @Test
    void aComputedListThatStaffEmptiedStaysEmptyAfterTheHandover() throws Exception {
        usePeople("Ada", "Kim");
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Bitte prüfen")
                .putLiteral("children", null).putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Keine Kinder"));
        var view = participantView();
        var input = view.data();
        assertEquals(List.of(), firstNames(deriveLikeTheController(view, input)));
        participantEvent(view, input.putLiteral(choice("people"), "kept").putLiteral(note("people"), "Stimmt so").putLiteral(choice("children"), "kept"));

        var update = othersCorrect(staffView().data());
        assertEquals(List.of(), firstNames(deriveStaffInputs(staffView(), update)));
        staffEvent(EVENT_ACCEPT, update);
        assertTrue(DataReviewForm.rows(task.getProcessData().get("children")).isEmpty());
    }

    @Test
    void anEmptyComputedListIsComputedAgainAfterAHandover() throws Exception {
        usePeople();
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("children"), "correct")
                .putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Wer wohnt dort?"));
        var view = participantView();
        var input = view.data().putLiteral("people", people("Ada")).putLiteral(choice("people"), "changed");
        assertEquals(List.of("Ada"), firstNames(deriveLikeTheController(view, input)));
        participantEvent(view, input);

        var update = staffView().data().putLiteral(choice("people"), "correct");
        assertNull(update.getLiteral(choice("children")), "Nobody has rated the new row");
        staffEvent(EVENT_ACCEPT, rateDerivedRows(update, "correct"));
        assertEquals(List.of("Ada"), acceptedNames());
    }

    @Test
    void aComputedListInAGroupIsComputedAgainAfterAHandover() throws Exception {
        usePeople("Ada", "Kim");
        groupChildren();
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Wer wohnt dort?")));
        var view = participantView();
        var input = view.data().putLiteral("people", people("Ada")).putLiteral(choice("people"), "changed");
        assertEquals(List.of("Ada"), firstNames(deriveLikeTheController(view, input)));
        participantEvent(view, input);

        var update = staffView().data().putLiteral(choice("people"), "correct");
        assertNull(update.getLiteral(choice("family")), "The group has other rows, so it needs another rating");
        staffEvent(EVENT_ACCEPT, othersCorrect(update));
        assertEquals(List.of("Ada"), acceptedNames());
        assertEquals(people("Ada"), task.getProcessData().get("people"));
    }

    @Test
    void aComputedListInAGroupKeepsWhatStaffCorrected() throws Exception {
        for (var rowsOfStaff : List.of(List.<String>of(), List.of("Ada", "Kimberly"))) {
            usePeople("Ada", "Kim");
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff);
            task.getProcessData().remove("children");
            groupChildren();
            var update = staffView().data();
            showDerivedRows(update);
            if (rowsOfStaff.isEmpty()) {
                update.putLiteral("children", null);
            } else {
                putInRow(update, 1, "firstName", "Kimberly");
            }
            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(update.putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Register")
                    .putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Wer wohnt dort?")));
            var view = participantView();
            assertEquals(rowsOfStaff, firstNames(deriveLikeTheController(view, view.data())));
            participantEvent(view, view.data().putLiteral("people", people("Kim", "Tom")).putLiteral(choice("people"), "changed").putLiteral(choice("family"), "kept"));

            staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
            var accepted = DataReviewForm.rows(task.getProcessData().get("children"));
            assertEquals(rowsOfStaff.isEmpty() ? 0 : 2, accepted.size(), "A list that staff emptied stays empty");
            if (!rowsOfStaff.isEmpty()) {
                assertEquals(List.of("Kimberly", "Tom"), acceptedNames());
            }
        }
    }

    @Test
    void aGroupThatSomebodyEditsMustNotKeepRowsThatAreNoLongerComputed() throws Exception {
        usePeople("Ada", "Kim");
        groupChildren();
        var update = staffView().data();
        showDerivedRows(update);
        putInRow(update, 0, "firstName", "Adele");
        correctPeople(update.putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Register"), "Ada");
        for (var event : List.of(EVENT_ACCEPT, EVENT_REQUEST_CORRECTION)) {
            var error = ((DerivedRuntimeElementData) staffErrors(event, update).getDetails()).getElementStates().get(choice("family")).getError();
            assertTrue(error.contains("(Datensatz 2)"), error);
        }
        rows(update).removeLast();
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(List.of("Adele"), acceptedNames());

        // The rows of participants disappear on their own, because they changed the people themselves.
        usePeople("Ada", "Kim");
        groupChildren();
        task.setNodeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).getProcessData().remove("children");
        var request = staffView().data();
        List.of("people", "family").forEach(id -> request.putLiteral(choice(id), "correction_needed").putLiteral(note(id), "Wer wohnt dort?"));
        staffEvent(EVENT_REQUEST_CORRECTION, request);
        var view = participantView();
        var input = view.data().putLiteral(choice("family"), "changed").putLiteral("people", people("Ada")).putLiteral(choice("people"), "changed");
        putInRow(input, 0, "firstName", "Adele");
        var message = assertThrows(ResponseException.class, () -> participantEvent(view, input)).getMessage();
        assertTrue(message.contains("„family“"), message);
        participantEvent(view, input);
        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
        assertEquals(List.of("Adele"), acceptedNames());
    }

    @Test
    void aComputedListInAGroupFollowsItsSourceWhileSomebodyEditsOtherValuesOfTheGroup() throws Exception {
        for (var names : List.of(new String[]{"Ada", "Kim", "Tom"}, new String[]{"Eve"})) {
            for (var isStaff : List.of(true, false)) {
                useFamily();
                var request = staffView().data();
                List.of("people", "family").forEach(id -> request.putLiteral(choice(id), "correction_needed").putLiteral(note(id), "Bitte prüfen"));
                staffEvent(EVENT_REQUEST_CORRECTION, request);
                var view = participantView();
                var input = view.data().putLiteral(choice("people"), "kept").putLiteral(note("people"), "Stimmt so")
                        .putLiteral("street", "Weg 2").putLiteral(choice("family"), "changed");
                AuthoredElementValues update;
                if (isStaff) {
                    participantEvent(view, input);
                    update = staffView().data().putLiteral("street", "Weg 3").putLiteral(choice("family"), "corrected").putLiteral(note("family"), "Laut Akte");
                    correctPeople(update, names);
                    var shown = firstNames(deriveStaffInputs(staffView(), update));
                    assertTrue(shown.containsAll(List.of(names)), shown.toString());
                    // Staff remove outdated rows themselves.
                    var rows = rows(update);
                    rows.removeIf(row -> !List.of(names).contains(String.valueOf(row.getValues().getLiteral("firstName"))));
                    update.putLiteral("children", rows);
                } else {
                    input.putLiteral("people", people(names)).putLiteral(choice("people"), "changed");
                    // Nobody has seen the other rows yet.
                    assertThrows(ResponseException.class, () -> participantEvent(view, input));
                    assertEquals(List.of(names), firstNames(deriveLikeTheController(view, input)));
                    participantEvent(view, input);
                    update = othersCorrect(staffView().data());
                }
                staffEvent(EVENT_ACCEPT, update);
                assertEquals(List.of(names), acceptedNames());
                assertEquals(isStaff ? "Weg 3" : "Weg 2", task.getProcessData().get("street"));
            }
        }
    }

    /** Whatever somebody edits in the group, the rows and values that they left alone follow the people. */
    @Test
    void untouchedRowsOfAComputedListInAGroupFollowEveryChangeOfTheirSource() throws Exception {
        var sources = List.of(
                List.of(List.<String>of(), List.of("Ada")),
                List.of(List.of("Ada", "Kim"), List.of("Tom", "Kim", "Adele")));
        for (var hasOwnIds : List.of(true, false)) {
            for (var isStaff : List.of(true, false)) {
                for (var source : sources) {
                    for (var edit : List.of("street", "rename", "remove", "add", "empty")) {
                        for (var editsFirst : List.of(true, false)) {
                            var name = String.join(" ", hasOwnIds ? "own IDs," : "", isStaff ? "staff," : "participant,", source.toString(), edit, editsFirst ? "first" : "last");
                            var expected = namesAfterEdit(source.getFirst(), source.getLast(), edit, editsFirst);
                            var accepted = acceptFamily(hasOwnIds, isStaff, source, edit, editsFirst);
                            // The rows only keep the order of the source until somebody adds or removes some. Staff remove outdated ones themselves.
                            var hasOwnOrder = List.of("remove", "add").contains(edit) || isStaff && !source.getLast().containsAll(source.getFirst());
                            assertEquals(hasOwnOrder ? expected.stream().sorted().toList() : expected, hasOwnOrder ? accepted.stream().sorted().toList() : accepted, name);
                        }
                    }
                }
            }
        }
    }

    @Test
    void untouchedValuesOfNestedComputedRowsFollowTheirSourceInEveryRound() throws Exception {
        for (var hasOwnIds : List.of(true, false)) {
            for (var isGroup : List.of(true, false)) {
                for (var isHandedOver : List.of(true, false)) {
                    usePets();
                    var children = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
                    // Ada becomes Adele and keeps her ID. Her second animal changes with her name.
                    children.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of("""
                            ctx.effectiveValues.people.map(row => ({id: 'person-' + row.firstName[0], values: {firstName: row.firstName,
                                pets: ['Bello', row.firstName === 'Ada' ? 'Mia' : 'Rex'].map((petName, index) => (%s))}}))
                            """.formatted(hasOwnIds ? "{id: 'pet-' + index, values: {petName}}" : "{petName}"))));
                    configuration.dataDefinition = group("data", table("people", "firstName"), isGroup ? dynamic("family", "element.children", children) : children);
                    task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                            .setProcessData(new HashMap<>(Map.of("people", people("Ada"))));
                    var update = staffView().data();
                    showDerivedRows(update);
                    deriveAgain(update);
                    update.putLiteral(choice(isGroup ? "family" : "children"), isGroup ? "corrected" : "correct").putLiteral(note("family"), "Laut Pass");
                    var bello = pets(update, 0).getFirst().getValues().putLiteral("petName", "Bella");
                    if (!isGroup) {
                        bello.putLiteral(choice("petName"), "corrected").putLiteral(note("petName"), "Laut Pass");
                    }
                    deriveAgain(update);
                    if (isHandedOver) {
                        staffEvent(EVENT_CONFIRM_REMAINING, update.putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Rufname?"));
                        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data());
                        var view = participantView();
                        var input = view.data().putLiteral("people", people("Adele")).putLiteral(choice("people"), "changed").putLiteral(choice(isGroup ? "family" : "children"), "kept");
                        if (!isGroup) {
                            pets(input, 0).getFirst().getValues().putLiteral(choice("petName"), "kept");
                        }
                        participantEvent(view, input);
                        update = staffView().data();
                    } else {
                        correctPeople(update, "Adele");
                    }
                    deriveAgain(update);
                    if (!hasOwnIds && isGroup && !isHandedOver) {
                        // Without an ID of its own, Rex is another animal than Mia. Staff remove outdated rows themselves.
                        pets(update, 0).removeIf(pet -> "Mia".equals(pet.getValues().getLiteral("petName")));
                    }
                    staffEvent(EVENT_CONFIRM_REMAINING, update);
                    staffEvent(EVENT_ACCEPT, staffView().data());

                    assertEquals(List.of(Map.of("firstName", "Adele", "pets", List.of(Map.of("petName", "Bella"), Map.of("petName", "Rex")))),
                            task.getProcessData().get("children"), "own IDs: " + hasOwnIds + ", group: " + isGroup + ", handed over: " + isHandedOver);
                }
            }
        }
    }

    /** The people of the source with what somebody edited: Kim becomes Kimberly or is removed, and Bob is added. */
    private static List<String> namesAfterEdit(List<String> before, List<String> after, String edit, boolean editsFirst) {
        var shown = editsFirst ? before : after;
        if (edit.equals("empty")) {
            return shown.isEmpty() ? after : List.of();
        }
        var names = new ArrayList<>(after);
        if (shown.contains("Kim") && edit.equals("rename")) {
            names.replaceAll(name -> name.equals("Kim") ? "Kimberly" : name);
        } else if (shown.contains("Kim") && edit.equals("remove")) {
            names.remove("Kim");
        } else if (edit.equals("add")) {
            names.add("Bob");
        }
        return names;
    }

    /** Edits the group and changes the people in one of both orders, and returns the names in the accepted list. */
    private List<String> acceptFamily(boolean hasOwnIds, boolean isStaff, List<List<String>> source, String edit, boolean editsFirst) throws Exception {
        useFamily();
        task.getProcessData().put("people", people(source.getFirst().toArray(String[]::new)));
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setValue(new ElementValueFunctions()
                .setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of("(ctx.effectiveValues.people ?? []).map(row => ("
                        + (hasOwnIds ? "{id: 'person-' + row.firstName[0], values: {firstName: row.firstName}}" : "{firstName: row.firstName}") + "))")));
        var request = staffView().data();
        List.of("people", "family").forEach(id -> request.putLiteral(choice(id), "correction_needed").putLiteral(note(id), "Bitte prüfen"));
        staffEvent(EVENT_REQUEST_CORRECTION, request);
        var view = participantView();
        var input = view.data();
        if (isStaff) {
            List.of("people", "family").forEach(id -> input.putLiteral(choice(id), "kept").putLiteral(note(id), "Stimmt so"));
            participantEvent(view, input);
        }

        var update = isStaff ? staffView().data() : input;
        update.putLiteral(choice("family"), isStaff ? "corrected" : "changed").putLiteral(note("family"), "Laut Akte");
        for (var isEdit : List.of(editsFirst, !editsFirst)) {
            if (isEdit) {
                update.putLiteral("street", "Weg 2");
                var rows = update.getLiteral("children") == null ? new ArrayList<ReplicatingContainerLayoutElementValue>() : rows(update);
                var kim = rows.stream().filter(row -> "Kim".equals(row.getValues().getLiteral("firstName"))).findFirst();
                switch (edit) {
                    case "rename" -> kim.ifPresent(row -> row.getValues().putLiteral("firstName", "Kimberly"));
                    case "remove" -> kim.ifPresent(rows::remove);
                    case "add" -> rows.add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001").setValues(new AuthoredElementValues().putLiteral("firstName", "Bob")));
                    case "empty" -> rows.clear();
                    default -> { }
                }
                update.putLiteral("children", rows.isEmpty() ? null : rows);
            } else {
                update.putLiteral("people", people(source.getLast().toArray(String[]::new))).putLiteral(choice("people"), isStaff ? "corrected" : "changed").putLiteral(note("people"), "Laut Register");
            }
            // The form derives after each edit and takes over the inputs that the server replaces.
            if (isStaff) {
                deriveStaffInputs(staffView(), update);
            } else {
                deriveLikeTheController(view, update);
            }
            if (isStaff && !isEdit && update.getLiteral("children") != null) {
                // Staff remove the rows themselves whose person is not in the source anymore.
                var rows = rows(update);
                rows.removeIf(row -> row.getValues().getLiteral("firstName") instanceof String person && source.getFirst().contains(person) && !source.getLast().contains(person));
                update.putLiteral("children", rows.isEmpty() ? null : rows);
            }
        }
        if (isStaff) {
            othersCorrect(update);
        } else {
            participantEvent(view, update);
            update = othersCorrect(staffView().data());
        }
        staffEvent(EVENT_ACCEPT, update);
        assertEquals(people(source.getLast().toArray(String[]::new)), task.getProcessData().get("people"));
        assertEquals("Weg 2", task.getProcessData().get("street"));
        return task.getProcessData().get("children") == null ? List.of() : acceptedNames().stream().map(String::valueOf).toList();
    }

    @Test
    void anObjectionToAComputedListStaysOpenWhenItsDefaultAddsRows() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        for (var isGroup : List.of(false, true)) {
            for (var answer : List.of("kept", "agreed", "changed", "changed everything else", "changed elsewhere")) {
                if (!isGroup && answer.equals("changed elsewhere")) {
                    continue;
                }
                useFamily();
                if (!isGroup) {
                    usePeople("Ada", "Kim");
                }
                var id = isGroup ? "family" : "children";
                var update = staffView().data();
                showDerivedRows(update);
                rows(update).removeLast();
                if (!isGroup) {
                    rateRows(update, "correct");
                }
                staffEvent(EVENT_REQUEST_CORRECTION, update.putLiteral(choice(id), "corrected").putLiteral(note(id), "Kim wohnt dort nicht")
                        .putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Wer fehlt?"));

                var view = participantView();
                var input = view.data().putLiteral("people", people("Ada", "Kim", "Tom")).putLiteral(choice("people"), "changed");
                deriveLikeTheController(view, input.putLiteral(choice(id), answer.split(" ")[0]).putLiteral(note(id), "Kim wohnt hier"));
                if (answer.equals("changed")) {
                    rows(input).add(newChild("Kim"));
                    rows(input).getLast().getValues().putLiteral(choice("firstName"), "changed");
                } else if (answer.equals("changed everything else")) {
                    input.putLiteral("children", null);
                } else if (answer.equals("changed elsewhere")) {
                    input.putLiteral("street", "Weg 2");
                }
                participantEvent(view, input);

                var action = DataReviewState.from(task.getNodeData()).history().stream().filter(entry -> !entry.staff() && entry.elementId().equals(id)).findFirst().orElseThrow().action();
                assertEquals(Map.of("kept", DataReviewState.Action.Objected, "agreed", DataReviewState.Action.Agreed).getOrDefault(answer, DataReviewState.Action.Changed), action);
                var accept = othersCorrect(staffView().data());
                if (!isGroup && !answer.equals("changed everything else")) {
                    rateDerivedRows(accept, "correct");
                }
                if (answer.equals("agreed") || answer.equals("changed")) {
                    staffEvent(EVENT_ACCEPT, accept);
                } else {
                    var errors = ((DerivedRuntimeElementData) staffErrors(EVENT_ACCEPT, accept).getDetails()).getElementStates();
                    assertTrue(errors.get(choice(id)).getError().contains("nicht zugestimmt"), errors.get(choice(id)).getError());
                }
            }
        }
    }

    @Test
    void aComputedListThatStaffEmptiedStaysEmptyInAllLaterRounds() throws Exception {
        // Without people, the reference has no value and the function returns an empty list.
        var function = new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of(
                "(ctx.effectiveValues.people ?? []).map(row => ({firstName: row.firstName}))"));
        for (var variant : List.of("list", "group", "list with function", "group with function")) {
            var isGroup = variant.startsWith("group");
            usePeople("Ada");
            task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).getProcessData().remove("children");
            if (variant.endsWith("function")) {
                element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setValue(function);
            }
            if (isGroup) {
                groupChildren();
            }
            var decidingId = isGroup ? "family" : "children";
            var update = staffView().data().putLiteral("children", null).putLiteral(choice(decidingId), "corrected").putLiteral(note(decidingId), "Keine Kinder");
            for (var names : List.of(new String[0], new String[]{"Tom"}, new String[]{"Tom", "Eve"})) {
                staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(update.putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Wer wohnt dort?")));
                var view = participantView();
                var input = view.data().putLiteral("people", people(names)).putLiteral(choice("people"), "changed");
                participantEvent(view, input.putLiteral(choice(decidingId), "kept"));
                update = staffView().data();
            }
            staffEvent(EVENT_ACCEPT, othersCorrect(update));
            assertEquals(List.of(), DataReviewForm.rows(task.getProcessData().get("children")), variant);
        }
    }

    @Test
    void scriptsSeeTheIdsThatADefaultReturns() throws Exception {
        usePeople("Ada");
        var id = "019b4a00-0000-7000-8000-000000000001";
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setValue(new ElementValueFunctions()
                .setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of(
                        "ctx.effectiveValues.people.map(row => ({id: '" + id + "', values: {firstName: row.firstName}}))")));
        var matched = text("matched", "Zuordnung");
        matched.setValue(new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of(
                "ctx.effectiveValues.children?.some(row => row.id === '" + id + "') ? 'zugeordnet' : 'unbekannt'")));
        configuration.dataDefinition.addChild(matched);
        task.getProcessData().remove("matched");

        assertEquals("zugeordnet", deriveStaffInputs(staffView(), staffView().data()).getEffectiveValues().get("matched"));
        staffEvent(EVENT_REQUEST_CORRECTION, rateDerivedRows(staffView().data(), "correct").putLiteral(choice("matched"), "correct")
                .putLiteral(choice("people"), "correction_needed").putLiteral(note("people"), "Bitte prüfen"));
        var view = participantView();
        assertEquals("zugeordnet", deriveLikeTheController(view, view.data()).getEffectiveValues().get("matched"));
    }

    @Test
    void aLockedFileMayBelongToOtherDataAfterACorrection() throws Exception {
        configuration.dataDefinition = group("data", text("name", "Name"), text("city", "Ort"), dynamic("proofs",
                "[{...element.children[0], id: 'proof', label: 'Nachweis', destinationKey: ctx.effectiveValues.name === 'Neu' ? 'newProof' : 'oldProof'}]", upload("placeholder")));
        var oldProof = UUID.randomUUID();
        var newProof = UUID.randomUUID();
        task.getProcessData().putAll(Map.of("oldProof", List.of(file(oldProof, "alt.pdf")), "newProof", List.of(file(newProof, "neu.pdf"))));
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen")));
        var view = participantView();
        var input = view.data().putLiteral(choice("name"), "changed").putLiteral("name", "Neu");
        assertTrue(json(Map.of("input", input)).toString().contains(oldProof.toString()));

        deriveLikeTheController(view, input);
        // The controller checks the files in the inputs, so the locked field must not refer to the old one anymore.
        assertTrue(json(Map.of("input", input)).toString().contains(newProof.toString()));
        assertFalse(json(Map.of("input", input)).toString().contains(oldProof.toString()));
        assertNull(participantErrors(view, input), "Nobody has to look at a locked field again");
    }

    private static AuthoredElementValues rateRow(int index, AuthoredElementValues data) {
        List.of("kind", "person").forEach(id -> putInRow(data, index, choice(id), "correct"));
        return data;
    }

    @Test
    void anUnchangedReviewKeepsTheValuesOfDynamicStructuresInRows() throws Exception {
        useChildren();
        var pets = """
                {type: %d, id: 'pets', label: 'Haustiere', destinationKey: 'pets', children: [{...element.children[0], id: 'petName', destinationKey: 'petName'}]}
                """.formatted(ElementType.ReplicatingContainerLayout.getKey());
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setChildren(List.of(
                text("firstName", "Vorname"),
                dynamic("details", "ctx.effectiveValues.firstName === 'Robin' ? [%s] : [{...element.children[0], id: 'school', destinationKey: 'school'}]".formatted(pets),
                        text("placeholder", "Platzhalter", null))));
        // The chip has no field, so it must stay with its row.
        task.getProcessData().put("children", List.of(
                Map.of("firstName", "Robin", "pets", List.of(Map.of("petName", "Bello", "chip", 21), Map.of("petName", "Mia", "chip", 22))),
                Map.of("firstName", "Kim", "school", "Musterschule")));
        var children = task.getProcessData().get("children");

        var data = staffView().data();
        rows(data).forEach(row -> List.of("firstName", "details").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));
        assertEquals("Musterschule", rows(data).get(1).getValues().getLiteral("school"));
        staffEvent(EVENT_REQUEST_CORRECTION, data.putLiteral(choice("children"), "correct")
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Stimmt so"));

        var next = staffView().data();
        assertEquals("Musterschule", rows(next).get(1).getValues().getLiteral("school"));
        var result = staffEvent(EVENT_ACCEPT, next.putLiteral(choice("name"), "correct"));

        assertEquals(json(Map.of("children", children)).get("children"), json(result.getProcessData()).get("children"));
    }

    @Test
    void eachRowUsesTheDataKeysOfItsOwnDynamicStructure() throws Exception {
        useChildren();
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setChildren(List.of(
                text("firstName", "Vorname"),
                dynamic("details", "[{...element.children[0], id: 'detail', destinationKey: ctx.effectiveValues.firstName === 'Kim' ? 'school' : 'employer'}]",
                        text("placeholder", "Platzhalter", null))));
        var children = List.of(Map.of("firstName", "Kim", "school", "ABC"), Map.of("firstName", "Robin", "employer", "DEF"));
        task.getProcessData().put("children", children);

        var data = staffView().data();
        assertEquals("ABC", rows(data).get(0).getValues().getLiteral("detail"));
        assertEquals("DEF", rows(data).get(1).getValues().getLiteral("detail"));
        rows(data).forEach(row -> List.of("firstName", "details").forEach(id -> row.getValues().putLiteral(choice(id), "correct")));

        assertEquals(children, staffEvent(EVENT_ACCEPT, data.putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct"))
                .getProcessData().get("children"));
    }

    @Test
    void fieldsThatAppearInADynamicStructureThroughACorrectionKeepTheirProcessData() throws Exception {
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        configuration.dataDefinition = group("data", text("city", "Ort"), dynamic("address",
                "ctx.effectiveValues.city === 'Neustadt' ? [...element.children, {...element.children[0], id: 'district', label: 'Ortsteil', destinationKey: 'district'}] : element.children",
                text("street", "Straße")));
        task.setProcessData(new HashMap<>(Map.of("city", "Musterstadt", "street", "Weg 1", "district", "Nord")));

        // The form got no value for the new field, so it cannot send one.
        var update = staffView().data().putLiteral("city", "Neustadt").putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Umgezogen")
                .putLiteral("street", "Weg 2").putLiteral(choice("address"), "corrected").putLiteral(note("address"), "Umgezogen");
        assertFalse(update.containsKey("district"));
        assertEquals("Nord", deriveStaffInputs(staffView(), update.clone()).getEffectiveValues().get("district"));
        assertEquals(Map.of("city", "Neustadt", "street", "Weg 2", "district", "Nord"),
                staffEventResult(EVENT_ACCEPT, update.clone()).getProcessData());
        // Clearing the field is a change like any other, once the form shows it.
        assertNull(staffEventResult(EVENT_ACCEPT, deriveAgain(update.clone()).putLiteral("district", null)).getProcessData().get("district"));

        requestCityCorrection();
        var view = participantView();
        participantEvent(view, changeCity(view).putLiteral("street", "Weg 2").putLiteral(choice("address"), "changed"));
        assertEquals(Map.of("city", "Neustadt", "street", "Weg 2", "district", "Nord"), DataReviewState.from(task.getNodeData()).values());
    }

    @Test
    void ratesListsThatADynamicStructureLocksAsAWhole() throws Exception {
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        useChildren();
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class)
                .setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("({...element, disabled: ctx.effectiveValues.name !== 'Frei'})")));

        var displayed = deriveStaffInputs(staffView(), staffView().data());
        var frame = assertInstanceOf(ReviewFrameLayoutElement.class, displayed.getElementStates().get(choice("children")).getOverride());
        assertEquals(List.of("correct", "correction_needed"), frame.getOptions().stream().map(ReviewFrameStatus::value).toList());
        assertNull(frame.getInstruction());
        assertInstanceOf(TextInputElement.class, displayedList(displayed.getElementStates(), "children").getChildren().getFirst(), "The form would disable choices inside the list");

        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("children"), "correct")
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));

        var view = participantView();
        var states = deriveLikeTheController(view, view.data()).getElementStates();
        assertEquals(List.of("kept"), assertInstanceOf(ReviewFrameLayoutElement.class, states.get(choice("children")).getOverride())
                .getOptions().stream().map(ReviewFrameStatus::value).toList());
        assertInstanceOf(TextInputElement.class, displayedList(states, "children").getChildren().getFirst());
        participantEvent(view, view.data().putLiteral("name", "Ida Muster").putLiteral(choice("name"), "changed").putLiteral(choice("children"), "kept"));

        assertEquals(Set.of("name", "children"), DataReviewState.from(task.getNodeData()).fields().stream()
                .map(DataReviewState.Field::elementId).collect(Collectors.toSet()));
        var result = staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
        assertEquals(List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")), result.getProcessData().get("children"));
    }

    @Test
    void ratesTheRowsOfAListAsSoonAsItsDynamicStructureUnlocksIt() throws Exception {
        useChildren();
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setDisabled(true)
                .setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("({...element, disabled: ctx.effectiveValues.name !== 'Frei'})")));

        var update = staffView().data().putLiteral("name", "Frei").putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Neu")
                .putLiteral(choice("children"), "correct");
        assertEquals(2, unratedRows(update).size());
        putInRow(update, 0, choice("firstName"), "correct");
        putInRow(update, 1, choice("firstName"), "corrected");
        putInRow(update, 1, note("firstName"), "Tippfehler");
        putInRow(update, 1, "firstName", "Robyn");
        var states = deriveStaffInputs(staffView(), update.clone()).getElementStates().get("children").getSubStates();
        assertTrue(states.getFirst().getStates().get("firstName").getDisabled());
        assertFalse(states.getLast().getStates().get("firstName").getDisabled());

        assertEquals(List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robyn")),
                staffEvent(EVENT_ACCEPT, update).getProcessData().get("children"));
    }

    @Test
    void ratesListsInsideRowsAsAWholeWhereADynamicStructureLocksThem() throws Exception {
        usePets();
        element(configuration.dataDefinition, "pets", ReplicatingContainerLayoutElement.class)
                .setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("({...element, disabled: ctx.effectiveValues.firstName === 'Robin'})")));
        task.getProcessData().put("children", List.of(
                Map.of("firstName", "Robin", "pets", List.of(Map.of("petName", "Bello"))),
                Map.of("firstName", "Kim", "pets", List.of(Map.of("petName", "Mia")))));

        var update = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
        rateRows(update, "correct");
        var rows = deriveStaffInputs(staffView(), update.clone()).getElementStates().get("children").getSubStates();
        assertInstanceOf(TextInputElement.class, displayedList(rows.getFirst().getStates(), "pets").getChildren().getFirst());
        assertInstanceOf(ReviewFrameLayoutElement.class, displayedList(rows.getLast().getStates(), "pets").getChildren().getFirst());

        assertEquals(List.of(rows(update).get(1).getId()), unratedRows(update).stream().map(ComputedElementSubState::getId).toList());
        ratePets(update, 1, "correct");
        staffEvent(EVENT_ACCEPT, update);
    }

    @Test
    void fieldsThatAListOnlyAddsToItsRowsAtRuntimeAreRatedLikeAllOthers() throws Exception {
        configuration.editableFields = DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL;
        useChildren();
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setOverride(new ElementOverrideFunctions()
                .setJavascriptCode(JavascriptCode.of("({...element, children: [...element.children, {type: %d, id: 'school', label: 'Schule', destinationKey: 'school'}]})"
                        .formatted(ElementType.Text.getKey()))));
        task.getProcessData().put("children", List.of(Map.of("firstName", "Kim", "school", "Musterschule")));

        var update = staffView().data().putLiteral(choice("children"), "correct")
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen");
        assertEquals("Musterschule", rows(update).getFirst().getValues().getLiteral("school"));
        putInRow(update, 0, choice("firstName"), "correct");
        putInRow(update, 0, "school", "Unbemerkt");
        assertEquals(List.of("firstName", "school"), rowFieldIds(deriveStaffInputs(staffView(), update.clone())));
        assertEquals(Set.of(choice("school")), assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_REQUEST_CORRECTION, update).getDetails())
                .getElementStates().get("children").getSubStates().getFirst().getStates().keySet());
        putInRow(update, 0, choice("school"), "correct");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        var view = participantView();
        var input = view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Stimmt so").putLiteral(choice("children"), "kept");
        putInRow(input, 0, choice("firstName"), "kept");
        assertEquals(List.of("firstName", "school"), rowFieldIds(deriveLikeTheController(view, input)));
        putInRow(input, 0, "school", "Neue Schule");
        putInRow(input, 0, choice("school"), "changed");
        participantEvent(view, input);
        assertEquals("Kinder › Datensatz 1 › Schule", DataReviewState.from(task.getNodeData()).history().getLast().label());

        var accept = staffView().data().putLiteral(choice("name"), "correct");
        putInRow(accept, 0, choice("school"), "correct");
        assertEquals(List.of(Map.of("firstName", "Kim", "school", "Neue Schule")),
                staffEvent(EVENT_ACCEPT, accept).getProcessData().get("children"));
    }

    @Test
    void dynamicStructuresOfListsSeeTheirOwnElements() throws Exception {
        useChildren();
        var lastName = text("lastName", "Nachname").setRequired(true);
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class)
                .setChildren(List.of(text("firstName", "Vorname"), (TextInputElement) lastName))
                .setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of(
                        "({...element, children: element.children.filter(child => child.id === 'firstName')})")));

        assertEquals(List.of("firstName"), rowFieldIds(deriveStaffInputs(staffView(), staffView().data())));
        // The last name is required but not displayed, so nobody has to rate or fill it.
        staffEvent(EVENT_CONFIRM_REMAINING, staffView().data());
        staffEvent(EVENT_REQUEST_CORRECTION, draft().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
        var view = participantView();
        assertEquals(List.of("firstName"), rowFieldIds(deriveLikeTheController(view, view.data())));
        participantEvent(view, view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Stimmt so"));

        assertEquals(List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")),
                staffEvent(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct")).getProcessData().get("children"));
    }

    @Test
    void dynamicStructuresOfListsInAddedRowsSeeTheirOwnElements() throws Exception {
        usePets();
        element(configuration.dataDefinition, "pets", ReplicatingContainerLayoutElement.class).setOverride(new ElementOverrideFunctions()
                .setJavascriptCode(JavascriptCode.of("({...element, children: element.children.filter(child => child.id === 'petName')})")));
        var update = staffView().data().putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Ein Kind fehlt");
        rows(update).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral("firstName", "Eve").putLiteral("pets", List.of(
                        new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000002")
                                .setValues(new AuthoredElementValues().putLiteral("petName", "Rex"))))));

        var added = deriveStaffInputs(staffView(), update).getElementStates().get("children").getSubStates().getLast().getStates();
        assertEquals(List.of(choice("petName")), displayedList(added, "pets").getChildren().stream().map(BaseElement::getId).toList());
        assertTrue(added.get("pets").getSubStates().getFirst().getStates().containsKey("petName"));
    }

    @Test
    void framesEachFieldWithWhatIsLeftToDoAndKeepsTheHistoryInItsDialog() throws Exception {
        var staffFrame = frame(staffView().layout(), "city");
        assertEquals("Nicht bewertet", staffFrame.getPending().label());
        assertEquals(ReviewFrameTone.Neutral, staffFrame.getPending().tone());
        assertTrue(staffFrame.getShowStatusLabel());
        assertNull(staffFrame.getHistory());

        requestCityCorrection();
        var view = participantView();
        var participantFrame = frame(view.layout(), "city");
        assertTrue(participantFrame.getRequired());
        assertTrue(participantFrame.getShowStatusLabel());
        assertEquals("Korrektur nötig", participantFrame.getPending().label());
        assertEquals(ReviewFrameTone.Warning, participantFrame.getPending().tone());
        assertEquals("Bitte prüfen", participantFrame.getRequest());
        assertEquals("Prüfung", participantFrame.getHistory().getFirst().actor());
        assertEquals("Korrektur nötig", participantFrame.getHistory().getFirst().action());
        assertEquals(List.of("changed", "kept"), options(view.layout(), choice("city")));

        participantEvent(view, changeCity(view));
        var secondRound = frame(staffView().layout(), "city");
        assertEquals("Neu zu prüfen", secondRound.getPending().label());
        assertEquals(ReviewFrameTone.Neutral, secondRound.getPending().tone());
        assertEquals("Geändert", secondRound.getHistory().getFirst().action());
        assertEquals("Ada Beispiel", secondRound.getHistory().getLast().actor());
    }

    @Test
    void framesTakeTheWidthOfTheirField() throws Exception {
        configuration.dataDefinition = group("data", text("name", "Name"), (TextInputElement) text("city", "Ort").setWeight(6.0));

        var staffLayout = staffView().layout();
        assertEquals(6.0, frame(staffLayout, "city").getWeight());
        assertNull(element(staffLayout, "city", TextInputElement.class).getWeight());
        assertNull(frame(staffLayout, "name").getWeight());

        requestCityCorrection();
        var participantLayout = participantView().layout();
        assertEquals(6.0, frame(participantLayout, "city").getWeight());
        assertNull(element(participantLayout, "city", TextInputElement.class).getWeight());
        assertEquals(6.0, ((BaseFormElement) configuration.dataDefinition.getChildren().get(1)).getWeight(), "The configuration stays unchanged");
    }

    @Test
    void passesCommentsAsPlainTextInTheDisplayedExchange() throws Exception {
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "[Klick](https://boese.example)")));

        var frame = frame(participantView().layout(), "city");
        assertNull(frame.getDetails());
        assertEquals("[Klick](https://boese.example)", frame.getHistory().getFirst().comment());
        assertEquals("[Klick](https://boese.example)", frame.getRequest());
    }

    // endregion

    @Test
    void keepsEveryFileThatWasHandedOverButOnlyTheAcceptedOnesInUse() throws Exception {
        var submitted = UUID.randomUUID();
        var byStaff = UUID.randomUUID();
        var byParticipant = UUID.randomUUID();
        useUploads();
        task.getProcessData().put("children", List.of(Map.of("proof", List.of(file(submitted, "impfpass.pdf"))), Map.of()));

        // Staff replace the submitted file of a row, and the participant replaces it once more under the same name.
        var update = staffView().data().putLiteral(choice("children"), "correct").putLiteral(choice("document"), "correct");
        putInRow(update, 0, choice("proof"), "corrected");
        putInRow(update, 0, note("proof"), "Aktueller Impfpass");
        putInRow(update, 0, "proof", List.of(file(byStaff, "impfpass-neu.pdf")));
        putInRow(update, 1, choice("proof"), "correction_needed");
        putInRow(update, 1, note("proof"), "Bitte hochladen");
        staffEvent(EVENT_REQUEST_CORRECTION, update);
        verify(attachmentService).retain(17L, Set.of(byStaff));
        // The inputs may lack files of fields that were left as they are, so the handed over values decide.
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(byStaff), Map.of());

        var view = participantView();
        var input = view.data();
        putInRow(input, 0, choice("proof"), "changed");
        putInRow(input, 0, "proof", List.of(file(byParticipant, "impfpass-neu.pdf")));
        putInRow(input, 1, choice("proof"), "kept");
        putInRow(input, 1, note("proof"), "Liegt nicht vor");
        participantEvent(view, input);
        verify(attachmentService).retain(17L, Set.of(byParticipant));
        verify(attachmentService, never()).replace(17L, List.of(submitted));
        clearInvocations(attachmentService);

        var accept = staffView().data();
        putInRow(accept, 0, choice("proof"), "correct");
        putInRow(accept, 1, choice("proof"), "correct");
        staffEvent(EVENT_ACCEPT, accept);
        // The service flags the own uploads of the task, the node names the submitted file it replaces.
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(byParticipant), Map.of());
        verify(attachmentService).replace(17L, List.of(submitted));

        var changes = DataReviewState.from(task.getNodeData()).history().stream().flatMap(entry -> entry.changes().stream()).toList();
        assertEquals(List.of("impfpass.pdf", "impfpass-neu.pdf"), changes.stream().map(DataReviewState.Change::oldText).toList());
        assertEquals(List.of("impfpass-neu.pdf", "impfpass-neu.pdf (neu)"), changes.stream().map(DataReviewState.Change::newText).toList());
        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "accepted"));
        assertTrue(summary.contains("Geänderte Anlagen"), summary);
        assertTrue(summary.lines().anyMatch(line -> line.contains("Runde 1 · Prüfung") && line.contains(submitted.toString())), summary);
        assertTrue(summary.lines().anyMatch(line -> line.contains("Runde 1 · Beteiligte") && line.contains(byParticipant.toString())), summary);
        List.of(submitted, byStaff, byParticipant).forEach(key -> assertTrue(summary.contains("/api/process-instance-attachments/" + key + "/file/"), summary));
        assertEquals(2, summary.split("/api/process-instance-attachments/" + byStaff + "/file/", -1).length - 1, summary);
    }

    @Test
    void linksEachFileAtItsMostSpecificFieldWhenRowsAndFilesChangeTogether() throws Exception {
        var before = UUID.randomUUID();
        var after = UUID.randomUUID();
        var removed = UUID.randomUUID();
        var added = UUID.randomUUID();
        useUploads();
        task.getProcessData().put("children", List.of(
                Map.of("proof", List.of(file(before, "nachweis.pdf"))),
                Map.of("proof", List.of(file(removed, "entfernt.pdf")))));

        var update = staffView().data().putLiteral(choice("document"), "correct")
                .putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Liste aktualisiert");
        putInRow(update, 0, choice("proof"), "corrected");
        putInRow(update, 0, note("proof"), "Nachweis aktualisiert");
        putInRow(update, 0, "proof", List.of(file(after, "nachweis.pdf")));
        rows(update).removeLast();
        rows(update).add(new ReplicatingContainerLayoutElementValue().setId("019b4a00-0000-7000-8000-000000000001")
                .setValues(new AuthoredElementValues().putLiteral(choice("proof"), "correct")
                        .putLiteral("proof", List.of(file(added, "nachweis.pdf")))));
        staffEvent(EVENT_ACCEPT, update);

        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                configuration, nodeEntity, instance, task, null, reviewer, null, "accepted"));
        for (var key : List.of(before, after, removed, added)) {
            var link = "/api/process-instance-attachments/" + key + "/file/";
            assertEquals(1, summary.split(link, -1).length - 1, summary);
        }
        assertTrue(summary.lines().anyMatch(line -> line.contains("Datensatz 1 › Nachweis")
                && line.contains(before.toString()) && line.contains(after.toString())), summary);
        assertTrue(summary.lines().anyMatch(line -> line.contains("Kinder. Frühere Dateien") && line.contains(removed.toString())), summary);
    }

    @Test
    void rejectedReviewsRetainFilesThatWereRemovedWithTheirRowOrWithoutReplacement() throws Exception {
        var removed = UUID.randomUUID();
        var removedWithRow = UUID.randomUUID();
        var kept = UUID.randomUUID();
        useUploads();
        task.getProcessData().put("document", List.of(file(removed, "antrag.pdf")));
        task.getProcessData().put("children", List.of(
                Map.of("proof", List.of(file(removedWithRow, "a.pdf"))), Map.of("proof", List.of(file(kept, "b.pdf")))));

        var update = staffView().data().putLiteral("document", null)
                .putLiteral(choice("document"), "corrected").putLiteral(note("document"), "Falsche Datei")
                .putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Doppelt");
        rows(update).removeFirst();
        putInRow(update, 0, choice("proof"), "correct");
        staffEvent(EVENT_REJECT, update);

        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(kept), Map.of());
        verify(attachmentService).replace(eq(17L), argThat(keys -> Set.copyOf(keys).equals(Set.of(removed, removedWithRow))));
    }

    @Test
    void keepsAReplacedFileInUseThatAnotherDataKeyReferences() throws Exception {
        var shared = UUID.randomUUID();
        var replaced = UUID.randomUUID();
        var replacement = UUID.randomUUID();
        useUploads();
        task.getProcessData().put("document", List.of(file(shared, "antrag.pdf"), file(replaced, "anhang.pdf")));
        task.getProcessData().put("archive", Map.of("files", List.of(file(shared, "antrag.pdf")), "uri", "process-instance-attachment:ungültig"));
        task.getProcessData().put("children", List.of(Map.of()));

        var update = staffView().data().putLiteral("document", List.of(file(replacement, "antrag-neu.pdf")))
                .putLiteral(choice("document"), "corrected").putLiteral(note("document"), "Falsche Dateien")
                .putLiteral(choice("children"), "correct");
        putInRow(update, 0, choice("proof"), "correct");
        staffEvent(EVENT_ACCEPT, update);

        // Only the file without another reference leaves later steps.
        verify(attachmentService).replace(17L, List.of(replaced));
    }


    @Test
    void internalListsFollowTheRowsOfAReviewedListWithTheSameDataKey() throws Exception {
        useChildren();
        var internal = new ReplicatingContainerLayoutElement();
        internal.setId("internalChildren");
        internal.setDestinationKey("children");
        internal.setChildren(List.of(text("remark", "Vermerk")));
        configuration.internalInformation = group("internal", internal);
        var kim = Map.of("firstName", "Kim", "remark", "K", "ref", 1);
        var robin = Map.of("firstName", "Robin", "remark", "R", "ref", 2);

        for (var removesReviewedRow : List.of(false, true)) {
            task.getProcessData().put("children", List.of(kim, robin));
            task.setNodeData(Map.of());
            var update = staffView().data().putLiteral(choice("name"), "correct").putLiteral(choice("children"), "correct");
            // Staff always remove the internal row of Kim.
            update.putLiteral("internalChildren", ReplicatingContainerLayoutElement._formatValue(update.getLiteral("internalChildren")).subList(1, 2));
            if (removesReviewedRow) {
                update.putLiteral(choice("children"), "corrected").putLiteral(note("children"), "Doppelt");
                rows(update).removeFirst();
            }
            rows(update).forEach(row -> row.getValues().putLiteral(choice("firstName"), "correct"));
            if (removesReviewedRow) {
                staffEvent(EVENT_ACCEPT, update);
            } else {
                // The review still shows Kim.
                assertUnsafe(update, "Interne Zusatzinformationen › internalChildren", "Kinder");
            }

            assertEquals(removesReviewedRow ? List.of(robin) : List.of(kim, robin), task.getProcessData().get("children"));
        }
    }

    /** Without an edit, nothing changes, although the function returns the rows in another order. */
    @Test
    void computedListsKeepTheOtherDataOfTheRowsThatTheyRead() throws Exception {
        useChildren();
        var children = element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class);
        children.setDisabled(true);
        children.setValue(javascript("[...$.children].reverse().map(child => ({firstName: child.firstName}))"));
        var stored = List.of(child("Kim", 1), child("Robin", 2));
        task.getProcessData().put("children", stored);

        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));

        assertEquals(stored, task.getProcessData().get("children"));
    }

    @Test
    void computedListsDoNotLoseItemsOfAnArrayThatTheyDoNotRead() throws Exception {
        var children = list("children", null, text("firstName", "Vorname", "children[*].firstName"), text("group", "Gruppe", "profiles[*].group"));
        children.setLabel("Kinder");
        children.setDisabled(true);
        var kim = Map.of("id", "k", "firstName", "Kim", "age", 5);
        var robin = Map.of("id", "r", "firstName", "Robin", "age", 9);
        var profileOfKim = Map.of("id", "k", "group", "A", "ref", 1);
        var profileOfRobin = Map.of("id", "r", "group", "B", "ref", 2);
        var row = ".map(child => ({firstName: child.firstName, group: ({k: 'A', r: 'B'})[child.id]}))";

        for (var isInternal : List.of(false, true)) {
            configuration.dataDefinition = isInternal ? group("data", text("name", "Name")) : group("data", text("name", "Name"), children);
            configuration.internalInformation = isInternal ? group("internal", children) : null;
            for (var change : List.of(".filter(child => child.age > 6)", ".slice().reverse()")) {
                for (var profiles : List.of(List.of(profileOfKim, profileOfRobin), List.of(profileOfRobin, profileOfKim))) {
                    var data = Map.<String, Object>of("name", "Ida", "children", List.of(kim, robin), "profiles", profiles);
                    var message = isInternal + change + profiles;
                    children.setValue(javascript("$.children" + change + row));
                    startReview(data);
                    staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
                    assertEquals(json(data), json(task.getProcessData()), message);

                    // Only the correction of the name changes the rows.
                    children.setValue(javascript("($.name === 'Ada' ? $.children" + change + " : $.children)" + row));
                    startReview(data);
                    var update = correct(staffView().data(), "name", "Ada");
                    rateOthersCorrect(configuration.dataDefinition.getChildren(), update);
                    if (isInternal) {
                        // Nobody sees this list during the review, so it stops nothing and is left out.
                        staffEvent(EVENT_ACCEPT, update);
                        assertEquals(json(Map.of("name", "Ada", "children", List.of(kim, robin), "profiles", profiles)), json(task.getProcessData()), message);
                    } else {
                        var problem = assertThrows(ResponseException.class, () -> staffEvent(EVENT_ACCEPT, update), message).getMessage();
                        assertTrue(problem.contains("„Kinder“ ergibt nach Ihren Änderungen andere Datensätze"), problem);
                        assertEquals(json(data), json(task.getProcessData()), message);
                    }
                }
            }
        }
    }

    /** An internal list that nobody edited shows the old values of the same records, but does not object. */
    @Test
    void aReviewedComputedListIsSavedDespiteAnUntouchedInternalListForTheSameRecords() throws Exception {
        var children = list("children", "children", text("firstName", "Vorname"));
        children.setDisabled(true);
        configuration.dataDefinition = group("data", text("name", "Name"), children);
        var data = Map.<String, Object>of("name", "Ida", "children", people("Kim", "Robin"));
        for (var internalList : List.of(
                list("internalList", "children", text("otherName", "Interner Vorname", "firstName"), text("remark", "Vermerk", "remark")),
                list("internalList", null, text("otherName", "Interner Vorname", "children[*].firstName")))) {
            configuration.internalInformation = group("internal", internalList);
            children.setValue(javascript("$.children.map(child => ({firstName: $.name === 'Ada' ? child.firstName.toUpperCase() : child.firstName}))"));
            assertAccepted(data, Map.of("name", "Ada", "children", people("KIM", "ROBIN")), update -> correct(update, "name", "Ada"), "corrected source");
            // As long as nobody changes its source, a computed list keeps the stored values, as without an internal list.
            children.setValue(javascript("$.children.map(child => ({firstName: child.firstName.toUpperCase()}))"));
            assertAccepted(data, data, update -> { }, "unedited");
        }
    }

    @Test
    void reviewedListsWithTheSameDataKeyDoNotMixTheirRows() throws Exception {
        useChildren();
        var streets = new ReplicatingContainerLayoutElement();
        streets.setId("streets");
        streets.setDestinationKey("children");
        streets.setChildren(List.of(text("street", "Straße")));
        configuration.dataDefinition.addChild(streets);
        task.getProcessData().put("children", List.of(
                Map.of("firstName", "Kim", "street", "Kimweg", "ref", 1), Map.of("firstName", "Robin", "street", "Robinweg", "ref", 2)));

        // Staff remove Kim and add Sam, but only add the street of Sam to the second list.
        var update = staffView().data().putLiteral(choice("name"), "correct");
        for (var list : Map.of("children", "firstName", "streets", "street").entrySet()) {
            var rows = ReplicatingContainerLayoutElement._formatValue(update.getLiteral(list.getKey()));
            rows.add(new ReplicatingContainerLayoutElementValue().setId(UUID.randomUUID().toString())
                    .setValues(new AuthoredElementValues().putLiteral(list.getValue(), "street".equals(list.getValue()) ? "Samweg" : "Sam")));
            rows.forEach(row -> row.getValues().putLiteral(choice(list.getValue()), "correct"));
            update.putLiteral(list.getKey(), "children".equals(list.getKey()) ? rows.subList(1, 3) : rows)
                    .putLiteral(choice(list.getKey()), "corrected").putLiteral(note(list.getKey()), "Korrigiert");
        }
        var result = staffEvent(EVENT_ACCEPT, update);

        var sam = Map.of("firstName", "Sam", "street", "Samweg");
        assertEquals(List.of(Map.of("firstName", "Robin", "street", "Robinweg", "ref", 2), sam), task.getProcessData().get("children"));
        assertEquals(List.of(Map.of("firstName", "Robin", "street", "Robinweg"), sam),
                ((Map<?, ?>) json(result.getNodeData()).get("data")).get("children"));
    }

    @Test
    void fieldsThatWereHiddenAtTheHandOverKeepTheirProcessData() throws Exception {
        useChildren();
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class)
                .setChildren(List.of(text("firstName", "Vorname"), visibleFor(text("school", "Schule"), "firstName", "Kim")));
        configuration.dataDefinition.addChild(text("city", "Ort"));
        configuration.dataDefinition.addChild(visibleFor(text("district", "Ortsteil"), "city", "Neustadt"));
        task.getProcessData().putAll(Map.of("district", "Nord", "children", List.of(Map.of("firstName", "Kimm", "school", "Schule Nord"))));

        var update = othersCorrect(staffView().data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));
        putInRow(update, 0, choice("firstName"), "correction_needed");
        putInRow(update, 0, note("firstName"), "Tippfehler");
        staffEvent(EVENT_REQUEST_CORRECTION, update);

        // The changes of the participant make both fields visible again.
        var view = participantView();
        assertEquals("Neue Angabe", frame(view.layout(), "district").getPending().label());
        assertTrue(frame(view.layout(), "district").getOptions().isEmpty());
        var input = changeCity(view);
        putInRow(input, 0, choice("firstName"), "changed");
        putInRow(input, 0, "firstName", "Kim");
        participantEvent(view, input);

        var accept = othersCorrect(staffView().data());
        putInRow(accept, 0, choice("firstName"), "correct");
        putInRow(accept, 0, choice("school"), "correct");
        staffEvent(EVENT_ACCEPT, accept);

        assertEquals("Nord", task.getProcessData().get("district"));
        assertEquals(List.of(Map.of("firstName", "Kim", "school", "Schule Nord")), task.getProcessData().get("children"));
    }

    @Test
    void dataWithASectionThatCannotBeDisplayedCannotBeAccepted() throws Exception {
        var failing = group("address", text("city", "Ort"));
        failing.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of("missing.operator", new NoCodeReference("name"))));
        configuration.dataDefinition = group("data", text("name", "Name"), failing);

        var error = staffErrors(EVENT_ACCEPT, staffView().data().putLiteral(choice("name"), "correct"));
        assertTrue(error.getMessage().contains("nicht bewertet"), error.getMessage());
        // Otherwise staff could neither accept nor reject after rating every other field as correct.
        node.validateStaffTaskViewEvent(staffContext(), staffView().data().putLiteral(choice("name"), "correct"), new DerivedRuntimeElementData(), EVENT_REJECT);

        var update = staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Falsch");
        node.validateStaffTaskViewEvent(staffContext(), update, new DerivedRuntimeElementData(), EVENT_REQUEST_CORRECTION);
        staffEvent(EVENT_REJECT, update);
    }

    @Test
    void aCorrectionOfAFieldThatWasHiddenSinceNeedsNoAgreement() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"), visibleFor(text("district", "Ortsteil", null), "city", "Neustadt"));
        task.getProcessData().put("city", "Neustadt");
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral("district", "Süd").putLiteral(choice("district"), "corrected").putLiteral(note("district"), "Fehlte")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));

        // The participant hides the corrected field and shows it again in the next round.
        for (var city : List.of("Altdorf", "Neustadt")) {
            var view = participantView();
            participantEvent(view, view.data().putLiteral(choice("city"), "changed").putLiteral("city", city));
            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                    .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Noch einmal")));
        }
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("city"), "kept").putLiteral(note("city"), "Stimmt so"));

        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
    }

    @Test
    void aCorrectionOfAFieldThatStaffShowAgainNeedsNoAgreement() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        configuration.dataDefinition = group("data", text("city", "Ort"), visibleFor(text("name", "Name"), "city", "Musterstadt"));
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral("name", "Ida Muster").putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));
        var view = participantView();
        participantEvent(view, changeCity(view));

        // The name comes back with its value from the process data, so there is no correction left to agree to.
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral("city", "Musterstadt").putLiteral(choice("city"), "corrected").putLiteral(note("city"), "Laut Ausweis")));
        participantEvent(participantView(), participantView().data().putLiteral(choice("city"), "agreed"));
        staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));

        assertEquals("Ida Mustr", task.getProcessData().get("name"));
    }

    @Test
    void correctionsInAListStayOpenOnceTheListIsRatedAsAWhole() throws Exception {
        for (var corrected : Arrays.asList("Kimi", null)) {
            correctKimAndLockTheChildren(corrected);

            var frame = displayedFrame(deriveStaffInputs(staffView(), staffView().data()).getElementStates(), "children");
            assertEquals(List.of("Korrigiert: Kinder › Datensatz 1 › Vorname", "Korrekt"), frame.getHistory().stream().map(ReviewFrameHistoryEntry::action).toList());
            staffEvent(EVENT_CONFIRM_REMAINING, staffView().data());
            assertNull(draft().getLiteral(choice("children")));
            for (var event : List.of(EVENT_ACCEPT, EVENT_REQUEST_CORRECTION)) {
                var error = staffErrors(event, staffView().data().putLiteral(choice("children"), "correct")
                        .putLiteral(choice("name"), EVENT_ACCEPT.equals(event) ? "correct" : "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
                assertErrors(error, choice("children"));
                assertTrue(assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates().get(choice("children")).getError()
                        .contains("„Kinder › Datensatz 1 › Vorname“"));
            }
            // The open correction is a reason to reject.
            node.validateStaffTaskViewEvent(staffContext(), othersCorrect(staffView().data()), new DerivedRuntimeElementData(), EVENT_REJECT);

            staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                    .putLiteral(choice("children"), "correction_needed").putLiteral(note("children"), "Laut Ausweis")));
            var view = participantView();
            assertEquals(List.of("agreed", "kept"), displayedFrame(deriveLikeTheController(view, view.data()).getElementStates(), "children")
                    .getOptions().stream().map(ReviewFrameStatus::value).toList());
            assertErrors(participantErrors(view, view.data().putLiteral(choice("children"), "kept")), note("children"));
            participantEvent(view, view.data().putLiteral(choice("children"), "agreed"));

            assertEquals(List.of("corrected", "agreed"), firstNameActions());
            var children = (List<?>) staffEvent(EVENT_ACCEPT, staffView().data()).getProcessData().get("children");
            assertEquals(corrected, ((Map<?, ?>) children.getFirst()).get("firstName"));
        }
    }

    @Test
    void correctionsInAListStayOpenOnceItsRowsAreRatedAgain() throws Exception {
        correctKimAndLockTheChildren("Kimi");
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral(choice("children"), "correction_needed").putLiteral(note("children"), "Laut Ausweis")
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
        var view = participantView();
        // The participant objects and unlocks the list without changing the row.
        participantEvent(view, view.data().putLiteral(choice("children"), "kept").putLiteral(note("children"), "Stimmt nicht")
                .putLiteral(choice("name"), "changed").putLiteral("name", "Frei"));

        var update = othersCorrect(staffView().data());
        rateRows(update, "correct");
        var rowError = assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, update).getDetails()).getElementStates().get("children");
        assertEquals(Set.of(choice("firstName")), rowError.getSubStates().getFirst().getStates().keySet());
        assertTrue(rowError.getSubStates().getLast().getStates().isEmpty());

        // Staff cannot settle it either by locking the list with a correction of their own.
        assertErrors(staffErrors(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral(choice("children"), "correct")
                .putLiteral("name", "Gesperrt").putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Neu")), choice("children"));

        putInRow(update, 0, choice("firstName"), "correction_needed");
        putInRow(update, 0, note("firstName"), "Laut Ausweis");
        staffEvent(EVENT_REQUEST_CORRECTION, update);
        var again = participantView();
        var agreement = again.data();
        putInRow(agreement, 0, choice("firstName"), "agreed");
        participantEvent(again, agreement);
        assertEquals(List.of(Map.of("firstName", "Kimi"), Map.of("firstName", "Robin")),
                staffEvent(EVENT_ACCEPT, staffView().data()).getProcessData().get("children"));
    }

    @Test
    void participantsCanChangeACorrectionThatWasPresentedWithItsList() throws Exception {
        correctKimAndLockTheChildren("Kimi");
        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data()
                .putLiteral(choice("children"), "correction_needed").putLiteral(note("children"), "Laut Ausweis")
                .putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
        var view = participantView();
        var update = view.data().putLiteral(choice("children"), "agreed").putLiteral(choice("name"), "changed").putLiteral("name", "Frei");
        putInRow(update, 0, "firstName", "Kim");
        participantEvent(view, update);

        assertEquals(List.of("corrected", "changed"), firstNameActions());
        var accept = othersCorrect(staffView().data());
        rateRows(accept, "correct");
        assertEquals(List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")), staffEvent(EVENT_ACCEPT, accept).getProcessData().get("children"));
    }

    /** What the history contains for the first name of the first child. */
    private List<String> firstNameActions() {
        return DataReviewState.from(task.getNodeData()).history().stream()
                .filter(entry -> entry.label().equals("Kinder › Datensatz 1 › Vorname")).map(entry -> entry.action().key()).toList();
    }

    /** Staff correct the first name of a child and the participant changes their own name, which locks the list. */
    private void correctKimAndLockTheChildren(String corrected) throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff)
                .setProcessData(new HashMap<>(Map.of("name", "Ida Mustr")));
        useChildren();
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class).setOverride(new ElementOverrideFunctions()
                .setJavascriptCode(JavascriptCode.of("({...element, disabled: ctx.effectiveValues.name === 'Gesperrt'})")));
        var update = othersCorrect(staffView().data().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
        rateRows(update, "correct");
        putInRow(update, 0, "firstName", corrected);
        putInRow(update, 0, choice("firstName"), "corrected");
        putInRow(update, 0, note("firstName"), "Laut Ausweis");
        staffEvent(EVENT_REQUEST_CORRECTION, update);
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "changed").putLiteral("name", "Gesperrt"));
    }

    // region Helpers

    private DataReviewActionNodeV1 createNode(AssignmentContextAssigneeResolverService resolver) {
        return new DataReviewActionNodeV1(resolver, assignmentService, new ElementDataTransformService(),
                derivationService, new AuthoredInputValueService(JsonMapperTestUtils.createMapper()), mock(VDepartmentShadowedService.class), prosunaConfig,
                new FileUploadMultipartInputService(attachmentService, attachmentSetService, null), attachmentService);
    }

    private static AssignmentContextInputElementValue selection(String type, String id) {
        return new AssignmentContextInputElementValue()
                .setDomainAndUserSelection(List.of(new DomainAndUserSelectInputElementValue(type, id)));
    }

    private void proposeName(String name) throws Exception {
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data().putLiteral("name", name)
                .putLiteral(choice("name"), "corrected").putLiteral(note("name"), "Tippfehler")));
    }

    /** Staff correct the name, which needs the participant's agreement, and the participant objects. */
    private void objectToCorrectedName() throws Exception {
        configuration.staffCorrections = DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE;
        proposeName("Ida Muster");
        var view = participantView();
        participantEvent(view, view.data().putLiteral(choice("name"), "kept").putLiteral(note("name"), "Ich heiße Mustr"));
    }

    private void useManualMessage() {
        configuration.messageConfig.executionType = SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_MANUAL;
        configuration.messageConfig.manualContent = new SemiAutomaticMessageConfig.ManualContent();
        configuration.messageConfig.manualContent.subject = " Bitte anpassen ";
        configuration.messageConfig.manualContent.content = "<p>Vorlage</p>";
    }

    /** Passes a result through the platform, which applies the output mappings. */
    private void handle(ProcessNodeExecutionResult result) throws Exception {
        var ports = mock(ProcessNodeService.class);
        when(ports.resolvePorts(nodeEntity, node, configuration)).thenReturn(
                new ProcessNodePortResolution(node.getPorts(configuration), List.of(), node.getDeadlines(configuration)));
        var edges = mock(ProcessEdgeRepository.class);
        when(edges.findByFromNodeIdAndViaPort(anyInt(), anyString())).thenAnswer(invocation ->
                Optional.of(new ProcessEdgeEntity(1, 2, 3, 1, 4, invocation.getArgument(1))));
        var users = mock(UserService.class);
        when(users.retrieve(anyString())).thenReturn(Optional.of(reviewer));
        // Sending the message is not part of these tests.
        result.setCommunicationRequest(null);
        new ProcessNodeExecutionResultHandler(assignmentService, mock(ProcessWorkRequestService.class), null,
                mock(ProcessInstanceRepository.class), mock(ProcessVersionRepository.class), mock(ProcessInstanceTaskRepository.class),
                edges, users, mock(ProcessTaskMailService.class), mock(ProcessNodeRepository.class), mock(ProcessNodeDefinitionService.class),
                null, null, null, ports, null, attachmentService, mock(UserDeputyService.class),
                prosunaConfig, mock(VDepartmentShadowedService.class))
                .handleResult(logger(), reviewer, node, configuration, nodeEntity, instance, task, null, result);
    }

    private void handleUndecided(ProcessNodeExecutionResult result) throws Exception {
        handle(result);
        assertEquals("pending", task.getProcessData().get("status"), result.getClass().getSimpleName());
        assertEquals(0, task.getProcessData().get("reviewRounds"), result.getClass().getSimpleName());
    }

    /** Each field after the first one only appears once the field before it has a value. */
    private void useChain(int length) {
        configuration.dataDefinition = group("data");
        task.setProcessData(new HashMap<>());
        for (var index = 1; index <= length; index++) {
            configuration.dataDefinition.addChild(dynamic("group" + index,
                    (index == 1 ? "" : "ctx.effectiveValues.field%d == null ? [] : ".formatted(index - 1))
                            + "[{...element.children[0], id: 'field%1$d', destinationKey: 'field%1$d'}]".formatted(index),
                    text("placeholder" + index, "Platzhalter", null)));
            task.getProcessData().put("field" + index, "Stufe " + index);
        }
    }

    /** An upload field outside and inside the rows of the children. */
    private void useUploads() {
        useChildren();
        var rows = configuration.dataDefinition.findChild("children", ReplicatingContainerLayoutElement.class).orElseThrow();
        rows.setChildren(List.of(upload("proof")));
        configuration.dataDefinition = group("data", upload("document"), rows);
    }

    @Test
    void keepsTheFilesOfDynamicStructures() throws Exception {
        configuration.dataDefinition = group("data", text("city", "Ort"),
                dynamic("proofs", "[{...element.children[0], id: 'proof', destinationKey: 'proof'}]", upload("placeholder")));
        configuration.internalInformation = group("internal",
                dynamic("notes", "[{...element.children[0], id: 'evidence', destinationKey: 'evidence'}]", upload("internalPlaceholder")));
        var submitted = UUID.randomUUID();
        var byStaff = UUID.randomUUID();
        var internal = UUID.randomUUID();
        task.getProcessData().put("proof", List.of(file(submitted, "antrag.pdf")));

        staffEvent(EVENT_REQUEST_CORRECTION, staffView().data().putLiteral("evidence", List.of(file(internal, "intern.pdf")))
                .putLiteral("proof", List.of(file(byStaff, "neu.pdf"))).putLiteral(choice("proofs"), "corrected").putLiteral(note("proofs"), "Aktueller")
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen"));
        verify(attachmentService).retain(17L, Set.of(byStaff));
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(byStaff, internal), Map.of());
        clearInvocations(attachmentService);

        var view = participantView();
        assertFalse(json(Map.of("view", view)).toString().contains(internal.toString()));
        participantEvent(view, changeCity(view).putLiteral(choice("proofs"), "kept"));
        verify(attachmentService).retain(17L, Set.of(byStaff));
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(), Set.of(byStaff, internal), Map.of());

        var result = staffEvent(EVENT_ACCEPT, othersCorrect(staffView().data()));
        assertEquals(Set.of(byStaff), FileUploadMultipartInputService.findAttachmentKeys(result.getProcessData().get("proof")));
        assertEquals(Set.of(internal), FileUploadMultipartInputService.findAttachmentKeys(result.getProcessData().get("evidence")));
        verify(attachmentService).replace(17L, List.of(submitted));
    }

    @Test
    void dropsTheFilesOfFieldsThatADynamicStructureNoLongerContains() throws Exception {
        configuration.dataDefinition = group("data", text("kind", "Art"), text("name", "Name"), dynamic("details",
                "ctx.effectiveValues.kind === 'A' ? [{...element.children[0], id: 'proof', destinationKey: 'proof'}] : element.children", upload("placeholder")));
        task.getProcessData().put("kind", "A");
        var kept = UUID.randomUUID();
        // An earlier automatic save stored a file for the field.
        when(attachmentSetService.findAllByProcessInstanceIdAndTaskId(17L, 5L))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(3).setDataKey("proof")));

        // The form only shows the other upload field after the edit.
        var update = deriveAgain(staffView().data()
                .putLiteral("kind", "B").putLiteral(choice("kind"), "corrected").putLiteral(note("kind"), "Falsche Art"))
                .putLiteral("proof", List.of(file(UUID.randomUUID(), "scan.pdf")))
                .putLiteral(choice("details"), "corrected").putLiteral(note("details"), "Fehlte")
                .putLiteral("placeholder", List.of(file(kept, "anlage.pdf")));
        staffEvent(EVENT_REQUEST_CORRECTION, update.clone().putLiteral(choice("name"), "correction_needed").putLiteral(note("name"), "Bitte prüfen"));
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(3), Set.of(kept), Map.of());
        clearInvocations(attachmentService);

        task.setNodeData(Map.of()).setStatus(ProcessTaskStatus.AwaitingStaff);
        staffEvent(EVENT_ACCEPT, update.putLiteral(choice("name"), "correct"));
        verify(attachmentService).updateRemovedUploadsOfTask(5L, List.of(3), Set.of(kept), Map.of());
    }

    private static FileUploadInputElement upload(String id) {
        var upload = new FileUploadInputElement();
        upload.setId(id);
        upload.setLabel("Nachweis");
        upload.setDestinationKey(id);
        return upload;
    }

    private static Map<String, Object> file(UUID key, String originalName) {
        return Map.of("name", "Nachweis.pdf", "originalFileName", originalName,
                "uri", FileUploadMultipartInputService.buildAttachmentUri(key), "size", 10);
    }

    private void useChildren() {
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("children");
        rows.setLabel("Kinder");
        rows.setDestinationKey("children");
        rows.setChildren(List.of(text("firstName", "Vorname")));
        configuration.dataDefinition = group("data", text("name", "Name"), rows);
        task.getProcessData().put("children", List.of(Map.of("firstName", "Kim"), Map.of("firstName", "Robin")));
    }

    /** The children have pets, which are a list inside their row. */
    private void usePets() {
        useChildren();
        var pets = new ReplicatingContainerLayoutElement();
        pets.setId("pets");
        pets.setLabel("Haustiere");
        pets.setDestinationKey("pets");
        pets.setChildren(List.of(text("petName", "Name")));
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class)
                .setChildren(List.of(text("firstName", "Vorname"), pets));
        task.getProcessData().put("children", List.of(
                Map.of("firstName", "Robin", "pets", List.of(Map.of("petName", "Bello", "chip", 21), Map.of("petName", "Mia", "chip", 22))),
                Map.of("firstName", "Kim")));
    }

    private static List<ReplicatingContainerLayoutElementValue> pets(AuthoredElementValues data, int child) {
        var values = rows(data).get(child).getValues();
        var pets = ReplicatingContainerLayoutElement._formatValue(values.getLiteral("pets"));
        values.putLiteral("pets", pets);
        return pets;
    }

    /** The inputs that were saved automatically. */
    private AuthoredElementValues draft() {
        return ProcessNodeDefinition.getAutoSavedTaskViewData(task.getRuntimeData(), STAFF_TASK_VIEW_DATA_RUNTIME_KEY);
    }

    /** The children are not in the process data, so their rows come from the default. */
    private void useDefaultRow(NoCodeOperand rows) {
        useChildren();
        task.getProcessData().remove("children");
        element(configuration.dataDefinition, "children", ReplicatingContainerLayoutElement.class)
                .setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(rows));
    }

    /** The rows of the children come from a table that the review contains as well. */
    private void usePeople(String... names) {
        useDefaultRow(new NoCodeReference("people"));
        configuration.dataDefinition = group("data", table("people", "firstName"), configuration.dataDefinition.getChildren().getLast());
        task.getProcessData().put("people", people(names));
    }

    /** Wraps the computed list in a group that is rated as a whole. */
    private void groupChildren() {
        var fields = configuration.dataDefinition.getChildren();
        configuration.dataDefinition = group("data", fields.getFirst(), dynamic("family", "element.children", fields.getLast()));
    }

    /** A new review of Ada and Kim, in which a group contains the computed list and a street. */
    private void useFamily() {
        usePeople("Ada", "Kim");
        task.setNodeData(new HashMap<>()).setRuntimeData(new HashMap<>()).setStatus(ProcessTaskStatus.AwaitingStaff).getProcessData().remove("children");
        task.getProcessData().put("street", "Weg 1");
        var fields = configuration.dataDefinition.getChildren();
        configuration.dataDefinition = group("data", fields.getFirst(), dynamic("family", "element.children", text("street", "Straße"), fields.getLast()));
    }

    private static ElementValueFunctions javascript(String code) {
        return new ElementValueFunctions().setType(ValueFunctionType.Javascript).setJavascriptCode(JavascriptCode.of(code));
    }

    private static List<Map<String, Object>> people(String... names) {
        return Arrays.stream(names).map(name -> Map.<String, Object>of("firstName", name)).toList();
    }

    private static TableInputElement table(String id, String column) {
        var table = new TableInputElement().setFields(List.of(
                new TableInputElementColumn().setKey(column).setLabel(column).setDatatype(TableColumnDataType.String)));
        table.setId(id);
        table.setLabel(id);
        table.setDestinationKey(id);
        return table;
    }

    private static void correctPeople(AuthoredElementValues update, String... names) {
        update.putLiteral("people", people(names)).putLiteral(choice("people"), "corrected").putLiteral(note("people"), "Laut Register");
    }

    /** Everything is correct except for the first Kim, whom staff rename to Kimberly. */
    private AuthoredElementValues correctKim() throws Exception {
        var update = rateDerivedRows(staffView().data().putLiteral(choice("people"), "correct"), "correct");
        rows(update).stream().filter(row -> "Kim".equals(row.getValues().getLiteral("firstName"))).findFirst().orElseThrow().getValues()
                .putLiteral("firstName", "Kimberly").putLiteral(choice("firstName"), "corrected").putLiteral(note("firstName"), "Rufname");
        return update;
    }

    /** Rates the derived rows without a rating. The form then sends exactly the rows that it shows. */
    private AuthoredElementValues rateDerivedRows(AuthoredElementValues update, String choice) throws Exception {
        update.putLiteral(choice("children"), choice);
        var entered = ReplicatingContainerLayoutElement._formatValue(update.getLiteral("children"));
        showDerivedRows(update);
        update.putLiteral("children", ReplicatingContainerLayoutElement.keepKnownRows(update.getLiteral("children"), entered));
        rows(update).stream()
                .filter(row -> row.getValues().getLiteral(choice("firstName")) == null)
                .forEach(row -> row.getValues().putLiteral(choice("firstName"), choice));
        return update;
    }

    private List<Object> acceptedNames() {
        return ((List<?>) task.getProcessData().get("children")).stream().<Object>map(row -> ((Map<?, ?>) row).get("firstName")).toList();
    }

    /** The notice that computed rows of the children changed, or {@code null}. */
    private String changedRowsNotice(AuthoredElementValues update) throws Exception {
        return notice(deriveStaffInputs(staffView(), update).getElementStates(), "children");
    }

    /** The error at the choice for the list of the children. */
    private String listError(String event, AuthoredElementValues update) {
        return assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(event, update).getDetails())
                .getElementStates().get(choice("children")).getError();
    }

    private static String notice(ComputedElementStates states, String listId) {
        return states.get(choice(listId)).getOverride() instanceof ReviewFrameLayoutElement frame
                ? frame.getChildren().stream()
                .filter(AlertContentElement.class::isInstance)
                .map(alert -> ((AlertContentElement) alert).getText().replace("\\", ""))
                .findFirst().orElse(null)
                : null;
    }

    /** Takes over the derived rows like the form does with the first input in a row. */
    private void showDerivedRows(AuthoredElementValues update) throws Exception {
        update.putLiteral("children", DataReviewForm.rows(deriveStaffInputs(staffView(), update).getEffectiveValues().get("children")).stream()
                .map(row -> new ReplicatingContainerLayoutElementValue().setId(row.getId())
                        .setValues(new AuthoredElementValues().putLiteral("firstName", row.getValues().get("firstName"))))
                .toList());
    }

    /** The rows of the children, which stay in the data, so changes to them reach the data. */
    private static List<ReplicatingContainerLayoutElementValue> rows(AuthoredElementValues data) {
        var rows = ReplicatingContainerLayoutElement._formatValue(data.getLiteral("children"));
        data.putLiteral("children", rows);
        return rows;
    }

    private static List<Object> firstNames(DerivedRuntimeElementData data) {
        return DataReviewForm.rows(data.getEffectiveValues().get("children")).stream()
                .map(row -> row.getValues().get("firstName"))
                .toList();
    }

    /** The rows of a table that the test can edit in place. */
    private static List<Map<String, Object>> tableRows(AuthoredElementValues data, String id) {
        var rows = ((List<?>) data.getLiteral(id)).stream().<Map<String, Object>>map(row -> new HashMap<>((Map<String, Object>) row)).collect(Collectors.toCollection(ArrayList::new));
        data.putLiteral(id, rows);
        return rows;
    }

    private static void putInRow(AuthoredElementValues data, int index, String elementId, Object value) {
        rows(data).get(index).getValues().putLiteral(elementId, value);
    }

    private static void rateRows(AuthoredElementValues data, String choice) {
        rows(data).forEach(row -> List.of("firstName", "pets").forEach(id -> row.getValues().putLiteral(choice(id), choice)));
    }

    private static void ratePets(AuthoredElementValues data, int child, String choice) {
        pets(data, child).forEach(row -> row.getValues().putLiteral(choice("petName"), choice));
    }

    private void requestCityCorrection() throws Exception {
        staffEvent(EVENT_REQUEST_CORRECTION, othersCorrect(staffView().data()
                .putLiteral(choice("city"), "correction_needed").putLiteral(note("city"), "Bitte prüfen")));
    }

    /** Rates every field that the update leaves open as correct, like "Übrige Felder als korrekt markieren". */
    private AuthoredElementValues othersCorrect(AuthoredElementValues update) throws Exception {
        return rateOpen(staffView().layout(), update, "correct");
    }

    private static AuthoredElementValues rateOpen(Object layout, AuthoredElementValues update, String choice) {
        frames(layout)
                .filter(frame -> update.getLiteral(frame.getId()) == null)
                .forEach(frame -> update.putLiteral(frame.getId(), choice));
        return update;
    }

    private static java.util.stream.Stream<ReviewFrameLayoutElement> frames(Object element) {
        if (element instanceof ReviewFrameLayoutElement frame) {
            return java.util.stream.Stream.of(frame);
        }
        return element instanceof GroupLayoutElement group
                ? group.getChildren().stream().flatMap(DataReviewActionNodeV1Test::frames)
                : java.util.stream.Stream.empty();
    }

    private static AuthoredElementValues changeCity(ProcessNodeCustomerView view) {
        return view.data().putLiteral(choice("city"), "changed").putLiteral("city", "Neustadt");
    }

    private static List<String> options(Object layout, String choiceId) {
        return element(layout, choiceId, ReviewFrameLayoutElement.class).getOptions().stream().map(ReviewFrameStatus::value).toList();
    }

    private DerivedRuntimeElementData deriveStaffInputs(ProcessNodeStaffView view, AuthoredElementValues update) throws ResponseException {
        var options = new ElementDerivationOptions();
        node.prepareStaffTaskViewDerivation(staffContext(), update, options);
        return derivationService.derive(new ElementDerivationRequest((BaseElement) view.layout(), update, options, executionData()));
    }

    private ProcessNodeStaffView staffView() throws Exception {
        return node.getStaffTaskView(staffContext());
    }

    private ProcessNodeCustomerView participantView() throws Exception {
        assertEquals(ProcessTaskStatus.AwaitingCustomer, task.getStatus());
        return node.getCustomerTaskView(participantContext());
    }

    /** Saves the inputs automatically, like the task view does after each change. */
    private ProcessNodeExecutionResult staffSave(AuthoredElementValues update) throws Exception {
        return apply(staffSaveResult(update));
    }

    private ProcessNodeExecutionResult staffSaveResult(AuthoredElementValues update) throws Exception {
        node.prepareStaffTaskViewDerivation(staffContext(), update, new ElementDerivationOptions());
        return node.onAutoSaveFromStaffTaskView(staffContext(), update).orElseThrow();
    }

    private ProcessNodeExecutionResult staffEvent(String event, AuthoredElementValues update) throws Exception {
        return apply(staffEventResult(event, update));
    }

    private ProcessNodeExecutionResult staffEventResult(String event, AuthoredElementValues update) throws Exception {
        // The controller derives the inputs before it validates them.
        node.prepareStaffTaskViewDerivation(staffContext(), update, new ElementDerivationOptions());
        node.validateStaffTaskViewEvent(staffContext(), update, new DerivedRuntimeElementData(), event);
        return node.onEventFromStaffTaskView(staffContext(), update, event).orElseThrow();
    }

    private ResponseException staffErrors(String event, AuthoredElementValues update) {
        return assertThrows(ResponseException.class,
                () -> node.validateStaffTaskViewEvent(staffContext(), update, new DerivedRuntimeElementData(), event));
    }

    /** The last edits gave these fields other data, which staff have to see before they decide. The form then shows them. */
    private void assertReplaced(String event, AuthoredElementValues update, String... labels) throws Exception {
        node.prepareStaffTaskViewDerivation(staffContext(), update, new ElementDerivationOptions());
        var message = staffErrors(event, update).getMessage();
        assertTrue(message.contains("jetzt andere Daten"), message);
        for (var label : labels) {
            assertTrue(message.contains("„" + label + "“"), message);
        }
    }

    private ProcessNodeExecutionResult participantEvent(ProcessNodeCustomerView view, AuthoredElementValues update) throws Exception {
        return apply(participantEventResult(view, update));
    }

    private ProcessNodeExecutionResult participantEventResult(ProcessNodeCustomerView view, AuthoredElementValues update) throws Exception {
        var derived = deriveLikeTheController(view, update);
        node.validateCustomerTaskViewInputs(participantContext(), update, derived, EVENT_SUBMIT);
        return node.onEventFromCustomerTaskView(participantContext(), update, derived, EVENT_SUBMIT).orElseThrow();
    }

    /** {@code null} if the inputs are accepted. */
    private ResponseException participantErrors(ProcessNodeCustomerView view, AuthoredElementValues update) {
        try {
            var derived = deriveLikeTheController(view, update);
            node.validateCustomerTaskViewInputs(participantContext(), update, derived, EVENT_SUBMIT);
            return null;
        } catch (ResponseException e) {
            return e;
        }
    }

    private DerivedRuntimeElementData deriveLikeTheController(ProcessNodeCustomerView view, AuthoredElementValues update) throws ResponseException {
        var options = new ElementDerivationOptions()
                .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                // The view is created again for each request, so a client cannot influence the trusted values.
                .setTrustedAuthoredValues(trustedData());
        node.prepareCustomerTaskViewDerivation(participantContext(), update, options);
        return derivationService.derive(new ElementDerivationRequest(view.layout(), update, options, executionData()));
    }

    private AuthoredElementValues trustedData() {
        try {
            return node.getCustomerTaskView(participantContext()).trustedData();
        } catch (ResponseException e) {
            throw new AssertionError(e);
        }
    }

    /** Stores the result as JSON like the database does. */
    private ProcessNodeExecutionResult apply(ProcessNodeExecutionResult result) {
        task.setNodeData(json(result.getNodeData())).setRuntimeData(json(result.getRuntimeData())).setProcessData(json(result.getProcessData()));
        if (result instanceof ProcessNodeExecutionResultTaskAssignedCustomer) {
            task.setStatus(ProcessTaskStatus.AwaitingCustomer);
        } else if (result instanceof ProcessNodeExecutionResultTaskAssigned) {
            task.setStatus(ProcessTaskStatus.AwaitingStaff);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(Map<String, Object> value) {
        var mapper = JsonMapperFactory.getInstance();
        return mapper.readValue(mapper.writeValueAsString(value), HashMap.class);
    }

    private static void assertOutdated(Executable action) {
        var error = assertThrows(ResponseException.class, action);
        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals(LockVersioned.CONFLICT_DETAILS, error.getDetails());
        assertTrue(error.getMessage().contains("Laden Sie die Seite neu"), error.getMessage());
    }

    private static void assertErrors(ResponseException error, String... elementIds) {
        assertNotNull(error);
        var states = assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates();
        assertEquals(Set.of(elementIds), states.keySet());
        states.values().forEach(state -> assertNotNull(state.getError()));
    }

    /** The fields that the first of the children displays, each in its frame. */
    private static List<String> rowFieldIds(DerivedRuntimeElementData displayed) {
        var row = displayed.getElementStates().get("children").getSubStates().getFirst().getStates();
        return displayedList(displayed.getElementStates(), "children").getChildren().stream()
                .map(frame -> assertInstanceOf(ReviewFrameLayoutElement.class, frame).getChildren().getFirst().getId())
                .peek(id -> assertTrue(row.get(id).getVisible()))
                .toList();
    }

    /** A list as the view displays it after its dynamic structure was applied. */
    private static ReplicatingContainerLayoutElement displayedList(ComputedElementStates states, String listId) {
        return assertInstanceOf(ReplicatingContainerLayoutElement.class, displayedFrame(states, listId).getChildren().getFirst());
    }

    private static ReviewFrameLayoutElement displayedFrame(ComputedElementStates states, String fieldId) {
        return assertInstanceOf(ReviewFrameLayoutElement.class, states.get(choice(fieldId)).getOverride());
    }

    /** The frame as the view displays it, which the derivation can replace. */
    private static ReviewFrameLayoutElement shownFrame(ProcessNodeCustomerView view, DerivedRuntimeElementData derived, String fieldId) {
        return derived.getElementStates().get(choice(fieldId)).getOverride() instanceof ReviewFrameLayoutElement replaced ? replaced : frame(view.layout(), fieldId);
    }

    /** The rows of the list "children" with missing ratings, provided that nothing else is wrong. */
    private List<ComputedElementSubState> unratedRows(AuthoredElementValues update) {
        var states = assertInstanceOf(DerivedRuntimeElementData.class, staffErrors(EVENT_ACCEPT, update).getDetails()).getElementStates();
        assertEquals(Set.of("children"), states.keySet());
        return states.get("children").getSubStates().stream().filter(row -> !row.getStates().isEmpty()).toList();
    }

    private Map<String, List<String>> validateConfiguration() {
        return node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                nodeEntity, configuration, new DerivedRuntimeElementData(), ProcessNodeConfigurationValidationPhase.Authoring));
    }

    private ConfigLayoutElement configurationLayout() throws ResponseException {
        return node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                reviewer, new ProcessEntity().setId(2), new ProcessVersionEntity().setProcessId(2).setProcessVersion(3), nodeEntity));
    }

    private AssignmentContextInputElementValue deriveAssignment(AuthoredElementValues values) throws Exception {
        var assignment = configurationLayout().findChild("assignmentContext", AssignmentContextPreset.class).orElseThrow();
        var derived = derivationService.derive(new ElementDerivationRequest(group("root", assignment), values,
                new ElementDerivationOptions(), executionData()), InputModeEvaluationContext.Runtime);
        assertFalse(derived.hasAnyError());
        return ElementPOJOMapper.mapToPOJO(derived.getEffectiveValues(), DataReviewActionNodeV1Config.class).assignmentContext;
    }

    private void resolveAssignee(String userId) {
        when(assigneeResolver.resolveAssignee(anyInt(), anyInt(), anyLong(), anyInt(), anyLong(), any(), any(), any(), any(), any(), eq(true)))
                .thenReturn(Optional.ofNullable(userId));
    }

    private ProcessExecutionData executionData() {
        return new ProcessExecutionData().addProcessData(task.getProcessData());
    }

    private ProcessNodeExecutionInitContext<DataReviewActionNodeV1Config> initContext() {
        return new ProcessNodeExecutionInitContext<>(logger(), nodeEntity, instance, task, null, executionData(), configuration);
    }

    private ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> staffContext() {
        return new ProcessNodeExecutionContextUIStaff<>(logger(), nodeEntity, instance, task, null, reviewer, configuration, executionData());
    }

    private ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> participantContext() {
        return new ProcessNodeExecutionContextUICustomer<>(logger(), nodeEntity, instance, task, null, IDENTITY_ID, configuration, null, executionData());
    }

    private ProcessNodeExecutionLogger logger() {
        return new ProcessNodeExecutionLogger(17L, 5L, null, null, events);
    }

    private static String choice(String elementId) {
        return "data-review-choice-" + elementId;
    }

    private static String note(String elementId) {
        return "data-review-note-" + elementId;
    }

    private static String changeNote(String elementId) {
        return "data-review-change-note-" + elementId;
    }

    private static GroupLayoutElement group(String id, BaseFormElement... children) {
        var group = new GroupLayoutElement();
        group.setId(id);
        List.of(children).forEach(group::addChild);
        return group;
    }

    /** @param children the JavaScript expression for the children that the structure has at runtime */
    private static GroupLayoutElement dynamic(String id, String children, BaseFormElement... placeholders) {
        var group = group(id, placeholders);
        group.setName(id);
        group.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("({...element, children: " + children + "})")));
        return group;
    }

    private static <T extends BaseFormElement> T visibleFor(T element, String elementId, String value) {
        element.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of("equals",
                new NoCodeReference(elementId), new NoCodeStaticValue(value))).recalculateReferencedIds());
        return element;
    }

    private static TextInputElement text(String id, String label) {
        return text(id, label, id);
    }

    private static TextInputElement text(String id, String label, String destinationKey) {
        var text = new TextInputElement();
        text.setId(id);
        text.setLabel(label);
        text.setDestinationKey(destinationKey);
        return text;
    }

    private static ReviewFrameLayoutElement frame(Object layout, String fieldId) {
        return element(layout, choice(fieldId), ReviewFrameLayoutElement.class);
    }

    private static GroupLayoutElement.ReviewInstructions instructions(Object layout) {
        return element(layout, "data-review-round", GroupLayoutElement.class).getReviewInstructions();
    }

    private static <T extends BaseElement> T element(Object layout, String id, Class<T> type) {
        return ((GroupLayoutElement) layout).findChild(id, type).orElseThrow();
    }

    // endregion
}
