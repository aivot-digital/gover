package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.*;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeProcessDataReference;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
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
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import tools.jackson.core.JacksonException;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.TestData.authored;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

class ManualActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;

    private TestAssignmentContextAssigneeResolverService assigneeResolverService;
    private ManualActionNodeV1 node;

    @BeforeEach
    void setUp() {
        assigneeResolverService = new TestAssignmentContextAssigneeResolverService();
        node = new ManualActionNodeV1(
                assigneeResolverService,
                new ElementDataTransformService(),
                derivationService(),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper())
        );
    }

    @Test
    void layoutConversionFailureKeepsTheCauseForServerDiagnostics() {
        var invalidNode = spy(node);
        doReturn(Object.class).when(invalidNode).getNodeConfigurationClass();
        var context = new ProcessNodeDefinitionConfigurationLayoutContext(null, new ProcessEntity(),
                new ProcessVersionEntity(), new ProcessNodeEntity());

        var error = assertThrows(ResponseException.class, () -> invalidNode.getConfigurationLayout(context));

        assertInstanceOf(ElementDataConversionException.class, error.getCause());
        assertNull(error.getDetails());
        assertEquals("Die Einstellungen für die freie Aufgabe konnten nicht geladen werden.", error.getTitle());
    }

    @Test
    void offersTheManualPhaseDeadline() {
        var config = new ManualActionNodeV1Config();
        assertEquals(List.of("processing"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
    }

    @Test
    void configurationNamesOptionalInputsAndRetainsTheSharedAssignmentHint() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(PROCESS_ID),
                new ProcessVersionEntity().setProcessVersion(PROCESS_VERSION), processNode(configuration())));

        var uiDefinition = layout.findChild(ManualActionNodeV1Config.UI_DEFINITION_FIELD_ID,
                UiDefinitionInputElement.class).orElseThrow();
        assertEquals("Angaben zur Aufgabe", uiDefinition.getLabel());
        var assignmentContext = layout.findChild(ManualActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID,
                AssignmentContextPreset.class).orElseThrow();
        assertEquals("Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu.",
                assignmentContext.getText());
    }

    @Test
    void cleanConfigurationForExportKeepsDescriptionAndUiDefinition() {
        var configuration = configuration();

        var exported = node.cleanConfigurationForExport(configuration.clone());

        assertEquals(Set.of("task_description", "ui_definition"), exported.keySet());
        assertEquals(configuration.get("task_description"), exported.get("task_description"));
        assertEquals(configuration.get("ui_definition"), exported.get("ui_definition"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \n\t"})
    void missingDescriptionHasAnActionableConfigurationError(String description) throws Exception {
        var config = nodeConfiguration(configuration());
        config.taskDescription = description;

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(config)));

        assertEquals("Hinterlegen Sie eine Aufgabenbeschreibung für die freie Aufgabe.", error.getMessage());
    }

    @Test
    void missingOrEmptyAssignmentContextHasAnActionableConfigurationError() throws Exception {
        var config = nodeConfiguration(configuration());
        for (var assignmentContext : Arrays.asList(null, new AssignmentContextInputElementValue())) {
            config.assignmentContext = assignmentContext;

            var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                    () -> node.init(initContext(config)));

            assertEquals("Wählen Sie einen verantwortlichen Personenkreis für die freie Aufgabe aus.", error.getMessage());
        }
    }

    @Test
    void taskAssignmentContextIsTheConfiguredPersonenkreis() throws Exception {
        var context = node.getTaskAssignmentContext(nodeConfiguration(configuration())).orElseThrow();

        assertEquals(List.of(new DomainAndUserSelectInputElementValue("user", "user-1")), context.getDomainAndUserSelection());
    }

    @Test
    void unresolvedAssigneeNamesTheTaskAndExplainsWhatToCheck() throws Exception {
        var context = initContext(nodeConfiguration(configuration()));
        context.getThisNode().setName("Ortstermin");

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class,
                () -> node.init(context));

        assertEquals("Für die Aufgabe „Ortstermin“ konnte im festgelegten Personenkreis keine geeignete Person ermittelt werden. Prüfen Sie den Personenkreis und die erforderlichen Berechtigungen.",
                error.getMessage());
    }

    @Test
    void unreadableUiDefinitionHasAReadableErrorAndRetainsTheParserCause() throws Exception {
        var config = nodeConfiguration(configuration());
        config.uiDefinition.setType(null);

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(config)));

        assertEquals("Die UI-Definition der freien Aufgabe konnte nicht gelesen werden. Prüfen Sie die hinterlegte UI-Definition.",
                error.getMessage());
        assertInstanceOf(JacksonException.class, error.getCause());
    }

    @Test
    void uiDefinitionWithAnotherRootTypeExplainsTheRequiredGroup() throws Exception {
        var config = nodeConfiguration(configuration());
        config.uiDefinition.setType(ElementType.Text);

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(config)));

        assertEquals("Die UI-Definition der freien Aufgabe muss mit einer Gruppe beginnen.", error.getMessage());
    }

    @Test
    void init_AssignsResolvedUserAndCopiesWorkingProcessData() throws Exception {
        assigneeResolverService.result = Optional.of("user-1");

        var processData = new ProcessExecutionData()
                .addProcessData(Map.of(
                        "applicant", Map.of("name", "Ada"),
                        "meta", Map.of("source", "task")
                ));

        var result = node.init(new ProcessNodeExecutionInitContext(
                logger(),
                processNode(configuration()),
                processInstance("process-owner"),
                task(77L, Map.of(), Map.of(), Map.of("applicant", Map.of("name", "Ada"))),
                null,
                processData,
                nodeConfiguration(configuration())
        ));
        assertEquals("processing", result.getNewDeadlineKey());

        var taskAssigned = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, result);
        assertEquals("user-1", taskAssigned.getAssignedUserId());
        assertEquals(Map.of(), taskAssigned.getNodeData());
        assertEquals(
                Map.of(
                        "applicant", Map.of("name", "Ada"),
                        "meta", Map.of("source", "task")
                ),
                taskAssigned.getProcessData()
        );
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
    void getStaffTaskView_LoadsSavedDraftFromRuntimeData() throws Exception {
        var processData = Map.<String, Object>of("applicant", Map.of("name", "Ada"));

        var context = new ProcessNodeExecutionContextUIStaff(
                logger(),
                processNode(configuration()),
                processInstance("process-owner"),
                task(
                        77L,
                        Map.of(
                                ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY,
                                authored(
                                        "applicantName", "Grace",
                                        "manualActionRemark", "<p>Entwurf gespeichert.</p>"
                                )
                        ),
                        Map.of(),
                        processData
                ),
                null,
                user("staff-1"),
                nodeConfiguration(configuration()),
                currentProcessData(processData)
        );

        var view = node.getStaffTaskView(context);
        var layout = (GroupLayoutElement) view.layout();
        var description = layout.findChild("manual-action-description-content", RichTextContentElement.class).orElseThrow();
        var dataField = layout.findChild("applicantName", TextInputElement.class).orElseThrow();
        var remarkField = layout.findChild("manualActionRemark", RichTextInputElement.class).orElseThrow();

        assertEquals("<p>Bitte führen Sie die Prüfung vor Ort durch.</p>", description.getContent());
        assertFalse(Boolean.TRUE.equals(dataField.getDisabled()));
        assertTrue(layout.findChild("manual-action-remark-spacer").isPresent());
        assertEquals(6.0, remarkField.getWeight());
        assertTrue(layout.findChild("manual-action-actions-spacer").isPresent());
        assertEquals(
                List.of(new TaskViewEvent("Erledigung bestätigen", "complete")),
                view.events()
        );

        var data = view.data();
        assertEquals("Grace", data.getLiteral("applicantName"));
        assertEquals("<p>Entwurf gespeichert.</p>", data.getLiteral("manualActionRemark"));
    }

    @Test
    void getStaffTaskView_RendersConfiguredDescriptionAndUi() throws Exception {
        var processData = Map.<String, Object>of("applicant", Map.of("name", "Ada"));

        var context = new ProcessNodeExecutionContextUIStaff(
                logger(),
                processNode(configuration()),
                processInstance("process-owner"),
                task(
                        77L,
                        Map.of(),
                        Map.of(),
                        processData
                ),
                null,
                user("staff-1"),
                nodeConfiguration(configuration()),
                currentProcessData(processData)
        );

        var layout = (GroupLayoutElement) node.getStaffTaskView(context).layout();
        var description = layout.findChild("manual-action-description-content", RichTextContentElement.class).orElseThrow();
        var uiHeadline = layout.findChild("manual-action-ui-headline", HeadlineContentElement.class).orElseThrow();
        var dataField = layout.findChild("applicantName", TextInputElement.class).orElseThrow();
        var remarkField = layout.findChild("manualActionRemark", RichTextInputElement.class).orElseThrow();

        assertEquals("<p>Bitte führen Sie die Prüfung vor Ort durch.</p>", description.getContent());
        assertEquals("Angaben zur Aufgabe", uiHeadline.getContent());
        assertFalse(Boolean.TRUE.equals(dataField.getDisabled()));
        assertTrue(layout.findChild("manual-action-remark-spacer").isPresent());
        assertEquals(6.0, remarkField.getWeight());
        assertTrue(layout.findChild("manual-action-actions-spacer").isPresent());
    }

    @Test
    void onEventFromStaffTaskView_SaveIsRejectedAsUnknownEvent() {
        var processData = Map.<String, Object>of("applicant", Map.of("name", "Ada"));

        var ex = assertThrows(
                ResponseException.class,
                () -> node.onEventFromStaffTaskView(
                        new ProcessNodeExecutionContextUIStaff(
                                logger(),
                                processNode(configuration()),
                                processInstance("process-owner"),
                                task(
                                        77L,
                                        Map.of(),
                                        Map.of("existing", "node-data"),
                                        processData
                                ),
                                null,
                                user("staff-1"),
                                nodeConfiguration(configuration()),
                                currentProcessData(processData)
                        ),
                        authored(
                                "applicantName", "Grace",
                                "manualActionRemark", "<p>Entwurf gespeichert.</p>"
                        ),
                        "save"
                )
        );

        assertEquals("Die ausgewählte Aktion ist für diese Aufgabe nicht verfügbar. Aktion: save.", ex.getMessage());
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        var controllerError = node.unavailableStaffTaskEvent("save", new AuthoredElementValues());
        assertEquals(ex.getMessage(), controllerError.getMessage());
        assertEquals(ex.getStatus(), controllerError.getStatus());
    }

    @Test
    void onAutoSaveFromStaffTaskView_PersistsDraftInRuntimeData() throws Exception {
        var processData = Map.<String, Object>of("applicant", Map.of("name", "Ada"));

        var result = node.onAutoSaveFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(),
                        processNode(configuration()),
                        processInstance("process-owner"),
                        task(
                                77L,
                                Map.of("keep", "value"),
                                Map.of("existing", "node-data"),
                                processData
                        ),
                        null,
                        user("staff-1"),
                        nodeConfiguration(configuration()),
                        currentProcessData(processData)
                ),
                authored(
                        "applicantName", "Grace",
                        "manualActionRemark", "<p>Entwurf gespeichert.</p>"
                )
        );

        assertTrue(result.isPresent());

        var updated = assertInstanceOf(ProcessNodeExecutionResultTaskUpdated.class, result.get());
        assertEquals("value", updated.getRuntimeData().get("keep"));
        assertEquals(Map.of("existing", "node-data"), updated.getNodeData());
        assertEquals(Map.of("applicant", Map.of("name", "Ada")), updated.getProcessData());

        var draftData = assertInstanceOf(
                AuthoredElementValues.class,
                updated.getRuntimeData().get(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY)
        );
        assertEquals("Grace", draftData.getLiteral("applicantName"));
        assertEquals("<p>Entwurf gespeichert.</p>", draftData.getLiteral("manualActionRemark"));
    }

    @Test
    void onEventFromStaffTaskView_CompleteMergesProcessDataAndStoresRemarkAndDiff() throws Exception {
        var processData = Map.<String, Object>of(
                "applicant", Map.of("name", "Ada", "age", 33),
                "untouched", "value"
        );

        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(),
                        processNode(configuration()),
                        processInstance("process-owner"),
                        task(
                                77L,
                                Map.of(
                                        ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY,
                                        authored(
                                                "applicantName", "Draft",
                                                "manualActionRemark", "<p>Vorab erfasst.</p>"
                                        )
                                ),
                                Map.of(),
                                processData
                        ),
                        null,
                        user("staff-1"),
                        nodeConfiguration(configuration()),
                        currentProcessData(processData)
                ),
                authored(
                        "applicantName", "Grace",
                        "manualActionRemark", "<p>Vor Ort durchgeführt.</p>"
                ),
                "complete"
        );

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());
        assertEquals("output", completed.getViaPort());
        assertEquals(Map.of(), completed.getRuntimeData());
        assertEquals("staff-1", completed.getNodeData().get("processedByUserId"));
        assertEquals("<p>Vor Ort durchgeführt.</p>", completed.getNodeData().get("remark"));
        assertNotNull(completed.getNodeData().get("processedAt"));

        @SuppressWarnings("unchecked")
        var applicant = (Map<String, Object>) completed.getProcessData().get("applicant");
        assertEquals("Grace", applicant.get("name"));
        assertEquals(33, applicant.get("age"));
        assertEquals("value", completed.getProcessData().get("untouched"));

        @SuppressWarnings("unchecked")
        var changedData = (Map<String, Object>) completed.getNodeData().get("data");
        assertEquals(Map.of("name", "Grace"), changedData.get("applicant"));
        assertFalse(completed.getNodeData().containsKey("diff"));
    }

    @Test
    void onEventFromStaffTaskView_CompleteStoresValuesMadeVisibleByProcessData() throws Exception {
        var result = node.onEventFromStaffTaskView(
                staffContextWithConditionalRequiredField(),
                authored("applicantName", "Grace"),
                "complete"
        );

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.orElseThrow());
        assertEquals("output", completed.getViaPort());
        assertEquals(
                node.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()),
                completed.getNodeData().keySet()
        );
        assertEquals(Map.of("requiresApplicantName", true, "applicant", Map.of("name", "Grace")), completed.getProcessData());
        assertEquals(Map.of("applicant", Map.of("name", "Grace")), completed.getNodeData().get("data"));
        assertEquals(Map.of("applicantName", "Grace"), completed.getNodeData().get("unmapped"));
    }

    @Test
    void onEventFromStaffTaskView_CompleteRejectsMissingRequiredValueWhenVisibleByProcessData() throws Exception {
        var context = staffContextWithConditionalRequiredField();

        var error = assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(
                context, new AuthoredElementValues(), "complete"
        ));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        var details = assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails());
        assertNotNull(details.getElementStates().get("applicantName").getError());
    }

    @Test
    void onEventFromStaffTaskView_CompleteKeepsEquivalentTemporalValuesStable() throws Exception {
        var processData = Map.<String, Object>of(
                "date", "2026-05-09",
                "datetime", "2021-02-07T12:15:00+01:00"
        );

        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(),
                        processNode(configurationWithTemporalFields()),
                        processInstance("process-owner"),
                        task(
                                77L,
                                Map.of(),
                                Map.of(),
                                processData
                        ),
                        null,
                        user("staff-1"),
                        nodeConfiguration(configurationWithTemporalFields()),
                        currentProcessData(processData)
                ),
                authored(
                        "dateField", "2026-05-09",
                        "dateTimeField", "2021-02-07T11:15:00.000Z"
                ),
                "complete"
        );

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());

        @SuppressWarnings("unchecked")
        var changedData = (Map<String, Object>) completed.getNodeData().get("data");
        assertEquals("2026-05-09", changedData.get("date"));
        assertEquals("2021-02-07T12:15:00+01:00", changedData.get("datetime"));
        assertFalse(completed.getNodeData().containsKey("diff"));
    }

    @Test
    void onEventFromStaffTaskView_CompletePreservesExistingNullProcessDataEntries() throws Exception {
        var firstArrayItem = new LinkedHashMap<String, Object>();
        firstArrayItem.put("alter", null);
        firstArrayItem.put("name", "Ada");

        var person = new LinkedHashMap<String, Object>();
        person.put("vorname", null);
        person.put("arrtest", List.of(firstArrayItem));

        var processData = new LinkedHashMap<String, Object>();
        processData.put("key", null);
        processData.put("person", person);
        processData.put("dynamischerDatenschluessel", "vorher");

        var configuration = configuration("dynamischerDatenschluessel");

        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(),
                        processNode(configuration),
                        processInstance("process-owner"),
                        task(
                                77L,
                                Map.of(),
                                Map.of(),
                                processData
                        ),
                        null,
                        user("staff-1"),
                        nodeConfiguration(configuration),
                        currentProcessData(processData)
                ),
                authored("applicantName", "reset"),
                "complete"
        );

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());
        assertEquals("reset", completed.getProcessData().get("dynamischerDatenschluessel"));
        assertTrue(completed.getProcessData().containsKey("key"));
        assertNull(completed.getProcessData().get("key"));

        @SuppressWarnings("unchecked")
        var completedPerson = (Map<String, Object>) completed.getProcessData().get("person");
        assertTrue(completedPerson.containsKey("vorname"));
        assertNull(completedPerson.get("vorname"));

        @SuppressWarnings("unchecked")
        var arrtest = (List<Map<String, Object>>) completedPerson.get("arrtest");
        assertTrue(arrtest.getFirst().containsKey("alter"));
        assertNull(arrtest.getFirst().get("alter"));
        assertEquals("Ada", arrtest.getFirst().get("name"));
    }

    @Test
    void onEventFromStaffTaskView_WithoutUiDefinitionCompletesWithoutDataChanges() throws Exception {
        var processData = Map.<String, Object>of("status", "open");

        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff(
                        logger(),
                        processNode(configurationWithoutUi()),
                        processInstance("process-owner"),
                        task(
                                77L,
                                Map.of(),
                                Map.of(),
                                processData
                        ),
                        null,
                        user("staff-1"),
                        nodeConfiguration(configurationWithoutUi()),
                        currentProcessData(processData)
                ),
                authored("manualActionRemark", "<p>Telefonisch bestätigt.</p>"),
                "complete"
        );

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());
        assertEquals(Map.of("status", "open"), completed.getProcessData());
        assertEquals(Map.of(), completed.getNodeData().get("data"));
        assertFalse(completed.getNodeData().containsKey("diff"));
        assertEquals("<p>Telefonisch bestätigt.</p>", completed.getNodeData().get("remark"));
    }

    @Test
    void listRowsKeepTheirOtherDataWhenARowIsRemoved() throws Exception {
        var context = staffContextWithList(ListRowTestSupport.membersList());

        var result = node.onEventFromStaffTaskView(context,
                ListRowTestSupport.withoutFirstRow(node.getStaffTaskView(context).data()), "complete").orElseThrow();

        assertEquals(ListRowTestSupport.MEMBERS_WITHOUT_ADA, result.getProcessData().get("members"));
    }

    @Test
    void computedListRowsKeepTheirOtherDataOrAreRejected() throws Exception {
        var filtered = staffContextWithList(ListRowTestSupport.computedMembersList(
                "$.members.filter(member => member.age > 40).map(member => ({memberName: member.name}))"));
        var result = node.onEventFromStaffTaskView(filtered, node.getStaffTaskView(filtered).data(), "complete").orElseThrow();
        assertEquals(ListRowTestSupport.MEMBERS_WITHOUT_ADA, result.getProcessData().get("members"));

        var changed = staffContextWithList(ListRowTestSupport.computedMembersList(
                "[...$.members].reverse().map(member => ({memberName: member.name + '!'}))"));
        var inputs = node.getStaffTaskView(changed).data();
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(changed, inputs, "complete"));
    }

    @Test
    void conflictingRowsOfTwoListsForTheSameDataAreRejected() throws Exception {
        var context = staffContextWithList(ListRowTestSupport.membersList(), ListRowTestSupport.rolesList());
        var inputs = ListRowTestSupport.withAnotherRole(node.getStaffTaskView(context).data());

        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context, inputs, "complete"));
    }

    private static ProcessNodeExecutionContextUIStaff<ManualActionNodeV1Config> staffContextWithList(ReplicatingContainerLayoutElement... lists) throws Exception {
        var uiDefinition = new GroupLayoutElement();
        uiDefinition.setId("list-root");
        uiDefinition.setChildren(List.of(lists));
        var configuration = configuration();
        configuration.putLiteral(ManualActionNodeV1Config.UI_DEFINITION_FIELD_ID, uiDefinition);
        var processData = ListRowTestSupport.PROCESS_DATA;
        return new ProcessNodeExecutionContextUIStaff<>(logger(), processNode(configuration), processInstance("process-owner"),
                task(77L, Map.of(), Map.of(), processData), null, user("staff-1"), nodeConfiguration(configuration), currentProcessData(processData));
    }

    private static ProcessNodeExecutionContextUIStaff<ManualActionNodeV1Config> staffContextWithConditionalRequiredField()
            throws ElementDataConversionException {
        var configuration = configuration();
        var config = nodeConfiguration(configuration);
        var field = config.uiDefinition.findChild("applicantName", TextInputElement.class).orElseThrow();
        field.setRequired(true);
        field.setVisibility(ElementVisibilityFunctions.of(new NoCodeProcessDataReference("requiresApplicantName")));

        var processData = Map.<String, Object>of("requiresApplicantName", true);
        return new ProcessNodeExecutionContextUIStaff<>(
                logger(), processNode(configuration), processInstance("process-owner"),
                task(77L, Map.of(), Map.of(), processData), null, user("staff-1"),
                config, currentProcessData(processData)
        );
    }

    private static AuthoredElementValues configuration() {
        return configuration("applicant.name");
    }

    private static AuthoredElementValues configuration(String destinationKey) {
        var contentRoot = new GroupLayoutElement();
        contentRoot.setId("manual-action-root");

        var valueField = new TextInputElement();
        valueField.setId("applicantName");
        valueField.setLabel("Name");
        valueField.setDestinationKey(destinationKey);
        contentRoot.setChildren(List.of(valueField));

        return authored(
                "task_description", "<p>Bitte führen Sie die Prüfung vor Ort durch.</p>",
                "ui_definition", contentRoot,
                "assignment_context", assignmentContext()
        );
    }

    private static AuthoredElementValues configurationWithTemporalFields() {
        var contentRoot = new GroupLayoutElement();
        contentRoot.setId("manual-action-root");

        var dateField = new DateInputElement();
        dateField.setId("dateField");
        dateField.setLabel("Datum");
        dateField.setDestinationKey("date");

        var dateTimeField = new DateTimeInputElement();
        dateTimeField.setId("dateTimeField");
        dateTimeField.setLabel("Datum und Uhrzeit");
        dateTimeField.setDestinationKey("datetime");

        contentRoot.setChildren(List.of(dateField, dateTimeField));

        return authored(
                "task_description", "<p>Bitte prüfen Sie die Zeitwerte.</p>",
                "ui_definition", contentRoot,
                "assignment_context", assignmentContext()
        );
    }

    private static AuthoredElementValues configurationWithoutUi() {
        return authored(
                "task_description", "<p>Bitte holen Sie die telefonische Bestätigung ein.</p>",
                "assignment_context", assignmentContext()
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

    private static ProcessNodeEntity processNode(AuthoredElementValues configuration) {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("Freie Aufgabe")
                .setDataKey("manualActionNode")
                .setProcessNodeDefinitionKey("de.aivot.core.manual_action")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(configuration)
                .setOutputMappings(Map.of());
    }

    private static ManualActionNodeV1Config nodeConfiguration(AuthoredElementValues configuration)
            throws ElementDataConversionException {
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("task_description", configuration.getLiteral("task_description"));
        effectiveValues.put("ui_definition", configuration.getLiteral("ui_definition"));
        var assignment = (AssignmentContextInputElementValue) configuration.getLiteral("assignment_context");
        effectiveValues.put(AssignmentContextPreset.selectionId("assignment_context"), assignment.getDomainAndUserSelection());
        effectiveValues.put(AssignmentContextPreset.generalId("assignment_context"), assignment.getGeneralAssigneePreference());
        return ElementPOJOMapper.mapToPOJO(effectiveValues, ManualActionNodeV1Config.class);
    }

    private static ProcessExecutionData currentProcessData(Map<String, Object> processData) {
        return new ProcessExecutionData().addProcessData(processData);
    }

    private static ProcessNodeExecutionInitContext<ManualActionNodeV1Config> initContext(
            ManualActionNodeV1Config config) {
        return new ProcessNodeExecutionInitContext<>(logger(), processNode(configuration()),
                processInstance("process-owner"), task(77L, Map.of(), Map.of(), Map.of()),
                null, new ProcessExecutionData(), config);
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
                .setAssignedUserId("staff-1")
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
        public Optional<String> resolveAssignee(Integer processId,
                                                Integer processVersion,
                                                Long processInstanceId,
                                                Integer currentProcessNodeId,
                                                Long currentProcessInstanceTaskId,
                                                Long previousProcessInstanceTaskId,
                                                String processInstanceAssignedUserId,
                                                AssignmentContextInputElementValue assignmentContext,
                                                List<String> requiredPermissions) {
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
