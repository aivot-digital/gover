package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateTimeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NumberInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeProcessDataReference;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeStaffView;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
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
import org.springframework.http.HttpStatus;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.TestData.authored;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

class DataChangeActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;

    private TestAssignmentContextAssigneeResolverService assigneeResolverService;
    private DataChangeActionNodeV1 node;

    @BeforeEach
    void setUp() {
        assigneeResolverService = new TestAssignmentContextAssigneeResolverService();
        node = new DataChangeActionNodeV1(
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
        assertEquals("Die Einstellungen für die Datenbearbeitung konnten nicht geladen werden.", error.getTitle());
    }

    @Test
    void offersTheManualPhaseDeadline() {
        var config = new DataChangeActionNodeV1Config();
        assertEquals(List.of("dataEntry"), node.getDeadlines(config).stream().map(definition -> definition.key()).toList());
    }

    @Test
    void exportRemovesThePersonenkreisAndKeepsTheUiDefinition() {
        var configuration = configuration();

        var exported = node.cleanConfigurationForExport(configuration.clone());

        assertEquals(Set.of("data_definition"), exported.keySet());
        assertEquals(configuration.get("data_definition"), exported.get("data_definition"));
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
        assertEquals("dataEntry", result.getNewDeadlineKey());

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
                                authored("applicantName", "Grace")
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
        var dataField = layout.findChild("applicantName", TextInputElement.class).orElseThrow();

        assertFalse(Boolean.TRUE.equals(dataField.getDisabled()));
        assertEquals(
                List.of(new TaskViewEvent("Daten übernehmen", "complete")),
                view.events()
        );

        var data = view.data();
        assertEquals("Grace", data.getLiteral("applicantName"));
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
                        authored("applicantName", "Grace"),
                        "save"
                )
        );

        assertEquals("Die ausgewählte Aktion ist für diese Aufgabe nicht verfügbar. Aktion: save.", ex.getMessage());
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
                authored("applicantName", "Grace")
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
    }

    @Test
    void onEventFromStaffTaskView_CompleteMergesProcessDataAndStoresNodeData() throws Exception {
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
                                authored("applicantName", "Draft")
                        ),
                                Map.of(),
                                processData
                        ),
                        null,
                        user("staff-1"),
                        nodeConfiguration(configuration()),
                        currentProcessData(processData)
                ),
                authored("applicantName", "Grace"),
                "complete"
        );

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());
        assertEquals("output", completed.getViaPort());
        assertEquals(Map.of(), completed.getRuntimeData());
        assertEquals("staff-1", completed.getNodeData().get("processedByUserId"));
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
    void completionStoresValuesDerivedFromProcessData() throws Exception {
        var field = new NumberInputElement();
        field.setId("copiedRate");
        field.setDestinationKey("copiedRate");
        field.setValue(new ElementValueFunctions().setNoCode(new NoCodeProcessDataReference("rate")));
        var context = staffContext(configuration(List.of(field), null), Map.of("rate", 5));

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.onEventFromStaffTaskView(context, new AuthoredElementValues(), "complete").orElseThrow());

        assertEquals("output", completed.getViaPort());
        assertEquals(5, completed.getProcessData().get("rate"));
        var storedValue = completed.getProcessData().get("copiedRate");
        assertInstanceOf(Number.class, storedValue);
        assertEquals(0, new BigDecimal(storedValue.toString()).compareTo(BigDecimal.valueOf(5)));
        assertEquals(completed.getProcessData().get("copiedRate"), ((Map<?, ?>) completed.getNodeData().get("data")).get("copiedRate"));
    }

    @Test
    void completionRejectsMissingRequiredValueWhenVisibleByProcessData() throws Exception {
        var field = new TextInputElement();
        field.setId("reason");
        field.setDestinationKey("reason");
        field.setRequired(true);
        field.setVisibility(ElementVisibilityFunctions.of(new NoCodeProcessDataReference("requiresReason")));
        var context = staffContext(configuration(List.of(field), null), Map.of("requiresReason", true));

        var error = assertThrows(ResponseException.class, () ->
                node.onEventFromStaffTaskView(context, new AuthoredElementValues(), "complete"));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        var details = assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails());
        assertNotNull(details.getElementStates().get("reason").getError());
    }

    @Test
    void clearingAnOptionalFieldKeepsItsProcessDataKey() throws Exception {
        var context = staffContext(configuration(), Map.of("applicant", Map.of("name", "Ada", "age", 33)));

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.onEventFromStaffTaskView(context, authored("applicantName", null), "complete").orElseThrow());

        var applicant = assertInstanceOf(Map.class, completed.getProcessData().get("applicant"));
        assertTrue(applicant.containsKey("name"));
        assertNull(applicant.get("name"));
        assertEquals(33, applicant.get("age"));
    }

    @Test
    void completingUnchangedDataDoesNotClaimAChangeInTheSummary() throws Exception {
        var processData = Map.<String, Object>of("applicant", Map.of("name", "Ada", "age", 33));
        var configuration = configuration();
        var config = nodeConfiguration(configuration);
        var executingNode = processNode(configuration).setDescription("Anschrift prüfen");
        var instance = processInstance("staff-1");
        var currentTask = task(77L, Map.of(), Map.of(), processData);
        var actor = user("staff-1").setFullName("Ada Beispiel");
        var remark = "50 % geprüft";

        var result = node.onEventFromStaffTaskView(
                new ProcessNodeExecutionContextUIStaff<>(
                        logger(), executingNode, instance, currentTask, null, actor, config,
                        currentProcessData(processData)
                ),
                authored("applicantName", "Ada", "dataChangeRemark", remark),
                "complete"
        );

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.orElseThrow());
        assertEquals(processData, completed.getProcessData());
        assertEquals(remark, completed.getNodeData().get("remark"));
        currentTask.setProcessData(completed.getProcessData())
                .setNodeData(completed.getNodeData())
                .setRuntimeData(completed.getRuntimeData())
                .setStatus(ProcessTaskStatus.Completed)
                .setFinished(Instant.now());

        var markdown = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                config, executingNode, instance, currentTask, null, actor, null, completed.getViaPort()
        ));

        assertTrue(markdown.startsWith("Die Bearbeitung der Vorgangsdaten wurde"), markdown);
        assertTrue(markdown.contains("durch „Ada Beispiel“ abgeschlossen."), markdown);
        assertFalse(markdown.contains("geändert"), markdown);
        assertTrue(markdown.endsWith("\n\nÄnderungsvermerk\n:   " + remark + "\n\nKurzbeschreibung\n:   Anschrift prüfen"), markdown);
    }

    @Test
    void onEventFromStaffTaskView_CompletePatchesArrayItemWithoutReplacingArray() throws Exception {
        var processData = Map.<String, Object>of(
                "members", List.of(
                        Map.of("name", "Ada", "age", 33),
                        Map.of("name", "Bob", "age", 41)
                ),
                "untouched", "value"
        );
        var configuration = configuration("members[0].name", null);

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
                authored("applicantName", "Grace"),
                "complete"
        );

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());
        assertEquals("value", completed.getProcessData().get("untouched"));

        @SuppressWarnings("unchecked")
        var members = (List<Map<String, Object>>) completed.getProcessData().get("members");
        assertEquals(2, members.size());
        assertEquals("Grace", members.getFirst().get("name"));
        assertEquals(33, members.getFirst().get("age"));
        assertEquals(Map.of("name", "Bob", "age", 41), members.get(1));

        @SuppressWarnings("unchecked")
        var changedData = (Map<String, Object>) completed.getNodeData().get("data");
        assertEquals(List.of(Map.of("name", "Grace")), changedData.get("members"));
        assertFalse(completed.getNodeData().containsKey("diff"));
    }

    @Test
    void onEventFromStaffTaskView_CompletePatchesReplicatingContainerRowsWithoutReplacingSiblingFields() throws Exception {
        var processData = Map.<String, Object>of(
                "members", List.of(
                        Map.of(
                                "name", "Ada",
                                "age", 33,
                                "address", Map.of("street", "Main Street 1")
                        ),
                        Map.of(
                                "name", "Bob",
                                "age", 41,
                                "address", Map.of("street", "Side Alley 2")
                        )
                ),
                "untouched", "value"
        );

        var memberName = new TextInputElement();
        memberName.setId("memberName");
        memberName.setLabel("Name");
        memberName.setDestinationKey("name");

        var members = new ReplicatingContainerLayoutElement();
        members.setId("membersEditor");
        members.setDestinationKey("members");
        members.setChildren(List.<BaseFormElement>of(memberName));

        var configuration = configuration(List.<BaseFormElement>of(members), null);

        var context = staffContext(configuration, processData);
        var rows = ReplicatingContainerLayoutElement._formatValue(node.getStaffTaskView(context).data().getLiteral("membersEditor"));
        rows.getFirst().getValues().putLiteral("memberName", "Grace");

        var result = node.onEventFromStaffTaskView(context, authored("membersEditor", rows), "complete");

        assertTrue(result.isPresent());

        var completed = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, result.get());
        assertEquals("value", completed.getProcessData().get("untouched"));

        @SuppressWarnings("unchecked")
        var membersData = (List<Map<String, Object>>) completed.getProcessData().get("members");
        assertEquals(2, membersData.size());
        assertEquals("Grace", membersData.getFirst().get("name"));
        assertEquals(33, membersData.getFirst().get("age"));
        assertEquals(Map.of("street", "Main Street 1"), membersData.getFirst().get("address"));
        assertEquals(Map.of(
                "name", "Bob",
                "age", 41,
                "address", Map.of("street", "Side Alley 2")
        ), membersData.get(1));

        @SuppressWarnings("unchecked")
        var changedData = (Map<String, Object>) completed.getNodeData().get("data");
        assertEquals(
                List.of(
                        Map.of("name", "Grace"),
                        Map.of("name", "Bob")
                ),
                changedData.get("members")
        );
        assertFalse(completed.getNodeData().containsKey("diff"));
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

        var configuration = configuration("dynamischerDatenschluessel", null);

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
    void listRowsKeepTheirOtherDataWhenRowsAreRemovedMovedAndAdded() throws Exception {
        var processData = Map.<String, Object>of("members", List.of(
                Map.of("name", "Ada", "age", 33),
                Map.of("name", "Bob", "age", 41, "pets", List.of(Map.of("name", "Mia", "chip", 1), Map.of("name", "Rex", "chip", 2))),
                Map.of("name", "Cem", "age", 52, "pets", List.of(Map.of("name", "Kim", "chip", 3)))));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersListWithPets()), null), processData);

        var rows = ListRowTestSupport.rows(node.getStaffTaskView(context).data());
        var bob = rows.get(1);
        bob.getValues().putLiteral("petsList", List.of(
                new ReplicatingContainerLayoutElementValue().setId("019b0000-0000-7000-8000-000000000001").setValues(authored("petName", "Tom")),
                ReplicatingContainerLayoutElement._formatValue(bob.getValues().getLiteral("petsList")).get(1)));
        var added = new ReplicatingContainerLayoutElementValue().setId("019b0000-0000-7000-8000-000000000002").setValues(authored("memberName", "Dana"));
        var result = node.onEventFromStaffTaskView(context, authored("membersList", List.of(rows.get(2), added, bob)), "complete").orElseThrow();

        var dana = new LinkedHashMap<String, Object>();
        dana.put("name", "Dana");
        dana.put("pets", null);
        assertEquals(Map.of("members", List.of(
                Map.of("name", "Cem", "age", 52, "pets", List.of(Map.of("name", "Kim", "chip", 3))),
                dana,
                Map.of("name", "Bob", "age", 41, "pets", List.of(Map.of("name", "Tom"), Map.of("name", "Rex", "chip", 2)))
        )), result.getProcessData());
    }

    @Test
    void listRowsThatOnlyTheirFieldsAddressKeepTheirOtherData() throws Exception {
        var members = ListRowTestSupport.membersList();
        members.setDestinationKey(null);
        ((TextInputElement) members.getChildren().getFirst()).setDestinationKey("members[*].name");
        var context = staffContext(configuration(List.of(members), null), ListRowTestSupport.PROCESS_DATA);

        var result = node.onEventFromStaffTaskView(context,
                ListRowTestSupport.withoutFirstRow(node.getStaffTaskView(context).data()), "complete").orElseThrow();

        assertEquals(ListRowTestSupport.MEMBERS_WITHOUT_ADA, result.getProcessData().get("members"));
    }

    @Test
    void expressionsReadTheListRowsAsTheyAreStored() throws Exception {
        var firstAge = new NumberInputElement();
        firstAge.setId("firstAge");
        firstAge.setDestinationKey("firstAge");
        firstAge.setValue(new ElementValueFunctions().setNoCode(new NoCodeProcessDataReference("members[0].age")));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), firstAge), null), ListRowTestSupport.PROCESS_DATA);

        var result = node.onEventFromStaffTaskView(context,
                ListRowTestSupport.withoutFirstRow(node.getStaffTaskView(context).data()), "complete").orElseThrow();

        assertEquals(0, new BigDecimal(result.getProcessData().get("firstAge").toString()).compareTo(BigDecimal.valueOf(41)));
    }

    @Test
    void draftsOfSortableListsKeepTheOnlyRowThatIsLeft() throws Exception {
        var members = ListRowTestSupport.membersList();
        members.setSortable(true);
        var configuration = configuration(List.of(members), null);
        var draft = authored("membersList", List.of(Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01", "values", authored("memberName", "Ada L."))));
        var context = draftContext(configuration, draft, Map.of("members", List.of(Map.of("name", "Ada", "age", 33))));

        var view = node.getStaffTaskView(context);

        assertTrue(view.layout().findChild(ProcessNodeStaffView.UNMATCHED_LISTS_ALERT_ID).isEmpty());
        assertEquals(List.of(Map.of("name", "Ada L.", "age", 33)),
                node.onEventFromStaffTaskView(context, view.data(), "complete").orElseThrow().getProcessData().get("members"));
    }

    @Test
    void draftsNameTheListsThatStartOver() throws Exception {
        var members = ListRowTestSupport.membersListWithPets();
        members.setLabel("Mitglieder");
        var pets = (ReplicatingContainerLayoutElement) members.getChildren().getLast();
        pets.setLabel("Haus*tiere");
        pets.setSortable(true);
        var processData = Map.<String, Object>of("members", List.of(
                Map.of("name", "Ada", "pets", List.of()),
                Map.of("name", "Bob", "pets", List.of(Map.of("name", "Mia", "chip", 1), Map.of("name", "Rex", "chip", 2)))));
        var configuration = configuration(List.of(members), null);

        assertEquals("„Haus\\*tiere“ („Mitglieder“, Datensatz 2)", namedLists(draftContext(configuration, petsDraft("Mia", "Rexi"), processData)));
        assertEquals("„Haus\\*tiere“ („Mitglieder“, Datensatz 2)", namedLists(draftContext(configuration, petsDraft("Rex"), processData)));
        // The draft contains no changes that could get lost.
        assertNull(namedLists(draftContext(configuration, petsDraft("Mia", "Rex"), processData)));

        // The next draft has the row IDs of the task view.
        var data = node.getStaffTaskView(draftContext(configuration, petsDraft("Rex"), processData)).data();
        assertNull(namedLists(draftContext(configuration, data, processData)));
    }

    private AuthoredElementValues petsDraft(String... pets) {
        var rows = Arrays.stream(pets).map(pet -> Map.of("id", UUID.randomUUID().toString(), "values", authored("petName", pet))).toList();
        return authored("membersList", List.of(
                Map.of("id", UUID.randomUUID().toString(), "values", authored("memberName", "Ada")),
                Map.of("id", UUID.randomUUID().toString(), "values", authored("memberName", "Bob", "petsList", rows))));
    }

    private String namedLists(ProcessNodeExecutionContextUIStaff<DataChangeActionNodeV1Config> context) throws Exception {
        return node.getStaffTaskView(context).layout().findChild(ProcessNodeStaffView.UNMATCHED_LISTS_ALERT_ID, AlertContentElement.class)
                .map(alert -> alert.getText().replaceAll("(?s).*Betroffen: (.*?)\\. .*", "$1"))
                .orElse(null);
    }

    @Test
    void draftsWithRandomRowIdsKeepTheirRowsOnlyIfNoneWasRemoved() throws Exception {
        var ada = Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01", "values", authored("memberName", "Ada L."));
        var bob = Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a02", "values", authored("memberName", "Bob"));
        var configuration = configuration(List.of(ListRowTestSupport.membersList()), null);

        var complete = draftContext(configuration, authored("membersList", List.of(ada, bob), "dataChangeRemark", "Notiz"), ListRowTestSupport.PROCESS_DATA);
        var result = node.onEventFromStaffTaskView(complete, node.getStaffTaskView(complete).data(), "complete").orElseThrow();
        assertEquals(List.of(Map.of("name", "Ada L.", "age", 33), Map.of("name", "Bob", "age", 41)), result.getProcessData().get("members"));

        // Nothing shows whether Ada or Bob is left, so the list starts over and the other inputs stay.
        var view = node.getStaffTaskView(draftContext(configuration, authored("membersList", List.of(bob), "dataChangeRemark", "Notiz"),
                ListRowTestSupport.PROCESS_DATA));
        assertEquals(List.of("Ada", "Bob"), ListRowTestSupport.rows(view.data()).stream()
                .map(row -> row.getValues().getLiteral("memberName")).toList());
        assertEquals("Notiz", view.data().getLiteral("dataChangeRemark"));
    }

    @Test
    void computedListRowsKeepTheOtherDataOfTheRowsThatTheyShow() throws Exception {
        var ada = Map.of("name", "Ada", "age", 33);
        var bob = Map.of("name", "Bob", "age", 41);
        var dana = Map.of("name", "Dana");
        var expectedMembers = Map.of(
                "$.members.map(member => ({memberName: member.name}))", List.of(ada, bob),
                "[...$['members']].reverse().map(member => ({memberName: member.name}))", List.of(bob, ada),
                "$.members.filter(member => member.age > 40).map(member => ({memberName: member.name}))", List.of(bob),
                "[{memberName: 'Dana'}, ...$.members.map(member => ({memberName: member.name}))]", List.of(dana, ada, bob),
                // The IDs of the computation name no row of the process data.
                "$.members.map(member => ({id: member.name, values: {memberName: member.name}}))", List.of(ada, bob)
        );

        for (var entry : expectedMembers.entrySet()) {
            var completed = complete(ListRowTestSupport.computedMembersList(entry.getKey()), ListRowTestSupport.PROCESS_DATA);
            assertEquals(entry.getValue(), completed.getProcessData().get("members"), entry.getKey());
        }
    }

    @Test
    void computedListRowsKeepTheirOtherDataWhenTheyShowFurtherValues() throws Exception {
        var label = new TextInputElement();
        label.setId("memberLabel");
        label.setDestinationKey("label");
        var members = ListRowTestSupport.computedMembersList(
                "$.members.map(member => ({memberName: member.name, memberLabel: member.name + ' (' + member.age + ')'}))");
        members.setChildren(List.of(members.getChildren().getFirst(), label));

        assertEquals(List.of(Map.of("name", "Ada", "age", 33, "label", "Ada (33)"), Map.of("name", "Bob", "age", 41, "label", "Bob (41)")),
                complete(members, ListRowTestSupport.PROCESS_DATA).getProcessData().get("members"));
    }

    @Test
    void nestedComputedListRowsKeepTheirOtherData() throws Exception {
        var members = ListRowTestSupport.membersListWithPets();
        members.setDisabled(true);
        members.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "[...$.members].reverse().map(member => ({memberName: member.name, petsList: member.pets.map(pet => ({petName: pet.name}))}))")));
        var ada = Map.of("name", "Ada", "age", 33, "pets", List.of(Map.of("name", "Mia", "chip", 1), Map.of("name", "Rex", "chip", 2)));
        var bob = Map.of("name", "Bob", "age", 41, "pets", List.of(Map.of("name", "Kim", "chip", 3)));

        assertEquals(List.of(bob, ada), complete(members, Map.of("members", List.of(ada, bob))).getProcessData().get("members"));
    }

    @Test
    void computedListRowsWithEqualContentsOnlyKeepTheirOtherDataIfNoneIsMissing() throws Exception {
        var adas = List.of(Map.of("name", "Ada", "age", 33), Map.of("name", "Ada", "age", 41));
        var unchanged = ListRowTestSupport.computedMembersList("$.members.map(member => ({memberName: member.name}))");
        assertEquals(adas, complete(unchanged, Map.of("members", adas)).getProcessData().get("members"));

        assertAmbiguousRows("$.members.filter(member => member.age > 40).map(member => ({memberName: member.name}))", adas);
        // The computation returns another ID than the one of the row with the same name.
        assertAmbiguousRows("[{id: 'c-3', values: {memberName: 'Ada'}}, {id: $.members[1].id, values: {memberName: 'Ada'}}]",
                List.of(Map.of("id", "a-1", "name", "Ada", "age", 33), Map.of("id", "b-2", "name", "Ada", "age", 41)));
    }

    @Test
    void nestedComputedListsKeepTheOtherDataOfTheRowsThatTheyLeaveIn() throws Exception {
        var members = ListRowTestSupport.membersListWithPets();
        members.setDisabled(true);
        members.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "$.members.map(member => ({memberName: member.name, petsList: member.pets.slice(1).map(pet => ({petName: pet.name}))}))")));
        var rex = Map.of("name", "Rex", "chip", 2);
        var processData = Map.<String, Object>of("members", List.of(
                Map.of("name", "Ada", "age", 33, "pets", List.of(Map.of("name", "Mia", "chip", 1), rex))));

        assertEquals(List.of(Map.of("name", "Ada", "age", 33, "pets", List.of(rex))),
                complete(members, processData).getProcessData().get("members"));
    }

    @Test
    void nestedComputedListsOnlyKeepTheirPlaceIfTheyDoNotMoveOrLookUpRows() throws Exception {
        assertEquals(List.of(Map.of("name", "Ada!", "order", List.of(2, 1), "pets", List.of(Map.of("name", "aiM", "chip", 1), Map.of("name", "xeR", "chip", 2)))),
                completePets("member.pets"));
        assertThrows(ResponseException.class, () -> completePets("[...member.pets].reverse()"));
        assertThrows(ResponseException.class, () -> completePets("member.order.map(chip => member.pets.find(pet => pet.chip === chip))"));
    }

    @Test
    void nestedRowsFromOtherDataWithTheSameKeyFollowTheirValuesInsteadOfTheirPosition() throws Exception {
        var members = ListRowTestSupport.membersListWithPets();
        members.setDisabled(true);
        members.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "$.application.persons.map(person => ({memberName: person.name, petsList: person.pets.map(pet => ({petName: pet.name}))}))")));
        var mia = Map.of("name", "Mia", "chip", 1);
        var rex = Map.of("name", "Rex", "chip", 2);

        var completed = complete(members, Map.of(
                "application", Map.of("persons", List.of(Map.of("name", "Ada", "pets", List.of(Map.of("name", "Rex"), Map.of("name", "Mia"))))),
                "members", List.of(Map.of("name", "Ada", "age", 33, "pets", List.of(mia, rex)))));

        assertEquals(List.of(Map.of("name", "Ada", "age", 33, "pets", List.of(rex, mia))), completed.getProcessData().get("members"));
    }

    private Object completePets(String pets) throws Exception {
        var members = ListRowTestSupport.membersListWithPets();
        members.setDisabled(true);
        members.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "$.members.map(member => ({memberName: member.name + '!', petsList: " + pets + ".map(pet => ({petName: pet.name.split('').reverse().join('')}))}))")));
        return complete(members, Map.of("members", List.of(Map.of("name", "Ada", "order", List.of(2, 1), "pets",
                List.of(Map.of("name", "Mia", "chip", 1), Map.of("name", "Rex", "chip", 2)))))).getProcessData().get("members");
    }

    @Test
    void aListThatCanBeEditedStartsWithTheRowsOfTheProcessDataInsteadOfComputedOnes() throws Exception {
        var members = ListRowTestSupport.computedMembersList("$.members.map(member => ({memberName: member.name.toUpperCase()}))");
        members.setDisabled(false);

        assertEquals(ListRowTestSupport.PROCESS_DATA.get("members"),
                complete(members, ListRowTestSupport.PROCESS_DATA).getProcessData().get("members"));
    }

    @Test
    void computedListRowsWithOtherContentsAreOnlyRejectedIfDataWouldBeLost() throws Exception {
        var members = List.of(Map.of("name", "Ada", "age", 33), Map.of("name", "Bob", "age", 41));
        var code = "$.members.map(member => ({memberName: member.name.toUpperCase()}))";
        // One row for each member in the same order shows who is who.
        assertEquals(List.of(Map.of("name", "ADA", "age", 33), Map.of("name", "BOB", "age", 41)),
                complete(ListRowTestSupport.computedMembersList(code), Map.of("members", members)).getProcessData().get("members"));

        assertAmbiguousRows(code.replace("$.members", "[...$.members].reverse()"), members);
        assertAmbiguousRows(code.replace("$.members", "$.members.filter(member => member.age > 40)"), members);
        // Nothing shows whether Dana is a changed member.
        assertAmbiguousRows("[{memberName: 'Dana'}]", members);
        // Someone else takes the place of Bob.
        assertAmbiguousRows("[...$.members.filter(member => member.age < 40).map(member => ({memberName: member.name})), {memberName: 'Dana'}]", members);

        // The list shows everything that the process data contain.
        assertEquals(List.of(Map.of("name", "ADA")),
                complete(ListRowTestSupport.computedMembersList(code), Map.of("members", List.of(Map.of("name", "Ada")))).getProcessData().get("members"));

        // The computation tells which row it has changed, and that another row is new.
        var membersWithIds = List.of(Map.of("id", "a-1", "name", "Ada", "age", 33), Map.of("id", "b-2", "name", "Bob", "age", 41));
        var withIds = ListRowTestSupport.computedMembersList(
                "[{id: 'c-3', values: {memberName: 'Dana'}}, {id: $.members[1].id, values: {memberName: $.members[1].name.toUpperCase()}}]");
        assertEquals(List.of(Map.of("name", "Dana"), Map.of("id", "b-2", "name", "BOB", "age", 41)),
                complete(withIds, Map.of("members", membersWithIds)).getProcessData().get("members"));
    }

    private void assertAmbiguousRows(String code, List<?> members) throws Exception {
        assertAmbiguous(assertThrows(ResponseException.class, () -> complete(ListRowTestSupport.computedMembersList(code), Map.of("members", members))));
    }

    private static void assertAmbiguous(ResponseException error) {
        var details = assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails());
        assertTrue(details.getElementStates().get("membersList").getError().startsWith("Die Datensätze dieser Liste"));
    }

    @Test
    void draftsWithTheRowIdsOfTheProcessDataKeepTheirRows() throws Exception {
        // Earlier versions prefilled rows with their own IDs, which can look like those of rows that someone added.
        var ada = Map.<String, Object>of("id", "019b0000-0000-7000-8000-0000000000a1", "name", "Ada", "age", 33);
        var bob = Map.<String, Object>of("id", "b-2", "name", "Bob", "age", 41);
        var cem = Map.<String, Object>of("name", "Cem", "age", 52);
        var added = Map.of("id", "019b0000-0000-7000-8000-000000000001", "values", authored("memberName", "Dana"));
        var adaRow = Map.of("id", ada.get("id"), "values", authored("memberName", "Ada"));
        var bobRow = Map.of("id", "b-2", "values", authored("memberName", "Bob"));
        var cemRow = Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01", "values", authored("memberName", "Cem"));

        assertEquals(List.of(ada, bob), completeDraft(List.of(adaRow, bobRow), List.of(ada, bob)));
        assertEquals(List.of(bob, Map.of("name", "Dana")), completeDraft(List.of(bobRow, added), List.of(ada, bob)));
        assertEquals(List.of(ada, bob, cem), completeDraft(List.of(adaRow, bobRow, cemRow), List.of(ada, bob, cem)));
        // Rows that share their ID can only be told apart by their position.
        var twin = Map.<String, Object>of("id", ada.get("id"), "name", "Ada", "age", 41);
        assertEquals(List.of(ada, twin), completeDraft(List.of(adaRow, adaRow), List.of(ada, twin)));
    }

    private Object completeDraft(List<?> rows, List<?> members) throws Exception {
        var context = draftContext(configuration(List.of(ListRowTestSupport.membersList()), null), authored("membersList", rows), Map.of("members", members));
        return node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData().get("members");
    }

    @Test
    void onlyTheNestedListOfADraftStartsOverIfItsRowsCannotBeMatched() throws Exception {
        var processData = Map.<String, Object>of("members", List.of(
                Map.of("name", "Ada", "age", 33, "pets", List.of(Map.of("name", "Mia", "chip", 1), Map.of("name", "Rex", "chip", 2))),
                Map.of("name", "Bob", "age", 41, "pets", List.of(Map.of("name", "Kim", "chip", 3)))));
        var rex = Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a11", "values", authored("petName", "Rex"));
        var kim = Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a12", "values", authored("petName", "Kimi"));
        var draft = authored("membersList", List.of(
                Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a01", "values", authored("memberName", "Ada L.", "petsList", List.of(rex))),
                Map.of("id", "3f0c1b52-7f0e-4a53-9a53-0d6a1f0f7a02", "values", authored("memberName", "Bob B.", "petsList", List.of(kim)))));
        var context = draftContext(configuration(List.of(ListRowTestSupport.membersListWithPets()), null), draft, processData);

        var result = node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow();

        assertEquals(List.of(
                Map.of("name", "Ada L.", "age", 33, "pets", List.of(Map.of("name", "Mia", "chip", 1), Map.of("name", "Rex", "chip", 2))),
                Map.of("name", "Bob B.", "age", 41, "pets", List.of(Map.of("name", "Kimi", "chip", 3)))
        ), result.getProcessData().get("members"));
    }

    @Test
    void twoListsForTheSameDataKeepTheChangesOfBoth() throws Exception {
        var ada = Map.of("name", "Ada", "age", 33, "role", "Kasse");
        var bob = Map.of("name", "Bob", "age", 41, "role", "Vorstand");
        var dana = Map.of("name", "Dana", "role", "Vorsitz");
        var withoutRole = Map.of("name", "Dana");

        assertEquals(List.of(ada, bob), completeNamesAndRoles(List.of(0, 1), List.of(0, 1)));
        assertEquals(List.of(ada, bob, dana), completeNamesAndRoles(List.of(0, 1, -1), List.of(0, 1, -1)));
        assertEquals(List.of(dana, bob), completeNamesAndRoles(List.of(-1, 1), List.of(-1, 1)));
        assertEquals(List.of(bob, ada), completeNamesAndRoles(List.of(1, 0), List.of(1, 0)));
        // The second list follows the first one, which loses nothing.
        assertEquals(List.of(bob, withoutRole, ada), completeNamesAndRoles(List.of(1, -1, 0), List.of(0, 1)));
        assertEquals(List.of(bob), completeNamesAndRoles(List.of(1), List.of(0, 1)));
    }

    @Test
    void rowChangesThatTheFirstListForTheSameDataWouldDiscardAreRejected() {
        assertConflictingRows(List.of(0, 1), List.of(0, 1, -1));
        assertConflictingRows(List.of(0, 1), List.of(0));
        assertConflictingRows(List.of(0, 1), List.of(1, 0));
        assertConflictingRows(List.of(0, 1, -1), List.of(0, 1, -1, -1));
        assertConflictingRows(List.of(0), List.of(1));
        // The first list removes the row of a member whose role was changed.
        assertConflictingRows(List.of(1), List.of(0, 1), "Schriftführung");
    }

    @Test
    void aListThatNobodyCanEditFollowsTheRowsOfAnotherListForTheSameData() throws Exception {
        var names = ListRowTestSupport.membersList();
        names.setDisabled(true);
        var ada = Map.of("name", "Ada", "age", 33, "role", "Kasse");
        var bob = Map.of("name", "Bob", "age", 41, "role", "Vorstand");

        assertEquals(List.of(bob, ada, Map.of("role", "Vorsitz")), completeNamesAndRoles(names, List.of(0, 1), List.of(1, 0, -1), null));
        // Nobody can change the rows of a computed list, so it only follows.
        var computed = ListRowTestSupport.computedMembersList("$.members.slice(1).map(member => ({memberName: member.name}))");
        assertEquals(List.of(ada, bob), completeNamesAndRoles(computed, List.of(0, 1), List.of(0, 1), null));
    }

    @Test
    void computedRowsThatPeopleCanEditDoNotDisappearBecauseOfAnotherListForTheSameData() throws Exception {
        var roles = ListRowTestSupport.rolesList();
        roles.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("[{memberRole: 'Kasse'}, {memberRole: 'Vorstand'}]")));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), roles), null), Map.of());

        assertNotNull(rejectedStates(context, new AuthoredElementValues()).get("rolesList").getError());
        var names = authored("membersList", List.of(Map.of("values", authored("memberName", "Ada")), Map.of("values", authored("memberName", "Bob"))));
        assertEquals(List.of(Map.of("name", "Ada", "role", "Kasse"), Map.of("name", "Bob", "role", "Vorstand")),
                node.onEventFromStaffTaskView(context, names, "complete").orElseThrow().getProcessData().get("members"));
    }

    @Test
    void conflictingRowsOfNestedListsAreReportedInTheirRow() throws Exception {
        var chip = new TextInputElement();
        chip.setId("petChip");
        chip.setDestinationKey("chip");
        var chips = new ReplicatingContainerLayoutElement();
        chips.setId("chipsList");
        chips.setDestinationKey("pets");
        chips.setChildren(List.of(chip));
        var roles = ListRowTestSupport.rolesList();
        roles.setChildren(List.of(roles.getChildren().getFirst(), chips));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersListWithPets(), roles), null), Map.of("members", List.of(
                Map.of("name", "Ada", "pets", List.of(Map.of("name", "Mia", "chip", "1"))),
                Map.of("name", "Bob", "pets", List.of(Map.of("name", "Kim", "chip", "3"))))));
        var inputs = node.getStaffTaskView(context).data();
        var bob = ReplicatingContainerLayoutElement._formatValue(inputs.getLiteral("rolesList")).getLast().getValues();
        bob.putLiteral("chipsList", ListRowTestSupport.arrange(bob, "chipsList", List.of(0, -1), "petChip", "4"));

        var states = rejectedStates(context, inputs);

        var rows = states.get("rolesList").getSubStates();
        assertNull(states.get("rolesList").getError());
        assertNull(rows.getFirst().getStates().get("chipsList").getError());
        assertTrue(rows.getLast().getStates().get("chipsList").getError().startsWith("Diese Liste und eine andere Liste"));

        // The same change in the first list resolves the conflict.
        var bobWithName = ListRowTestSupport.rows(inputs).getLast().getValues();
        bobWithName.putLiteral("petsList", ListRowTestSupport.arrange(bobWithName, "petsList", List.of(0, -1), "petName", "Rex"));
        var result = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow();
        assertEquals(List.of(Map.of("name", "Kim", "chip", "3"), Map.of("name", "Rex", "chip", "4")),
                ((Map<?, ?>) ((List<?>) result.getProcessData().get("members")).getLast()).get("pets"));
    }

    @Test
    void computedColumnsCanBeFilledInAndUpdatedInTheRowsOfTheProcessData() throws Exception {
        var quantity = Map.<String, Object>of("name", "Stuhl", "quantity", 3, "total", "20");
        var other = Map.<String, Object>of("name", "Tisch", "quantity", 2, "total", "20");
        var name = "itemName: item.name, ";
        var total = "itemTotal: String(item.quantity * 10)";
        var expected = List.of(Map.of("name", "Stuhl", "quantity", 3, "total", "30"), other);

        assertEquals(expected, completeItems("$.items.map(item => ({" + name + total + "}))", List.of(quantity, other)));
        assertEquals(expected, completeItems("$.items.filter(item => item.name).map(item => ({" + name + total + "}))", List.of(quantity, other)));
        assertEquals(expected, completeItems("const rows = []; for (const item of $.items) { rows.push({" + name + total + "}); } rows", List.of(quantity, other)));
        // Another item had the same total before.
        assertEquals(List.of(Map.of("quantity", 3, "total", "30"), Map.of("quantity", 2, "total", "20")),
                completeItems("$.items.map(item => ({" + total + "}))", List.of(Map.of("quantity", 3, "total", "20"), Map.of("quantity", 2, "total", "30"))));
        // The list shows nothing that the process data already contain.
        assertEquals(List.of(Map.of("quantity", 3, "total", "30"), Map.of("quantity", 2, "total", "20")),
                completeItems("$.items.map(item => ({" + total + "}))", List.of(Map.of("quantity", 3), Map.of("quantity", 2))));
    }

    private Object completeItems(String code, List<?> items) throws Exception {
        var total = new TextInputElement();
        total.setId("itemTotal");
        total.setDestinationKey("total");
        var name = new TextInputElement();
        name.setId("itemName");
        name.setDestinationKey("name");
        var list = ListRowTestSupport.computedMembersList(code);
        list.setDestinationKey("items");
        list.setChildren(code.contains("itemName") ? List.of(name, total) : List.of(total));
        return complete(list, Map.of("items", items)).getProcessData().get("items");
    }

    @Test
    void computedRowsWithAFieldThatIsComputedInTheRowAreFoundAgain() throws Exception {
        var label = new TextInputElement();
        label.setId("memberLabel");
        label.setDestinationKey("label");
        label.setDisabled(true);
        label.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("'Mitglied'")));
        var members = ListRowTestSupport.computedMembersList("[...$.members].reverse().map(member => ({memberName: member.name}))");
        members.setChildren(List.of(members.getChildren().getFirst(), label));

        var first = complete(members, ListRowTestSupport.PROCESS_DATA).getProcessData();
        var second = complete(members, first).getProcessData();

        assertEquals(List.of(Map.of("name", "Ada", "age", 33, "label", "Mitglied"), Map.of("name", "Bob", "age", 41, "label", "Mitglied")),
                second.get("members"));
    }

    @Test
    void computedRowsThatReturnTheIdOfTheProcessDataKeepTheirOtherData() throws Exception {
        var code = "[...$.members].reverse().map(member => ({id: member.id, values: {memberName: member.name.toUpperCase()}}))";
        for (var ids : List.of(List.<Object>of("a-1", "b-2"), List.<Object>of(17, 18))) {
            var processData = Map.<String, Object>of("members", List.of(
                    Map.of("id", ids.getFirst(), "name", "Ada", "age", 33), Map.of("id", ids.getLast(), "name", "Bob", "age", 41)));
            for (var hasOwnKey : List.of(true, false)) {
                var members = ListRowTestSupport.computedMembersList(code);
                if (!hasOwnKey) {
                    members.setDestinationKey(null);
                    ((TextInputElement) members.getChildren().getFirst()).setDestinationKey("members[*].name");
                }

                assertEquals(List.of(Map.of("id", ids.getLast(), "name", "BOB", "age", 41), Map.of("id", ids.getFirst(), "name", "ADA", "age", 33)),
                        complete(members, processData).getProcessData().get("members"), ids + ", own key: " + hasOwnKey);
            }
        }
    }

    @Test
    void computedRowsFromOtherDataKeepTheirOtherDataOrAreRejected() throws Exception {
        var ada = Map.<String, Object>of("name", "Ada", "age", 33);
        var bob = Map.<String, Object>of("name", "Bob", "age", 41);
        var renamedAda = Map.of("name", "Ada L.", "age", 33);

        assertEquals(List.of(renamedAda), completeFromApplication(List.of("Ada L."), List.of(ada)));
        assertEquals(List.of(renamedAda, bob), completeFromApplication(List.of("Ada L.", "Bob"), List.of(ada, bob)));
        assertEquals(List.of(bob, ada, Map.of("name", "Dana")), completeFromApplication(List.of("Bob", "Ada", "Dana"), List.of(ada, bob)));
        assertEquals(List.of(bob), completeFromApplication(List.of("Bob"), List.of(ada, bob)));
        // Nothing else than the names is stored, so nothing can be lost.
        assertEquals(List.of(Map.of("name", "Ada L.")), completeFromApplication(List.of("Ada L."), List.of(Map.of("name", "Ada"), Map.of("name", "Bob"))));

        // More rows than before with the values that a row had only leave that row in its place.
        assertEquals(List.of(Map.of("name", "Bob", "age", 33), bob), completeFromApplication(List.of("Bob", "Bob"), List.of(ada, bob)));

        // Nothing shows whether the renamed row is Ada, Bob or someone else.
        for (var names : List.of(List.of("Ada L."), List.of("Bob", "Ada L."), List.of("Dana", "Ada L.", "Bob"))) {
            assertThrows(ResponseException.class, () -> completeFromApplication(names, List.of(ada, bob)), names.toString());
        }
    }

    private Object completeFromApplication(List<String> names, List<?> persons) throws Exception {
        var members = ListRowTestSupport.computedMembersList("$.application.persons.filter(person => person.name).map(person => ({memberName: person.name}))");
        members.setDestinationKey("file.persons");
        var completed = complete(members, Map.of(
                "application", Map.of("persons", names.stream().map(name -> Map.of("name", name)).toList()),
                "file", Map.of("persons", persons)));
        return ((Map<?, ?>) completed.getProcessData().get("file")).get("persons");
    }

    @Test
    void computedRowsCanReturnANumericIdOfTheProcessData() throws Exception {
        var ada = Map.<String, Object>of("id", 1, "name", "Ada", "age", 33);
        var bob = Map.<String, Object>of("id", 2, "name", "Bob", "age", 41);
        var cem = Map.<String, Object>of("id", 3, "name", "Cem", "age", 52);
        var renamed = ".map(member => ({id: member.id, values: {memberName: member.name + ' L.'}}))";
        var renamedAda = Map.of("id", 1, "name", "Ada L.", "age", 33);
        var renamedBob = Map.of("id", 2, "name", "Bob L.", "age", 41);

        assertEquals(List.of(renamedAda), completeMembers("$.members.filter(member => member.age < 40)" + renamed, List.of(ada, bob)));
        assertEquals(List.of(renamedAda), completeMembers("$.members.filter(member => member.age < 40)" + renamed, List.of(bob, ada)));
        assertEquals(List.of(renamedAda, renamedBob), completeMembers("$.members.filter(member => member.age < 50)" + renamed, List.of(cem, bob, ada).reversed()));
        assertEquals(List.of(renamedAda, renamedBob), completeMembers("[...$.members].sort((a, b) => a.id - b.id)" + renamed, List.of(bob, ada)));
        // An ID that several rows have shows nothing.
        assertAmbiguousRows("$.members.filter(member => member.age < 40)" + renamed, List.of(ada, Map.of("id", 1, "name", "Bob", "age", 41)));
        // The name does not have to resemble the former one.
        assertEquals(List.of(Map.of("id", 1, "name", "Grace", "age", 33)),
                completeMembers("$.members.filter(member => member.id === 1).map(member => ({id: member.id, values: {memberName: 'Grace'}}))", List.of(ada, bob)));
    }

    @Test
    void numberedRowsOfAnotherListDoNotHideTheIdsOfTheProcessData() throws Exception {
        var ada = Map.<String, Object>of("id", 1, "name", "Ada", "age", 33, "pets", List.of(Map.of("id", 1, "name", "Mia", "chip", 1), Map.of("id", 2, "name", "Rex", "chip", 2)));
        var bob = Map.<String, Object>of("id", 2, "name", "Bob", "age", 41, "pets", List.of());
        var asBob = "$.members.filter(member => member.id === 1).map(member => ({id: member.id, values: {memberName: 'Bob', petsList: ";

        // Only the rows of the nested list are numbered, however the code of the function writes them.
        for (var pets : List.of(
                "member.pets.map((pet, index) => ({id: index + 1, values: {petName: pet.name}}))",
                "member.pets.map((pet, index) => ({'id': index + 1, petName: pet.name + ''}))",
                "[...member.pets.map((pet, index) => ({petName: ['(', pet.name].at(1), id: index + 1}))]",
                "member.pets.map((pet, index) => ({petName: `${pet.name}`, note: `${pet.name}'s {`, id: index + 1}))",
                "member.pets.map((pet, index) => ({petName: pet.name.replace(/'/g, ''), note: pet.name.split(/[({]/)[0], id: index + 1}))")) {
            assertEquals(List.of(Map.of("id", 1, "name", "Bob", "age", 33, "pets", ada.get("pets"))), completeMembersWithPets(asBob + pets + "}}))", List.of(ada, bob)), pets);
        }
        assertEquals(List.of(Map.of("id", 1, "name", "Bob", "age", 33, "pets", ada.get("pets"))), completeMembersWithPets(
                "const toPet = (pet, index) => ({id: index + 1, petName: pet.name}); " + asBob + "member.pets.map(toPet)}}))", List.of(ada, bob)));

        // Only the rows of the outer list are numbered.
        var rexAsMia = List.of(Map.of("id", 1, "name", "Mia", "chip", 1));
        assertEquals(List.of(Map.of("id", 1, "name", "Ada", "age", 33, "pets", rexAsMia)), completeMembersWithPets(
                "$.members.filter(member => member.id === 1).map((member, index) => ({id: index + 1, values: {memberName: member.name, "
                        + "petsList: member.pets.slice(0, 1).map(pet => ({id: pet.id, values: {petName: 'Mia'}}))}}))", List.of(ada, bob)));
        assertEquals(List.of(Map.of("id", 2, "name", "Bob", "age", 41, "pets", List.of(Map.of("id", 1, "name", "Rex", "chip", 7)))), completeMembersWithPets(
                "$.members.filter(member => member.id === 2).map((member, index) => ({id: index + 1, values: {memberName: member.name, "
                        + "petsList: member.pets.slice(0, 1).map(pet => ({id: pet.id, values: {petName: 'Rex'}}))}}))",
                List.of(ada, Map.of("id", 2, "name", "Bob", "age", 41, "pets", List.of(Map.of("id", 1, "name", "Kim", "chip", 7), Map.of("id", 2, "name", "Rex", "chip", 8))))));

        // Nothing shows which list has the numbers, and the ID contradicts the name.
        for (var pets : List.of(
                "member.pets.map((pet, index) => ({id: index + 1, values: toValues(pet)}))",
                "member.pets.map((pet, index) => Object.assign(toValues(pet), {id: index + 1}))",
                "member.pets.map((pet, index) => ({...pet, id: index + 1})).map(pet => ({id: pet.id, petName: pet.name}))",
                "member.pets.map((pet, index) => { const row = {id: index + 1}; row.petName = pet.name; return row; })")) {
            var code = "const toValues = pet => ({petName: pet.name}); " + asBob + pets + "}}))";
            assertAmbiguousPets(code, List.of(ada, bob));
            assertAmbiguousPets(code.replace("{id: member.id, values: {memberName: 'Bob'", "{id, values: {memberName: 'Bob'")
                    .replace("map(member => (", "map(({id, ...member}) => ("), List.of(ada, bob));
        }
    }

    @Test
    void sortedRowsOfOtherDataAreNotMatchedByPositionIfTheirIdsShowOtherRows() throws Exception {
        var cem = Map.<String, Object>of("id", 3, "name", "Cem", "age", 52, "pets", List.of(Map.of("id", 1, "name", "Mia", "chip", 1)));
        var ada = Map.<String, Object>of("id", 1, "name", "Ada", "age", 33, "pets", List.of());
        var bob = Map.<String, Object>of("id", 2, "name", "Bob", "age", 41, "pets", List.of());
        var code = "const toValues = pet => ({petName: pet.name}); [...$.application.persons].sort((a, b) => a.id - b.id)"
                + ".map(member => ({id: member.id, values: {memberName: member.name + ' L.', petsList: member.pets.map((pet, index) => PET)}}))";
        var persons = List.of(cem, bob, ada);

        assertEquals(List.of(33, 41, 52), agesOf(completeMembersWithPets(code.replace("PET", "({id: index + 1, petName: pet.name})"), persons)));
        assertAmbiguousPets(code.replace("PET", "({id: index + 1, values: toValues(pet)})"), persons);
    }

    private static List<?> agesOf(Object members) {
        return ((List<?>) members).stream().map(member -> ((Map<?, ?>) member).get("age")).toList();
    }

    @Test
    void computedRowsThatWereNumberedBeforeKeepTheRowsThatTheyShow() throws Exception {
        var ada = Map.<String, Object>of("id", 1, "name", "Ada", "age", 33, "pets", List.of());
        var bob = Map.<String, Object>of("id", 2, "name", "Bob", "age", 41, "pets", List.of(Map.of("id", 1, "name", "Rex", "chip", 2)));
        var numbered = "$.members.filter(member => member.age > 40).map((member, index) => ({...member, id: index + 1})).map(member => ({id: member.id, values: {memberName: member.name";

        assertEquals(List.of(bob), completeMembers(numbered + "}}))", List.of(ada, bob)));
        // With a nested list, the numbers can be its own, and the ID of the member can be the one of the process data.
        for (var pets : List.of("({id: pet.id, petName: pet.name})", "({petName: pet.name})", "{ const values = {petName: pet.name}; return {id: index + 1, values}; }")) {
            assertAmbiguousPets(numbered + ", petsList: member.pets.map((pet, index) => " + pets + ")}}))", List.of(ada, bob));
        }
    }

    private Object completeMembersWithPets(String code, List<?> members) throws Exception {
        var list = ListRowTestSupport.membersListWithPets();
        list.setDisabled(true);
        list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
        return complete(list, Map.of("members", members, "application", Map.of("persons", members))).getProcessData().get("members");
    }

    private void assertAmbiguousPets(String code, List<?> members) {
        assertAmbiguous(assertThrows(ResponseException.class, () -> completeMembersWithPets(code, members), code));
    }

    @Test
    void computedRowsKeepTheirOtherDataIfTheirDataKeyIsSetAtRuntime() throws Exception {
        var ada = Map.<String, Object>of("name", "Ada", "age", 33);
        var bob = Map.<String, Object>of("name", "Bob", "age", 41);
        var members = Map.<String, Object>of("members", List.of(ada, bob));
        var copy = Map.<String, Object>of("members", List.of(ada, bob), "staging", List.of(Map.of("name", "Bob"), Map.of("name", "Ada"), Map.of("name", "Cem")));
        for (var processData : List.of(members, copy)) {
            for (var hasOwnKey : List.of(true, false)) {
                assertEquals(List.of(ada, bob), completeRedirected("$.members.map(member => ({memberName: member.name}))", hasOwnKey, processData));
                assertEquals(List.of(Map.of("name", "ADA", "age", 33), Map.of("name", "BOB", "age", 41)),
                        completeRedirected("$.members.map(member => ({memberName: member.name.toUpperCase()}))", hasOwnKey, processData));
                // Only a list with its own data key decides which records there are.
                assertEquals(hasOwnKey ? List.of(bob) : List.of(ada, bob),
                        completeRedirected("$.members.filter(member => member.age > 40).map(member => ({memberName: member.name}))", hasOwnKey, processData));
                assertThrows(ResponseException.class, () -> completeRedirected("[...$.members].reverse().map(member => ({memberName: member.name + '!'}))", hasOwnKey, processData));
            }
        }
    }

    @Test
    void nestedComputedRowsKeepTheirOtherDataIfADataKeyIsSetAtRuntime() throws Exception {
        var members = List.of(Map.of("name", "Ada", "age", 33, "pets", List.of(Map.of("name", "Mia", "chip", 1), Map.of("name", "Rex", "chip", 2))));
        for (var replacement : List.of(".replace('staging', 'members')", ".replace('\"tiere\"', '\"pets\"')", ".replace('staging', 'members').replace('\"tiere\"', '\"pets\"')")) {
            var list = ListRowTestSupport.membersListWithPets();
            list.setDisabled(true);
            list.setDestinationKey(replacement.contains("staging") ? "staging" : "members");
            ((ReplicatingContainerLayoutElement) list.getChildren().getLast()).setDestinationKey(replacement.contains("tiere") ? "tiere" : "pets");
            list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                    "$.members.map(member => ({memberName: member.name, petsList: member.pets.slice(1).map(pet => ({petName: pet.name}))}))")));
            assertEquals(List.of(Map.of("name", "Ada", "age", 33, "pets", List.of(Map.of("name", "Rex", "chip", 2)))),
                    complete(redirected(list, replacement), Map.of("members", members)).getProcessData().get("members"), replacement);
        }
    }

    @Test
    void rowsWithTheSameNameKeepTheirNestedRowsIfTheirDataKeyIsSetAtRuntime() throws Exception {
        var mia = List.of(Map.of("name", "Mia", "chip", 1));
        var tom = List.of(Map.of("name", "Tom", "chip", 2));
        var members = List.of(Map.of("name", "Ada", "age", 33, "pets", mia), Map.of("name", "Ada", "age", 41, "pets", tom));
        var list = ListRowTestSupport.membersListWithPets();
        list.setDisabled(true);
        list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "[...$.members].reverse().map(member => ({memberName: member.name, petsList: member.pets.map(pet => ({petName: pet.name}))}))")));

        assertEquals(members.reversed(), complete(list, Map.of("members", members)).getProcessData().get("members"));
        ((ReplicatingContainerLayoutElement) list.getChildren().getLast()).setDestinationKey("tiere");
        assertEquals(members.reversed(), complete(redirected(list, ".replace('\"tiere\"', '\"pets\"')"), Map.of("members", members)).getProcessData().get("members"));
    }

    @Test
    void rowsWhoseDataKeyIsSetAtRuntimeBelongToTheRowsThatTheyShow() throws Exception {
        var ada = Map.<String, Object>of("name", "Ada", "age", 33);
        var bob = Map.<String, Object>of("name", "Bob", "age", 41);
        var list = ListRowTestSupport.membersList();
        list.setDestinationKey("staging");
        var form = redirected(list, ".replace('staging', 'members')");
        var bobAndAda = List.of(Map.of("name", "Bob"), Map.of("name", "Ada"));

        assertEquals(List.of(bob, ada), complete(form, Map.of("members", List.of(ada, bob), "staging", bobAndAda)).getProcessData().get("members"));
        assertEquals(List.of(Map.of("name", "Ada L.", "age", 33), bob),
                complete(form, Map.of("members", List.of(ada, bob), "staging", List.of(Map.of("name", "Ada L."), Map.of("name", "Bob")))).getProcessData().get("members"));
        // Someone removed Bob and added Dana.
        var context = staffContext(configuration(List.of(form), null), Map.of("members", List.of(ada, bob), "staging", bobAndAda));
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1, -1), "memberName", "Dana"));
        assertEquals(List.of(ada, Map.of("name", "Dana")), node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members"));

        // The form does not show the rows that it would remove.
        for (var source : List.of("other", "staging")) {
            var hidden = staffContext(configuration(List.of(form), null), Map.of("members", List.of(ada, bob), source, List.of(Map.of("name", "Ada"))));
            var error = rejectedStates(hidden, node.getStaffTaskView(hidden).data()).get("membersList").getError();
            assertTrue(error.startsWith("Die Datensätze dieser Liste"), error);
        }
        // Nothing else than the names is stored, so nothing can be lost.
        assertEquals(List.of(Map.of("name", "Cem")),
                complete(form, Map.of("members", List.of(Map.of("name", "Ada"), Map.of("name", "Bob")), "staging", List.of(Map.of("name", "Cem")))).getProcessData().get("members"));
        assertEquals(bobAndAda, complete(form, Map.of("staging", bobAndAda)).getProcessData().get("members"));
    }

    @Test
    void rowsOfAnotherArrayThatIsOnlyAddressedAtRuntimeAreNotRemoved() throws Exception {
        var ada = Map.<String, Object>of("name", "Ada", "age", 33);
        var chair = Map.<String, Object>of("role", "Vorsitz", "level", 1);
        var clerk = Map.<String, Object>of("role", "Kasse", "level", 2);
        var form = redirected(namesAndRolesList(), ".replace('staging', 'profiles')");
        var staging = List.of(Map.of("role", "Vorsitz"));

        assertEquals(List.of(chair), complete(form, Map.of("members", List.of(ada), "staging", staging, "profiles", List.of(chair))).getProcessData().get("profiles"));
        // The form does not show the second row, or it shows the values of another one.
        for (var profiles : List.of(List.of(chair, clerk), List.of(chair, Map.of("role", "Kasse")), List.of(clerk, chair))) {
            assertAmbiguous(assertThrows(ResponseException.class,
                    () -> complete(form, Map.of("members", List.of(ada), "staging", staging, "profiles", profiles)), profiles.toString()));
        }

        // The rows belong together by their position unless their IDs show something else.
        var twoRoles = List.of(Map.of("id", "x", "role", "Leitung"), Map.of("id", "y", "role", "Archiv"));
        var members = List.of(ada, Map.of("name", "Bob", "age", 41));
        var x = Map.<String, Object>of("id", "x", "role", "Vorsitz", "level", 1);
        var y = Map.<String, Object>of("id", "y", "role", "Kasse", "level", 2);
        assertEquals(List.of(with(x, "role", "Leitung"), with(y, "role", "Archiv")),
                complete(form, Map.of("members", members, "staging", twoRoles, "profiles", List.of(x, y))).getProcessData().get("profiles"));
        assertAmbiguous(assertThrows(ResponseException.class, () -> complete(form, Map.of("members", members, "staging", twoRoles, "profiles", List.of(y, x)))));

        // Another list shows all rows of the array and decides about them.
        var levels = ListRowTestSupport.rolesList();
        levels.setDestinationKey("profiles");
        var allLists = new GroupLayoutElement();
        allLists.setId("allLists");
        allLists.setChildren(List.of(levels, form));
        assertEquals(List.of(chair, clerk), complete(allLists, Map.of("members", List.of(ada), "staging", staging, "profiles", List.of(chair, clerk))).getProcessData().get("profiles"));
    }

    @Test
    void nestedRowsWithADataKeyPerRowBelongToTheRowsThatTheyShow() throws Exception {
        var mia = List.of(Map.of("name", "Mia", "chip", 1));
        var tom = List.of(Map.of("name", "Tom", "chip", 2));
        var ada = Map.<String, Object>of("name", "Ada", "age", 33, "pets", mia);
        var otherAda = Map.<String, Object>of("name", "Ada", "age", 41, "pets", tom);
        // The rows can also have the data key of the definition, with other pets.
        var withStaging = List.of(with(ada, "stagingPets", List.of(Map.of("name", "Tom"))), with(otherAda, "stagingPets", List.of(Map.of("name", "Mia"))));
        for (var members : List.of(List.of(ada, otherAda), withStaging)) {
            for (var id : List.of("", "id: 'row' + member.age, ")) {
                for (var reverse : List.of("[...$.members].reverse()", "[1, 0].map(index => $.members[index])")) {
                    var list = ListRowTestSupport.membersListWithPets();
                    list.setDisabled(true);
                    list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(reverse
                            + ".map(member => ({" + id + "values: {memberName: member.name, petsList: member.pets.map(pet => ({petName: pet.name}))}}))")));
                    var pets = (ReplicatingContainerLayoutElement) list.getChildren().getLast();
                    pets.setDestinationKey("stagingPets");
                    list.setChildren(List.of(list.getChildren().getFirst(), redirected(pets, ".replace('stagingPets', 'pets')")));

                    assertEquals(members.reversed(), complete(list, Map.of("members", members)).getProcessData().get("members"), id + reverse);
                }
            }
        }
    }

    @Test
    void nestedRowsWithDifferentDataKeysAreComparedWithTheKeyOfTheirRow() throws Exception {
        var mia = List.of(Map.of("name", "Mia", "chip", 1));
        var tom = List.of(Map.of("name", "Tom", "chip", 2));
        var otherMia = List.of(Map.of("name", "Mia", "chip", 3));
        var otherTom = List.of(Map.of("name", "Tom", "chip", 4));
        // Both show Tom, but in different arrays.
        var members = List.of(Map.of("name", "Ada", "age", 33, "pets", mia, "tiere", tom), Map.of("name", "Ada", "age", 41, "pets", otherTom, "tiere", otherMia));
        var list = ListRowTestSupport.membersListWithPets();
        list.setDisabled(true);
        list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("""
                [...$.members].reverse()
                    .map((member, index) => ({member, key: index === 0 ? 'pets' : 'tiere'}))
                    .map(({member, key}) => ({memberName: member.name, petsKey: key, petsList: member[key].map(pet => ({petName: pet.name}))}))""")));
        // Nothing stores this field.
        var petsKey = new TextInputElement();
        petsKey.setId("petsKey");
        var group = redirected((ReplicatingContainerLayoutElement) list.getChildren().getLast(), ".replace('\"pets\"', JSON.stringify(ctx.effectiveValues.petsKey))");
        list.setChildren(List.of(list.getChildren().getFirst(), petsKey, group));

        assertEquals(members.reversed(), complete(list, Map.of("members", members)).getProcessData().get("members"));
    }

    private static Map<String, Object> with(Map<String, Object> values, String key, Object value) {
        var changed = new HashMap<>(values);
        changed.put(key, value);
        return changed;
    }

    @Test
    void rowsWhoseDataKeyIsSetAtRuntimeBelongToTheStoredIdOfAnyKind() throws Exception {
        for (var ids : List.of(List.of("a", "b"), List.of(UUID.randomUUID().toString(), UUID.randomUUID().toString()))) {
            var ada = Map.<String, Object>of("id", ids.getFirst(), "name", "Ada", "age", 33);
            var bob = Map.<String, Object>of("id", ids.getLast(), "name", "Bob", "age", 41);
            var list = ListRowTestSupport.membersList();
            list.setDestinationKey("staging");
            var staging = List.of(Map.of("id", ids.getLast(), "name", "Bob B."), Map.of("id", ids.getFirst(), "name", "Ada L."));

            assertEquals(List.of(Map.of("id", ids.getLast(), "name", "Bob B.", "age", 41), Map.of("id", ids.getFirst(), "name", "Ada L.", "age", 33)),
                    complete(redirected(list, ".replace('staging', 'members')"), Map.of("members", List.of(ada, bob), "staging", staging)).getProcessData().get("members"));
        }
    }

    @Test
    void rowsWithAValueOfAnotherRowStayInTheirPlaceIfThatRowIsThereAsWell() throws Exception {
        var members = List.of(Map.of("name", "Ada", "age", 33), Map.of("name", "Bob", "age", 41));
        var processData = Map.<String, Object>of("members", members, "staging", List.of(Map.of("role", "Kasse"), Map.of("role", "Kasse")),
                "profiles", List.of(Map.of("role", "Mitglied", "level", 1), Map.of("role", "Kasse", "level", 2)));

        assertEquals(List.of(Map.of("role", "Kasse", "level", 1), Map.of("role", "Kasse", "level", 2)),
                complete(redirected(namesAndRolesList(), ".replace('staging', 'profiles')"), processData).getProcessData().get("profiles"));
    }

    @Test
    void rowsStayIfAnotherListDecidesAboutAShorterArray() throws Exception {
        var members = List.of(Map.<String, Object>of("name", "Ada", "age", 33), Map.<String, Object>of("name", "Bob", "age", 41), Map.<String, Object>of("name", "Cem", "age", 52));
        var profiles = List.of(Map.<String, Object>of("role", "Vorsitz", "level", 1), Map.<String, Object>of("role", "Kasse", "level", 2));
        var levels = ListRowTestSupport.rolesList();
        levels.setDestinationKey("profiles");
        ((TextInputElement) levels.getChildren().getFirst()).setDestinationKey("comment");
        var names = namesAndRolesList();
        ((TextInputElement) names.getChildren().getLast()).setId("nameRole");
        ((TextInputElement) names.getChildren().getLast()).setDestinationKey("profiles[*].role");
        var form = new GroupLayoutElement();
        form.setId("allLists");
        form.setChildren(List.of(levels, names));

        for (var count : List.of(0, 1, 2)) {
            assertEquals(members, complete(form, Map.of("members", members, "profiles", profiles.subList(0, count))).getProcessData().get("members"), count.toString());
        }
        assertEquals(members, complete(form, Map.of("members", members)).getProcessData().get("members"));

        // Someone removes the first row in both lists.
        var context = staffContext(configuration(List.of(form), null), Map.of("members", members, "profiles", profiles));
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("rolesList", ListRowTestSupport.arrange(inputs, "rolesList", List.of(1), "memberRole", ""));
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1, 2), "memberName", ""));
        var processData = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData();
        assertEquals(members.subList(1, 3), processData.get("members"));
        assertEquals("Kasse", ((Map<?, ?>) ((List<?>) processData.get("profiles")).getFirst()).get("role"));
        // A row that is only added in the shorter list would belong to Cem.
        inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("rolesList", ListRowTestSupport.arrange(inputs, "rolesList", List.of(0, 1, -1), "memberRole", "neu"));
        assertTrue(rejectedStates(context, inputs).get("membersList").getError().startsWith("Diese Liste und "));

        // A computed list follows in the same way.
        names.setDisabled(true);
        names.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "$.members.map((member, index) => ({memberName: member.name, nameRole: index < $.profiles.length ? $.profiles[index].role : null}))")));
        assertEquals(members, complete(form, Map.of("members", members, "profiles", profiles)).getProcessData().get("members"));
    }

    @Test
    void rowsStayIfSeveralListsShareArraysOfDifferentLengths() throws Exception {
        var processData = Map.<String, Object>of("members", List.of(Map.of("name", "Ada", "age", 33)),
                "profiles", List.of(Map.of("role", "Vorsitz", "level", 1), Map.of("role", "Kasse", "level", 2)));
        var form = new GroupLayoutElement();
        form.setId("allLists");
        form.setChildren(List.of(listOf("streets", "addresses[*].street"), listOf("streetsAndRoles", "addresses[*].street", "profiles[*].role"),
                listOf("namesAndRoles", "members[*].name", "profiles[*].role")));

        assertEquals(processData, complete(form, processData).getProcessData());
    }

    @Test
    void rowsThatSomeoneAddsToBothListsBelongTogetherIfOneArrayIsLonger() throws Exception {
        var ada = Map.<String, Object>of("name", "Ada", "age", 33);
        var bob = Map.<String, Object>of("name", "Bob", "age", 41);
        var street = Map.<String, Object>of("street", "Weg 1", "zip", 1);
        var form = new GroupLayoutElement();
        form.setId("allLists");
        form.setChildren(List.of(listOf("streets", "addresses[*].street"), listOf("people", "members[*].name", "addresses[*].street")));
        var context = staffContext(configuration(List.of(form), null), Map.of("members", List.of(ada, bob), "addresses", List.of(street)));

        for (var positions : List.of(List.of(0, 1, -1), List.of(0, -1, 1))) {
            var inputs = node.getStaffTaskView(context).data();
            inputs.putLiteral("streets", ListRowTestSupport.arrange(inputs, "streets", List.of(0, -1), "streets-street", "Weg 2"));
            // The street is only entered in the first list.
            inputs.putLiteral("people", ListRowTestSupport.arrange(inputs, "people", positions, "people-name", "Cem"));
            var processData = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData();
            assertEquals(List.of(ada, Map.of("name", "Cem"), bob), processData.get("members"), positions.toString());
            assertEquals(List.of(street, Map.of("street", "Weg 2")), processData.get("addresses"), positions.toString());
        }

        // Someone also moved Bob in one of the lists.
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("people", ListRowTestSupport.arrange(inputs, "people", List.of(1, 0), "people-name", ""));
        assertNotNull(rejectedStates(context, inputs).get("people").getError());
    }

    /** A list without own data key, with a text field for each of these data keys. */
    private static ReplicatingContainerLayoutElement listOf(String id, String... destinationKeys) {
        var list = new ReplicatingContainerLayoutElement();
        list.setId(id);
        list.setChildren(Arrays.stream(destinationKeys).<BaseFormElement>map(key -> {
            var field = new TextInputElement();
            field.setId(id + "-" + key.substring(key.lastIndexOf('.') + 1));
            field.setDestinationKey(key);
            return field;
        }).toList());
        return list;
    }

    @Test
    void computedRowsDoNotRemoveRowsOfAnArrayThatTheComputationDoesNotRead() throws Exception {
        var list = namesAndRolesList();
        list.setDisabled(true);
        list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "$.members.map((member, index) => ({memberName: member.name, memberRole: $.staging[index].role}))")));
        var form = redirected(list, ".replace('staging[', 'profiles[')");

        var profiles = List.of(Map.of("role", "Vorsitz", "level", 1), Map.of("role", "Kasse", "level", 2));
        var processData = Map.<String, Object>of("members", List.of(Map.of("name", "Ada", "age", 33)), "staging", List.of(Map.of("role", "Vorsitz")), "profiles", profiles);
        assertEquals(processData, complete(form, processData).getProcessData());
    }

    private static final Map<String, Object> ADA = Map.of("id", "a", "name", "Ada", "age", 33);
    private static final Map<String, Object> BOB = Map.of("id", "b", "name", "Bob", "age", 41);
    private static final Map<String, Object> CEM = Map.of("id", "c", "name", "Cem", "age", 52);
    private static final Map<String, Object> ADA_PROFILE = Map.of("id", "a", "role", "Vorsitz", "level", 1);
    private static final Map<String, Object> BOB_PROFILE = Map.of("id", "b", "role", "Kasse", "level", 2);
    private static final List<Map<String, Object>> STAGING = List.of(Map.of("id", "a", "role", "Vorsitz"), Map.of("id", "b", "role", "Kasse"), Map.of("id", "c", "role", "Archiv"));
    private static final String ROW_WITH_ROLE = "({memberName: member.name, memberRole: ($.staging.find(entry => entry.id === member.id) || {}).role})";

    /** Computes the names and roles of the members. The computation never reads the profiles, which get the roles. */
    private Map<String, Object> completeProfiles(String code, boolean isRedirected, List<?> members, List<?> profiles) throws Exception {
        var list = namesAndRolesList();
        list.setDisabled(true);
        list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
        if (!isRedirected) {
            ((TextInputElement) list.getChildren().getLast()).setDestinationKey("profiles[*].role");
        }
        return complete(isRedirected ? redirected(list, ".replace('staging[', 'profiles[')") : list,
                Map.of("members", members, "staging", STAGING, "profiles", profiles)).getProcessData();
    }

    private void assertAmbiguousProfiles(String code, boolean isRedirected, List<?> members, List<?> profiles) {
        assertAmbiguous(assertThrows(ResponseException.class, () -> completeProfiles(code, isRedirected, members, profiles), code + profiles));
    }

    @Test
    void computedRowsDoNotRemoveItemsOfAnArrayThatTheComputationDoesNotRead() throws Exception {
        for (var isRedirected : List.of(true, false)) {
            // Both arrays have two rows, and the computation leaves Ada out.
            for (var code : List.of("$.members.filter(member => member.age > 40).map(member => " + ROW_WITH_ROLE + ")", "$.members.slice(1).map(member => " + ROW_WITH_ROLE + ")",
                    "$.members.filter(member => member.age > 40).map(member => ({id: member.id, values: " + ROW_WITH_ROLE + "}))")) {
                assertAmbiguousProfiles(code, isRedirected, List.of(ADA, BOB), List.of(ADA_PROFILE, BOB_PROFILE));
            }
            // The profile only has the role.
            assertAmbiguousProfiles("$.members.slice(1).map(member => " + ROW_WITH_ROLE + ")", isRedirected, List.of(ADA, BOB), List.of(Map.of("role", "Vorsitz"), Map.of("role", "Kasse")));

            // Ada has no profile, or the computation returns nothing. The list only writes fields, so the records stay.
            var processData = completeProfiles("$.members.slice(1).map(member => " + ROW_WITH_ROLE + ")", isRedirected, List.of(ADA, BOB), List.of(Map.of(), BOB_PROFILE));
            assertEquals(List.of(ADA, BOB), processData.get("members"));
            assertEquals(List.of(Map.of(), BOB_PROFILE), processData.get("profiles"));
            processData = completeProfiles("$.members.filter(member => member.age > 60)", isRedirected, List.of(ADA, BOB), List.of(ADA_PROFILE, BOB_PROFILE));
            assertEquals(List.of(ADA, BOB), processData.get("members"));
            assertEquals(List.of(ADA_PROFILE, BOB_PROFILE), processData.get("profiles"));
        }
    }

    @Test
    void computedRowsDoNotMixItemsOfAnArrayThatHasAnotherOrder() throws Exception {
        var reversed = "[...$.members].reverse().map(member => " + ROW_WITH_ROLE + ")";
        var reversedWithIds = "[...$.members].reverse().map(member => ({id: member.id, values: " + ROW_WITH_ROLE + "}))";
        for (var isRedirected : List.of(true, false)) {
            for (var code : List.of(reversed, reversedWithIds)) {
                // The items follow the rows that they belong to.
                var processData = completeProfiles(code, isRedirected, List.of(ADA, BOB), List.of(ADA_PROFILE, BOB_PROFILE));
                assertEquals(List.of(BOB, ADA), processData.get("members"));
                assertEquals(List.of(BOB_PROFILE, ADA_PROFILE), processData.get("profiles"));

                // They are in the order of the computed rows already.
                assertAmbiguousProfiles(code, isRedirected, List.of(ADA, BOB), List.of(BOB_PROFILE, ADA_PROFILE));
                // Only the roles show it, because the IDs are of another kind.
                assertAmbiguousProfiles(code, isRedirected, List.of(ADA, BOB), List.of(with(BOB_PROFILE, "id", "y"), with(ADA_PROFILE, "id", "x")));
                assertAmbiguousProfiles(code, isRedirected, List.of(ADA, BOB), List.of(BOB_PROFILE));
            }

            // The computation leaves the rows in their place.
            var unchanged = "$.members.map(member => " + ROW_WITH_ROLE + ")";
            assertEquals(List.of(ADA_PROFILE, BOB_PROFILE), completeProfiles(unchanged, isRedirected, List.of(ADA, BOB), List.of(ADA_PROFILE, BOB_PROFILE)).get("profiles"));
            assertAmbiguousProfiles(unchanged, isRedirected, List.of(ADA, BOB), List.of(BOB_PROFILE, ADA_PROFILE));
            // The only profile belongs to someone else than the first row.
            assertAmbiguousProfiles(unchanged, isRedirected, List.of(ADA, BOB), List.of(BOB_PROFILE));

            // A new row starts without data of another one.
            var inserted = "[{name: 'Dana'}, ...$.members].map(member => " + ROW_WITH_ROLE + ")";
            assertEquals(Arrays.asList(null, "a", "b"), ((List<?>) completeProfiles(inserted, isRedirected, List.of(ADA, BOB), List.of(ADA_PROFILE, BOB_PROFILE)).get("profiles"))
                    .stream().map(profile -> ((Map<?, ?>) profile).get("id")).toList());
            assertAmbiguousProfiles(inserted, isRedirected, List.of(ADA, BOB), List.of(BOB_PROFILE, ADA_PROFILE));
        }

        // Only a dynamic structure connects the profiles with the members, and nothing shows whether they have the same order.
        var otherProfiles = List.of(Map.of("role", "Leitung", "level", 1), Map.of("role", "Technik", "level", 2));
        assertAmbiguousProfiles(reversedWithIds, true, List.of(ADA, BOB), otherProfiles);
        assertEquals(List.of(Map.of("role", "Kasse", "level", 2), Map.of("role", "Vorsitz", "level", 1)),
                completeProfiles(reversedWithIds, false, List.of(ADA, BOB), otherProfiles).get("profiles"));
        assertEquals(List.of(Map.of("role", "Vorsitz", "level", 1), Map.of("role", "Kasse", "level", 2)),
                completeProfiles("$.members.map(member => " + ROW_WITH_ROLE + ")", true, List.of(ADA, BOB), otherProfiles).get("profiles"));
    }

    @Test
    void hiddenDataCountsWhateverIsStoredThere() throws Exception {
        var reversed = "[...$.members].reverse().map(member => ({id: member.id, values: " + ROW_WITH_ROLE + "}))";
        var withoutAda = "$.members.slice(1).map(member => " + ROW_WITH_ROLE + ")";
        var chair = Map.<String, Object>of("role", "Vorsitz");
        var clerk = Map.<String, Object>of("role", "Kasse");
        for (var value : List.of(false, 0, "", " ", List.of())) {
            for (var isRedirected : List.of(true, false)) {
                // The profiles are in the order of the computed rows already.
                assertAmbiguousProfiles(reversed, isRedirected, List.of(ADA, BOB), List.of(with(clerk, "reviewed", value), chair));
                assertAmbiguousProfiles(reversed, isRedirected, List.of(ADA, BOB), List.of(clerk, with(chair, "status", Map.of("reviewed", value))));
                assertEquals(List.of(clerk, with(chair, "reviewed", value)),
                        completeProfiles(reversed, isRedirected, List.of(ADA, BOB), List.of(with(chair, "reviewed", value), clerk)).get("profiles"));
                // The computation leaves Ada out.
                assertAmbiguousProfiles(withoutAda, isRedirected, List.of(ADA, BOB), List.of(Map.of("reviewed", value), clerk));
                // A further one that the computation does not know stays.
                assertEquals(List.of(chair, Map.of("reviewed", value)), completeProfiles("$.members.map(member => " + ROW_WITH_ROLE + ")", isRedirected, List.of(ADA),
                        List.of(chair, Map.of("reviewed", value))).get("profiles"));
            }

            // The editable list does not show the second profile.
            assertAmbiguous(assertThrows(ResponseException.class, () -> complete(redirected(namesAndRolesList(), ".replace('staging', 'profiles')"),
                    Map.of("members", List.of(ADA), "staging", List.of(chair), "profiles", List.of(chair, Map.of("reviewed", value))))));
            // The only array that the list addresses.
            assertAmbiguousRows("$.members.map(member => ({memberName: member.name + '!'})).reverse()", List.of(Map.of("name", "Ada", "reviewed", value), Map.of("name", "Bob")));
        }

        // Fields that nobody has filled in are stored as null and contain nothing.
        var empty = new HashMap<String, Object>(clerk);
        empty.put("reviewed", null);
        assertEquals(List.of(clerk, chair), withoutNulls(completeProfiles(reversed, true, List.of(ADA, BOB), List.of(empty, chair)).get("profiles")));
    }

    @Test
    void fieldsThatAreNotVisibleCountAsHiddenData() throws Exception {
        var level = new NumberInputElement();
        level.setId("memberLevel");
        level.setDestinationKey("staging[*].level");
        level.setVisibility(ElementVisibilityFunctions.of(new NoCodeProcessDataReference("showLevel")));
        var list = listOf("membersList", "members[*].name", "staging[*].role");
        list.setChildren(Stream.concat(list.getChildren().stream(), Stream.of(level)).toList());
        list.setDisabled(true);
        list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("[...$.members].reverse().map(member => ({id: member.id, values: {"
                + "'membersList-name': member.name, 'membersList-role': $.staging.find(entry => entry.id === member.id).role, memberLevel: $.staging.find(entry => entry.id === member.id).level}}))")));
        var form = redirected(list, ".replaceAll('staging[', 'profiles[')");
        // The profiles are in the order of the computed rows already.
        var profiles = List.of(Map.of("role", "Kasse", "level", 2), Map.of("role", "Vorsitz", "level", 1));

        assertAmbiguous(assertThrows(ResponseException.class, () -> complete(form, Map.of("showLevel", false, "members", List.of(ADA, BOB), "staging", STAGING, "profiles", profiles))));
    }

    @Test
    void everyMovedItemOfAnUnreadArrayMustShowToWhichRowItBelongs() throws Exception {
        var members = List.of(ADA, BOB, CEM);
        // The computation returns the members in this order, with these roles.
        var code = "[2, 0, 1].map(index => $.members[index])"
                + ".map(member => ({id: member.id, values: {memberName: member.name, memberRole: $.staging.find(entry => entry.id === member.id).role}}))";
        var staging = List.of(Map.of("id", "a", "role", "Archiv"), Map.of("id", "b", "role", "Leitung"), Map.of("id", "c", "role", "Leitung"));
        var list = namesAndRolesList();
        list.setDisabled(true);
        list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
        var form = redirected(list, ".replace('staging[', 'profiles[')");

        // Only one role is the same, or two profiles have the same role.
        for (var roles : List.of(List.of("Technik", "Leitung", "Presse"), List.of("Technik", "Leitung", "Leitung"), List.of("Archiv", "Leitung", "Leitung"), List.of("Archiv", "Leitung", "Presse"))) {
            var profiles = List.of(Map.of("id", "p-c", "role", roles.get(0)), Map.of("id", "p-b", "role", roles.get(1)), Map.of("id", "p-a", "role", roles.get(2)));
            assertAmbiguous(assertThrows(ResponseException.class, () -> complete(form, Map.of("members", members, "staging", staging, "profiles", profiles)), roles.toString()));
        }

        // Every profile has the role of its member, or the ID.
        var differentRoles = List.of(staging.getFirst(), staging.get(1), Map.of("id", "c", "role", "Presse"));
        var archive = Map.of("id", "p-a", "role", "Archiv");
        var head = Map.of("id", "p-b", "role", "Leitung");
        var press = Map.of("id", "p-c", "role", "Presse");
        assertEquals(List.of(press, archive, head), complete(form, Map.of("members", members, "staging", differentRoles, "profiles", List.of(archive, head, press))).getProcessData().get("profiles"));
        assertEquals(List.of(Map.of("id", "c", "role", "Leitung"), Map.of("id", "a", "role", "Archiv"), Map.of("id", "b", "role", "Leitung")), complete(form, Map.of("members", members, "staging", staging,
                "profiles", List.of(Map.of("id", "a", "role", "Leitung"), Map.of("id", "b", "role", "Leitung"), Map.of("id", "c", "role", "Technik")))).getProcessData().get("profiles"));
        // Which of two equal profiles belongs to whom makes no difference.
        assertEquals(List.of(Map.of("role", "Leitung", "level", 1), archive, Map.of("role", "Leitung", "level", 1)), complete(form, Map.of("members", members, "staging", staging,
                "profiles", List.of(archive, Map.of("role", "Leitung", "level", 1), Map.of("role", "Leitung", "level", 1)))).getProcessData().get("profiles"));
        // The only profile that has no role belongs to the only member without one.
        var withoutRole = List.of(staging.getFirst(), staging.get(1), Map.of("id", "c"));
        assertEquals(List.of(Map.of("id", "p-c"), archive, head), withoutNulls(complete(form, Map.of("members", members, "staging", withoutRole,
                "profiles", List.of(archive, head, Map.of("id", "p-c")))).getProcessData().get("profiles")));
    }

    @Test
    void computedValuesThatAnotherRowHadBeforeStayInTheirPlace() throws Exception {
        // Both roles have changed. The definition connects the rows of both arrays.
        var profiles = List.of(Map.of("role", "Kasse", "level", 1), Map.of("role", "Vorsitz", "level", 2));
        assertEquals(List.of(Map.of("role", "Vorsitz", "level", 1), Map.of("role", "Kasse", "level", 2)),
                completeProfiles("$.members.map(member => " + ROW_WITH_ROLE + ")", false, List.of(ADA, BOB), profiles).get("profiles"));
    }

    @Test
    void computedRowsDoNotRemoveItemsOfAnArrayInWhichTheComputationOnlyLooksUpRows() throws Exception {
        for (var role : List.of("$.profiles[index].role", "$.profiles.find(profile => profile.id === member.id).role")) {
            var code = "$.members.map((member, index) => ({memberName: member.name, memberRole: " + role + "}))";
            for (var profiles : List.of(List.of(ADA_PROFILE), List.of(ADA_PROFILE, BOB_PROFILE))) {
                assertEquals(profiles, completeProfiles(code, false, List.of(ADA), profiles).get("profiles"), role);
            }
        }
        // A computation can read both arrays by their position, although their IDs differ.
        var byPosition = "$.members.map((member, index) => ({id: member.id, values: {memberName: member.name, memberRole: $.profiles[index].role + '!'}}))";
        assertEquals(List.of(with(BOB_PROFILE, "role", "Kasse!"), with(ADA_PROFILE, "role", "Vorsitz!")),
                completeProfiles(byPosition, false, List.of(ADA, BOB), List.of(BOB_PROFILE, ADA_PROFILE)).get("profiles"));
        assertEquals(List.of(with(BOB_PROFILE, "role", "Kasse!"), ADA_PROFILE),
                completeProfiles(byPosition.replace("$.members.map", "$.members.slice(0, 1).map"), false, List.of(ADA, BOB), List.of(BOB_PROFILE, ADA_PROFILE)).get("profiles"));
    }

    @Test
    void rowsThatComeFromAnotherArrayDoNotRemoveItemsOfTheArrayThatOnlyADynamicStructureAddresses() throws Exception {
        var roles = ListRowTestSupport.rolesList();
        roles.setId("membersList");
        roles.setDestinationKey("staging");
        roles.setDisabled(true);
        roles.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("$.staging.map(entry => ({memberRole: entry.role}))")));
        var form = redirected(roles, ".replace('staging', 'profiles')");
        var staging = List.of(Map.of("role", "Kasse"));

        assertEquals(List.of(BOB_PROFILE), complete(form, Map.of("staging", staging, "profiles", List.of(BOB_PROFILE))).getProcessData().get("profiles"));
        assertAmbiguous(assertThrows(ResponseException.class, () -> complete(form, Map.of("staging", staging, "profiles", List.of(ADA_PROFILE, BOB_PROFILE)))));
        // Nothing else than the roles is stored, so nothing can be lost.
        assertEquals(staging, complete(form, Map.of("staging", staging, "profiles", List.of(Map.of("role", "Vorsitz"), Map.of("role", "Kasse")))).getProcessData().get("profiles"));
    }

    @Test
    void nestedComputedRowsDoNotRemoveOrMixItemsOfAnArrayThatTheComputationDoesNotRead() throws Exception {
        var name = new TextInputElement();
        name.setId("memberName");
        name.setDestinationKey("teams[*].members[*].name");
        var role = new TextInputElement();
        role.setId("memberRole");
        role.setDestinationKey("teams[*].staging[*].role");
        var members = new ReplicatingContainerLayoutElement();
        members.setId("teamMembers");
        members.setChildren(List.of(name, role));
        var teams = new ReplicatingContainerLayoutElement();
        teams.setId("membersList");
        teams.setDisabled(true);
        teams.setChildren(List.of(members));

        for (var change : List.of(".filter(member => member.age > 40)", ".slice().reverse()", "")) {
            teams.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("$.teams.map(team => ({teamMembers: team.members" + change
                    + ".map(member => ({memberName: member.name, memberRole: team.staging.find(entry => entry.id === member.id).role}))}))")));
            var form = redirected(teams, ".replace('staging[', 'profiles[')");
            var expected = change.isEmpty() ? List.of(ADA_PROFILE, BOB_PROFILE) : List.of(BOB_PROFILE, ADA_PROFILE);
            var aligned = Map.<String, Object>of("members", List.of(ADA, BOB), "staging", STAGING, "profiles", List.of(ADA_PROFILE, BOB_PROFILE));
            var other = with(aligned, "profiles", List.of(BOB_PROFILE, ADA_PROFILE));
            if (change.contains("filter")) {
                assertThrows(ResponseException.class, () -> complete(form, Map.of("teams", List.of(aligned))));
            } else {
                var stored = (List<?>) complete(form, Map.of("teams", List.of(aligned))).getProcessData().get("teams");
                assertEquals(expected, ((Map<?, ?>) stored.getFirst()).get("profiles"), change);
            }
            var error = assertThrows(ResponseException.class, () -> complete(form, Map.of("teams", List.of(other))), change);
            var teamStates = assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates().get("membersList").getSubStates();
            assertTrue(teamStates.getFirst().getStates().get("teamMembers").getError().startsWith("Die Datensätze dieser Liste"));
        }
    }

    @Test
    void aListForTwoArraysIsRejectedIfOtherListsGiveThemDifferentOrders() throws Exception {
        for (var kind : List.of("editable", "disabled", "computed")) {
            var labels = listOf("labelsList", "members[*].label", "profiles[*].role");
            labels.getChildren().getFirst().setId("memberLabel");
            labels.getChildren().getLast().setId("memberRole");
            labels.setDisabled(!"editable".equals(kind));
            if ("computed".equals(kind)) {
                labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                        "$.members.map(member => ({memberRole: $.staging.find(entry => entry.id === member.id).role}))")));
            }
            var levels = listOf("levelsList", "profiles[*].level", "profiles[*].note");
            levels.getChildren().getFirst().setId("memberLevel");
            levels.getChildren().getLast().setId("memberNote");
            var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), levels, labels), null),
                    Map.of("members", List.of(ADA, BOB), "staging", STAGING, "profiles", List.of(with(ADA_PROFILE, "level", "1"), with(BOB_PROFILE, "level", "2"))));
            for (var order : List.of(List.of(0, 1), List.of(1, 0), List.of(1))) {
                // Someone moves or removes the rows of the first list only.
                var inputs = node.getStaffTaskView(context).data();
                inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", order, "memberName", ""));
                if (!order.equals(List.of(0, 1))) {
                    assertNotNull(rejectedStates(context, inputs).get("labelsList").getError(), kind + order);
                    // Then the second one is changed in the same way, and an editable third one as well.
                    inputs.putLiteral("levelsList", ListRowTestSupport.arrange(inputs, "levelsList", order, "memberLevel", ""));
                    if ("editable".equals(kind)) {
                        inputs.putLiteral("labelsList", ListRowTestSupport.arrange(inputs, "labelsList", order, "memberLabel", ""));
                    }
                }
                var processData = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData();
                assertEquals(order.stream().map(List.of("a Ada", "b Bob")::get).toList(), describe(processData.get("members"), "id", "name"), kind + order);
                assertEquals(order.stream().map(List.of("a Vorsitz 1", "b Kasse 2")::get).toList(), describe(processData.get("profiles"), "id", "role", "level"), kind + order);
            }
        }
    }

    @Test
    void aListForTwoArraysDoesNotRecreateAnItemThatAnotherListRemoved() throws Exception {
        for (var kind : List.of("editable", "disabled", "computed")) {
            var labels = listOf("labelsList", "members[*].label", "profiles[*].role", "rooms[*].place");
            labels.setDisabled(!"editable".equals(kind));
            if ("computed".equals(kind)) {
                labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                        "$.members.map(member => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': ($.staging.find(entry => entry.id === member.id) || {}).role || null}))")));
            }
            var notes = listOf("notesList", "profiles[*].note");
            notes.setLabel("Notizen");
            var lists = List.of(ListRowTestSupport.membersList(), notes, labels);
            var context = staffContext(configuration(lists, null), Map.of("members", List.of(ADA, BOB), "staging", STAGING, "profiles", List.of(ADA_PROFILE, BOB_PROFILE)));
            var inputs = node.getStaffTaskView(context).data();
            inputs.putLiteral("notesList", ListRowTestSupport.arrange(inputs, "notesList", List.of(0), "", ""));

            var states = rejectedStates(context, inputs);
            assertTrue(states.get("labelsList").getError().startsWith("editable".equals(kind) ? "Diese Liste und die Liste „Notizen“" : "Die Datensätze dieser Liste"), kind);
            assertNull(states.get("notesList").getError());

            // The removed profile has no role, so the third list writes nothing into it.
            var hasRole = "computed".equals(kind) ? STAGING.subList(0, 1) : STAGING;
            var withoutRole = new HashMap<>(BOB_PROFILE);
            withoutRole.put("role", null);
            for (var profile : List.of(withoutRole, Map.of("id", "b", "level", 2))) {
                context = staffContext(configuration(lists, null), Map.of("members", List.of(ADA, BOB), "staging", hasRole, "profiles", List.of(ADA_PROFILE, profile)));
                inputs = node.getStaffTaskView(context).data();
                inputs.putLiteral("notesList", ListRowTestSupport.arrange(inputs, "notesList", List.of(0), "", ""));
                var processData = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData();
                assertEquals(List.of("a Ada", "b Bob"), describe(processData.get("members"), "id", "name"), kind);
                assertEquals(List.of("a Vorsitz 1"), describe(processData.get("profiles"), "id", "role", "level"), kind);
            }

            // There was never a second profile, so the arrays can have different lengths.
            context = staffContext(configuration(lists, null), Map.of("members", List.of(ADA, BOB), "staging", STAGING, "profiles", List.of(ADA_PROFILE)));
            var processData = node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData();
            assertEquals(List.of("a Ada", "b Bob"), describe(processData.get("members"), "id", "name"), kind);
            assertEquals("computed".equals(kind) ? List.of("a Vorsitz 1", "null Kasse null") : List.of("a Vorsitz 1"), describe(processData.get("profiles"), "id", "role", "level"), kind);
        }
    }

    @Test
    void aNestedListForTwoArraysDoesNotRecreateAnItemThatAnotherListRemoved() throws Exception {
        for (var isEditable : List.of(true, false)) {
            var outerLabels = listOf("outerLabels");
            outerLabels.setChildren(List.of(listOf("labelsList", "teams[*].members[*].label", "teams[*].profiles[*].role")));
            outerLabels.setDisabled(!isEditable);
            var outerNames = listOf("outerNames");
            outerNames.setChildren(List.of(listOf("namesList", "teams[*].members[*].name")));
            var outerNotes = listOf("outerNotes");
            outerNotes.setChildren(List.of(listOf("notesList", "teams[*].profiles[*].note")));
            var context = staffContext(configuration(List.of(outerNames, outerNotes, outerLabels), null),
                    Map.of("teams", List.of(Map.of("members", List.of(ADA, BOB), "profiles", List.of(ADA_PROFILE, BOB_PROFILE)))));
            var inputs = node.getStaffTaskView(context).data();
            var team = ReplicatingContainerLayoutElement._formatValue(inputs.getLiteral("outerNotes")).getFirst().getValues();
            team.putLiteral("notesList", ListRowTestSupport.arrange(team, "notesList", List.of(0), "", ""));

            var error = rejectedStates(context, inputs).get("outerLabels").getSubStates().getFirst().getStates().get("labelsList").getError();
            assertTrue(error.startsWith(isEditable ? "Diese Liste und eine andere Liste" : "Die Datensätze dieser Liste"), error);
        }
    }

    @Test
    void rowsThatOnlyTheShorterOfTwoArraysHasLostKeepTheirItemsInTheOther() throws Exception {
        var cemProfile = Map.<String, Object>of("id", "c", "role", "Archiv", "level", 3);
        for (var isEditable : List.of(true, false)) {
            var labels = listOf("labelsList", "members[*].label", "profiles[*].role");
            labels.setDisabled(!isEditable);
            var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), listOf("notesList", "profiles[*].note"), labels), null),
                    Map.of("members", List.of(ADA, BOB), "profiles", List.of(ADA_PROFILE, BOB_PROFILE, cemProfile)));
            var inputs = node.getStaffTaskView(context).data();
            inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(0), "", ""));

            var processData = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData();
            assertEquals(List.of("a Ada"), describe(processData.get("members"), "id", "name"));
            assertEquals(List.of("a Vorsitz 1", "b Kasse 2", "c Archiv 3"), describe(processData.get("profiles"), "id", "role", "level"));
        }
    }

    private static List<String> describe(Object items, String... keys) {
        return ((List<?>) items).stream().map(item -> String.join(" ", Arrays.stream(keys).map(key -> String.valueOf(((Map<?, ?>) item).get(key))).toList())).toList();
    }

    private static List<?> withoutLabels(Object members) {
        return ((List<?>) members).stream().map(member -> {
            var copy = new HashMap<Object, Object>((Map<?, ?>) member);
            copy.remove("label");
            return copy;
        }).toList();
    }

    @Test
    void computedRowsThatFollowAnotherListDoNotRemoveOrMixItemsOfAFurtherArray() throws Exception {
        var allMembers = List.of(ADA, BOB, CEM);
        var profiles = List.of(ADA_PROFILE, BOB_PROFILE, Map.<String, Object>of("id", "c", "role", "Archiv", "level", 3));
        for (var source : List.of("$.members.map(member => ({memberLabel: 'Hallo ' + member.name, memberRole: $.staging.find(entry => entry.id === member.id)?.role}))",
                "(ctx.effectiveValues.membersList || []).map((row, index) => ({memberLabel: 'Hallo ' + row.values.memberName, memberRole: ({Ada: 'Vorsitz', Bob: 'Kasse', Cem: 'Archiv'})[row.values.memberName]}))")) {
            var labels = listOf("labelsList", "members[*].label", "profiles[*].role");
            labels.getChildren().getFirst().setId("memberLabel");
            labels.getChildren().getLast().setId("memberRole");
            labels.setDisabled(true);
            labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(source)));

            // People remove and move the rows of the first list, and both arrays follow. The profile of the removed member stays.
            var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), labels), null), Map.of("members", allMembers, "staging", STAGING, "profiles", profiles));
            var inputs = node.getStaffTaskView(context).data();
            inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(2, 0), "memberName", ""));
            var processData = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData();
            assertEquals(List.of(with(CEM, "label", "Hallo Cem"), with(ADA, "label", "Hallo Ada")), processData.get("members"), source);
            assertEquals(List.of(profiles.getLast(), ADA_PROFILE, BOB_PROFILE), processData.get("profiles"), source);

            // The IDs show that the profiles have another order.
            var other = staffContext(configuration(List.of(ListRowTestSupport.membersList(), labels), null), Map.of("members", allMembers, "staging", STAGING, "profiles", profiles.reversed()));
            assertNotNull(rejectedStates(other, node.getStaffTaskView(other).data()).get("labelsList").getError(), source);

            // A further profile does not become the one of a new member.
            var further = staffContext(configuration(List.of(ListRowTestSupport.membersList(), labels), null), Map.of("members", List.of(ADA, BOB), "staging", STAGING, "profiles", profiles));
            var newRow = node.getStaffTaskView(further).data();
            newRow.putLiteral("membersList", ListRowTestSupport.arrange(newRow, "membersList", List.of(0, 1, -1), "memberName", "Dana"));
            processData = node.onEventFromStaffTaskView(further, newRow, "complete").orElseThrow().getProcessData();
            assertEquals(List.of("a Ada Hallo Ada", "b Bob Hallo Bob", "null Dana Hallo Dana"), describe(processData.get("members"), "id", "name", "label"), source);
            assertEquals(List.of("a Vorsitz 1", "b Kasse 2", "null null null", "c Archiv 3"), describe(processData.get("profiles"), "id", "role", "level"), source);

            // The first list is computed as well and leaves Ada out, but its computation does not know the profiles.
            var filtered = ListRowTestSupport.computedMembersList("$.members.filter(member => member.age > 40).map(member => ({memberName: member.name}))");
            var shownLabels = listOf("labelsList", "members[*].label", "profiles[*].role");
            shownLabels.setDisabled(true);
            var computed = staffContext(configuration(List.of(filtered, labels), null), Map.of("members", allMembers, "staging", STAGING, "profiles", profiles));
            processData = node.onEventFromStaffTaskView(computed, node.getStaffTaskView(computed).data(), "complete").orElseThrow().getProcessData();
            assertEquals(List.of(with(BOB, "label", "Hallo Bob"), with(CEM, "label", "Hallo Cem")), processData.get("members"), source);
            assertEquals(List.of(BOB_PROFILE, profiles.getLast(), ADA_PROFILE), processData.get("profiles"), source);
            // A list that only shows the profiles keeps the one of Ada as well.
            var shown = staffContext(configuration(List.of(filtered, shownLabels), null), Map.of("members", allMembers, "profiles", profiles));
            var shownData = node.onEventFromStaffTaskView(shown, node.getStaffTaskView(shown).data(), "complete").orElseThrow().getProcessData();
            assertEquals(List.of(BOB, CEM), withoutLabels(shownData.get("members")), source);
            assertEquals(Set.copyOf(profiles), Set.copyOf((List<?>) shownData.get("profiles")), source);
        }
    }

    private static final List<Map<String, Object>> MEMBERS = List.of(ADA, BOB, CEM);
    private static final List<Map<String, Object>> PROFILES = List.of(ADA_PROFILE, BOB_PROFILE, Map.of("id", "c", "role", "Archiv", "level", 3));

    /** A list that people can edit for the profiles, which shows a remark. */
    private static ReplicatingContainerLayoutElement remarksList() {
        var remarks = listOf("remarksList", "remark");
        remarks.setDestinationKey("profiles");
        return remarks;
    }

    /** A computed list for the labels of the members and the roles of their profiles. */
    private static ReplicatingContainerLayoutElement labelsList(String code) {
        var labels = listOf("labelsList", "members[*].label", "profiles[*].role");
        labels.setDisabled(true);
        labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
        return labels;
    }

    private ProcessNodeExecutionContextUIStaff<DataChangeActionNodeV1Config> contextOf(List<? extends BaseFormElement> lists, List<?> members, List<?> profiles) throws Exception {
        return staffContext(configuration(lists, null), Map.of("members", members, "staging", STAGING, "profiles", profiles));
    }

    /** Arranges the profiles in the list for the remarks. */
    private AuthoredElementValues arrangeRemarks(ProcessNodeExecutionContextUIStaff<DataChangeActionNodeV1Config> context, List<Integer> positions) throws Exception {
        var inputs = node.getStaffTaskView(context).data();
        return inputs.putLiteral("remarksList", ListRowTestSupport.arrange(inputs, "remarksList", positions, "remarksList-remark", "neu"));
    }

    private Map<String, Object> completeRemarks(List<? extends BaseFormElement> lists, List<Integer> positions) throws Exception {
        var context = contextOf(lists, MEMBERS, PROFILES);
        return node.onEventFromStaffTaskView(context, arrangeRemarks(context, positions), "complete").orElseThrow().getProcessData();
    }

    private void assertUnknownRows(List<? extends BaseFormElement> lists, List<?> members, List<?> profiles, List<Integer> positions, String message) throws Exception {
        var context = contextOf(lists, members, profiles);
        var error = rejectedStates(context, arrangeRemarks(context, positions)).get("labelsList").getError();
        assertTrue(error != null && error.startsWith("Die Datensätze dieser Liste"), message);
    }

    @Test
    void computedRowsBelongToTheItemsThatTheComputationHasReadWhateverAnotherListDoesWithTheOtherArray() throws Exception {
        var values = "{'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': $.staging.find(entry => entry.id === member.id)?.role}";
        for (var code : List.of("$.members.map(member => (" + values + "))", "$.members.map(member => ({id: member.id, values: " + values + "}))")) {
            for (var lists : List.of(List.of(remarksList(), labelsList(code)), List.of(labelsList(code), remarksList()))) {
                // The computation reads the members, which the list for the profiles does not know.
                var moved = completeRemarks(lists, List.of(2, 0, 1));
                assertEquals(Set.of("a Ada 33 Hallo Ada", "b Bob 41 Hallo Bob", "c Cem 52 Hallo Cem"), Set.copyOf(describe(moved.get("members"), "id", "name", "age", "label")), code);
                assertEquals(List.of("c Archiv 3", "a Vorsitz 1", "b Kasse 2"), describe(moved.get("profiles"), "id", "role", "level"), code);

                for (var positions : List.of(List.of(1, 2), List.of(0, 1), List.of(1, 2, -1))) {
                    if (lists.getFirst().getId().equals("remarksList")) {
                        // The computation returns a role for the removed profile.
                        assertUnknownRows(lists, MEMBERS, PROFILES, positions, code + positions);
                        continue;
                    }
                    // The role was computed before, and whoever removes a profile does not see that the members stay.
                    var removed = completeRemarks(lists, positions);
                    assertEquals(Set.of("a Ada 33 Hallo Ada", "b Bob 41 Hallo Bob", "c Cem 52 Hallo Cem"), describe(removed.get("members"), "id", "name", "age", "label").stream().filter(member -> !member.startsWith("null")).collect(Collectors.toSet()), code + positions);
                    assertEquals(positions.stream().map(index -> index < 0 ? "null null" : describe(PROFILES, "id", "role").get(index)).toList(), describe(removed.get("profiles"), "id", "role"), code + positions);
                }
            }
        }
    }

    @Test
    void computedRowsThatCombineTwoArraysAreRejectedIfAnotherListHasOnlyMovedOne() throws Exception {
        var row = "({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': %s})";
        for (var role : List.of("$.profiles[index].role", "($.profiles || [])[index]?.role", "$.profiles.at(index).role")) {
            var labels = labelsList("$.members.map((member, index) => " + row.formatted(role) + ")");
            assertUnknownRows(List.of(remarksList(), labels), MEMBERS, PROFILES, List.of(1, 0, 2), role);
            // The computation has read both arrays before anybody moved a row.
            assertEquals(List.of("b Kasse 2", "a Vorsitz 1", "c Archiv 3"), describe(completeRemarks(List.of(labels, remarksList()), List.of(1, 0, 2)).get("profiles"), "id", "role", "level"), role);
        }

        // The ID connects the members with their profiles in any order.
        var byId = labelsList("$.members.map(member => " + row.formatted("$.profiles.find(profile => profile.id === member.id).role") + ")");
        var processData = completeRemarks(List.of(remarksList(), byId), List.of(1, 0, 2));
        assertEquals(Set.of("a 33 Hallo Ada", "b 41 Hallo Bob", "c 52 Hallo Cem"), Set.copyOf(describe(processData.get("members"), "id", "age", "label")));
        assertEquals(List.of("b Kasse 2", "a Vorsitz 1", "c Archiv 3"), describe(processData.get("profiles"), "id", "role", "level"));
        // A computation with one row for each profile only looks up the members, so the one without a profile stays as it is.
        processData = completeRemarks(List.of(remarksList(), labelsList("$.profiles.map(profile => ({'labelsList-label': 'Hallo ' + $.members.find(member => member.id === profile.id)?.name, 'labelsList-role': profile.role}))")),
                List.of(1, 2));
        assertEquals(List.of("b 41 Hallo Bob", "c 52 Hallo Cem", "a 33 null"), describe(processData.get("members"), "id", "age", "label"));
        assertEquals(List.of("b Kasse 2", "c Archiv 3"), describe(processData.get("profiles"), "id", "role", "level"));
    }

    /** The labels and roles after nobody has edited anything. */
    private Map<String, Object> completeLabels(String code, List<?> members, List<?> profiles) throws Exception {
        var context = contextOf(List.of(labelsList(code)), members, profiles);
        var inputs = node.getStaffTaskView(context).data();
        return assertDoesNotThrow(() -> node.onEventFromStaffTaskView(context, inputs, "complete"), () -> code + members + profiles).orElseThrow().getProcessData();
    }

    @Test
    void oneComputedRowForEachRowOfAnArrayStaysInItsPlaceWhateverTheComputationLooksUp() throws Exception {
        var withoutIds = MEMBERS.stream().map(member -> Map.of("name", member.get("name"), "age", member.get("age"))).toList();
        for (var role : List.of("$.profiles[index].level", "$.profiles.find(profile => profile.id === member.id)?.level", "$.profiles.find(profile => profile.level === index + 1).level",
                "$.profiles.filter(profile => profile.level > index).sort((a, b) => a.level - b.level)[0].level", "(index + 1)")) {
            var row = "({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Stufe ' + " + role + "})";
            for (var code : List.of("$.members.map((member, index) => " + row + ")", "const members = $.members || []; members.map((member, index) => " + row + ")",
                    "const rows = []; let index = 0; for (const member of $.members) { rows.push(" + row + "); index++; } rows", "$.members.flatMap((member, index) => [" + row + "])",
                    "const levels = $.profiles.map(profile => profile.level).sort(); $.members.map((member, index) => " + row + ")",
                    "$.members.map((member, index) => ({id: member.id, values: " + row + "}))")) {
                // Neither array has the values yet, or both have those from before.
                for (var members : List.of(MEMBERS, MEMBERS.stream().map(member -> with(member, "label", "alt")).toList())) {
                    for (var profiles : List.of(PROFILES, PROFILES.stream().map(profile -> with(profile, "role", "Stufe " + (4 - (int) profile.get("level")))).toList())) {
                        var processData = completeLabels(code, members, profiles);
                        assertEquals(List.of("a Hallo Ada 33", "b Hallo Bob 41", "c Hallo Cem 52"), describe(processData.get("members"), "id", "label", "age"), code);
                        assertEquals(List.of("a Stufe 1 1", "b Stufe 2 2", "c Stufe 3 3"), describe(processData.get("profiles"), "id", "role", "level"), code);
                    }
                }
                if (!role.contains("member.id")) {
                    assertEquals(List.of("Hallo Ada 33", "Hallo Bob 41", "Hallo Cem 52"), describe(completeLabels(code, withoutIds, PROFILES).get("members"), "label", "age"), code);
                }
                // A further profile stays.
                var further = completeLabels(code, MEMBERS.subList(0, 2), PROFILES);
                assertEquals(List.of("a Stufe 1 1", "b Stufe 2 2", "c Archiv 3"), describe(further.get("profiles"), "id", "role", "level"), code);
            }
        }
    }

    @Test
    void rowsStayAtTheirPositionHoweverTheFunctionGoesThroughTheRecords() throws Exception {
        var row = "({'labelsList-label': 'Rang ' + (1 + $.members.filter(other => other.age > member.age).length), 'labelsList-role': 'Stufe ' + member.age})";
        var ownKey = listOf("labelsList", "label");
        ownKey.setDestinationKey("members");
        ownKey.setDisabled(true);
        for (var code : List.of(
                "$.members.map(member => " + row + ")",
                "const toRow = member => " + row + "\n$.members.map(toRow)",
                "const { members } = $; members.map(member => " + row + ")",
                "const data = $; data.members.map(member => " + row + ")",
                "[...$.members].map(member => " + row + ")",
                "$.members.filter(member => member.name).map(member => " + row + ")",
                "Array.from($.members, member => " + row + ")",
                "Array.from({length: $.members.length}, (_, index) => { const member = $.members[index]; return " + row + "; })",
                "$.members.reduce((rows, member) => [...rows, " + row + "], [])",
                "const rows = []; $.members.forEach(member => { rows.push(" + row + "); }); rows",
                "const rows = []; for (const member of $.members) { const count = $.members.length; if (count > 9) { count--; } rows.push(" + row + "); } rows",
                "const rows = [];\nfor (let index = 0; index < $.members.length; index++) {\n  const member = $.members[index];\n  rows.push(" + row + ");\n}\nrows",
                "const rows = []; for (const index in $.members) { const member = $.members[index]; rows.push(" + row + "); } rows",
                "const rows = []; $.members.forEach((member, index) => { rows[index] = " + row + "; }); rows",
                "const byName = new Map(); for (const member of $.members) byName.set(member.name, member); [...byName.values()].map(member => " + row + ")",
                "function toRows(list) { const rows = []; for (const member of list) { rows.push(" + row + "); } return rows; }\ntoRows($.members || [])",
                "[...$.members.keys()].map(index => { const member = $.members[index]; const next = $.members.slice(index + 1)[0]; return " + row + "; })",
                "const sorted = [...$.members].sort((a, b) => b.age - a.age); $.members.map(member => ({'labelsList-label': 'Rang ' + (1 + sorted.findIndex(other => other.age === member.age)), 'labelsList-role': 'Stufe ' + member.age}))")) {
            ownKey.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
            for (var labels : List.of(labelsList(code), ownKey)) {
                // Each member gets the rank that another one had before, or the first one.
                for (var ranks : List.of(List.of("Rang 1", "Rang 3", "Rang 2"), List.of("Rang 2", "Rang 1", "Rang 3"), List.of("", "", ""))) {
                    for (var withIds : List.of(true, false)) {
                        var members = Stream.of(0, 1, 2).map(index -> {
                            var member = new HashMap<>(with(MEMBERS.get(index), "label", ranks.get(index)));
                            member.keySet().removeIf(key -> key.equals("id") && !withIds || key.equals("label") && ranks.get(index).isEmpty());
                            return member;
                        }).toList();
                        var context = contextOf(List.of(labels), members, PROFILES);
                        var inputs = node.getStaffTaskView(context).data();
                        var processData = assertDoesNotThrow(() -> node.onEventFromStaffTaskView(context, inputs, "complete"), () -> code + members).orElseThrow().getProcessData();
                        assertEquals(List.of("Ada 33 Rang 3", "Bob 41 Rang 2", "Cem 52 Rang 1"), describe(processData.get("members"), "name", "age", "label"), code + members);
                        assertEquals(labels == ownKey ? describe(PROFILES, "id", "role") : List.of("a Stufe 33", "b Stufe 41", "c Stufe 52"), describe(processData.get("profiles"), "id", "role"), code + members);
                    }
                }
            }
        }
    }

    @Test
    void rowsOfNestedListsStayAtTheirPositionHoweverTheFunctionGoesThroughThem() throws Exception {
        var pets = listOf("petsList", "call");
        pets.setDestinationKey("pets");
        var list = listOf("labelsList", "label");
        list.setDestinationKey("members");
        list.setDisabled(true);
        list.setChildren(List.of(list.getChildren().getFirst(), pets));
        var data = Map.<String, Object>of("members", List.of(Map.of("name", "Ada", "pets", List.of(
                Map.of("name", "Rex", "call", "Komm, Mia"), Map.of("name", "Mia", "call", "Komm, Rex")))));
        var pet = "({'petsList-call': 'Komm, ' + pet.name})";
        for (var code : List.of(
                "$.members.map(member => ({'labelsList-label': [member.name].sort().join(), petsList: (member.pets ?? []).map(pet => " + pet + ")}))",
                "const toPets = list => list.map(pet => " + pet + "); $.members.map(member => ({'labelsList-label': member.name, petsList: toPets(member.pets)}))",
                "const rows = []; for (const member of $.members) { const petsList = []; for (const pet of member.pets) { petsList.push(" + pet + "); } rows.push({'labelsList-label': member.name, petsList}); } rows",
                "$.members.map(member => { const pets = []; for (let i = 0; i < member.pets.length; i++) { const pet = member.pets[i]; pets.push(" + pet + "); } return {'labelsList-label': member.name, petsList: pets}; })")) {
            list.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
            var context = staffContext(configuration(List.of(list), null), data);
            var processData = node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData();
            var member = (Map<?, ?>) ((List<?>) processData.get("members")).getFirst();
            assertEquals("Ada", member.get("label"), code);
            assertEquals(List.of("Rex Komm, Rex", "Mia Komm, Mia"), describe(member.get("pets"), "name", "call"), code);
        }
    }

    @Test
    void valuesDoNotDecideAboutTheOrderIfTheFunctionLooksUpItsOwnRows() throws Exception {
        var labels = listOf("labelsList", "label");
        labels.setDestinationKey("members");
        labels.setDisabled(true);
        // The next member is somebody else than before.
        var members = List.of(with(ADA, "label", "vor Cem"), with(BOB, "label", "vor Bob"), with(CEM, "label", "vor niemandem"));
        for (var next : List.of("(index < 2 ? $.members[index + 1].name : 'niemandem')", "($.members.find(other => other.age > member.age)?.name ?? 'niemandem')")) {
            var values = "{'labelsList-label': 'vor ' + " + next + "}";
            labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("$.members.map((member, index) => (" + values + "))")));
            assertUnknownRows(List.of(labels, remarksList()), members, PROFILES, List.of(0, 1, 2), next);

            labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("$.members.map((member, index) => ({id: member.id, values: " + values + "}))")));
            var context = contextOf(List.of(labels), members, PROFILES);
            var processData = node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData();
            assertEquals(List.of("a vor Bob", "b vor Cem", "c vor niemandem"), describe(processData.get("members"), "id", "label"), next);
        }
    }

    @Test
    void contradictingIdsCountUnlessTheFunctionConnectsTheArraysByPosition() throws Exception {
        var row = "{id: member.id, values: {'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Beirat'}}";
        var shown = listOf("shownList", "profiles[*].level", "members[*].age");
        shown.setDisabled(true);
        for (var code : List.of("$.members.map(member => (" + row + "))", "Object.keys($.members).map(key => $.members[key]).map(member => (" + row + "))",
                "const rows = []; for (let index = 0; index < $.members.length; index++) { const member = $.members[index]; rows.push(" + row + "); } rows")) {
            var labels = labelsList(code);
            labels.setChildren(labels.getChildren().reversed());
            // The profiles have the same people in another order.
            assertUnknownRows(List.of(labels, shown, remarksList()), MEMBERS, PROFILES.reversed(), List.of(0, 1, 2), code);
        }
        // This function connects the arrays by their position itself.
        var processData = completeLabels("$.members.map((member, index) => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Stufe ' + $.profiles[index].level}))", MEMBERS, PROFILES.reversed());
        assertEquals(List.of("a Hallo Ada", "b Hallo Bob", "c Hallo Cem"), describe(processData.get("members"), "id", "label"));
        assertEquals(List.of("c Stufe 3", "b Stufe 2", "a Stufe 1"), describe(processData.get("profiles"), "id", "role"));
    }

    @Test
    void rowsThatTheFunctionPutsInFrontDoNotReceiveTheDataOfOthers() throws Exception {
        for (var source : List.of("[{name: 'Neu'}].concat($.members)", "$.guests.concat($.members)", "[{name: 'Neu'}, ...$.members]", "[...$.guests, ...$.members]")) {
            var values = "{'labelsList-label': 'Hallo ' + member.name}";
            var labels = listOf("labelsList", "label");
            labels.setDestinationKey("members");
            labels.setDisabled(true);
            labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(source + ".map(member => ({id: member.id, values: " + values + "}))")));
            var data = Map.<String, Object>of("members", MEMBERS, "guests", List.of(Map.of("name", "Neu")));
            var context = staffContext(configuration(List.of(labels), null), data);
            var processData = node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData();
            assertEquals(List.of("null null Hallo Neu", "a 33 Hallo Ada", "b 41 Hallo Bob", "c 52 Hallo Cem"), describe(processData.get("members"), "id", "age", "label"), source);

            // Nothing shows which row belongs to whom.
            labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(source + ".map(member => (" + values + "))")));
            var withoutIds = staffContext(configuration(List.of(labels), null), data);
            assertNotNull(rejectedStates(withoutIds, node.getStaffTaskView(withoutIds).data()).get("labelsList").getError(), source);
        }
    }

    @Test
    void aLoopThatLeavesOutRowsDoesNotMixThemUpIfAnotherArrayHasAsManyRecords() throws Exception {
        var values = "{'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Stufe ' + member.age}";
        for (var lookup : List.of("const levels = Object.fromEntries($.profiles.map(profile => [profile.id, profile.level]));", "const sum = $.profiles.reduce((total, profile) => total + profile.level, 0);")) {
            var loop = lookup + " const rows = []; for (const member of $.members) { if (member.age < 40) continue; rows.push(%s); } rows";
            // Two rows are left, and there are two profiles.
            assertUnknownRows(List.of(labelsList(loop.formatted(values)), remarksList()), MEMBERS, PROFILES.subList(0, 2), List.of(0, 1), lookup);
            // The same applies to a single array, in which the ID shows the record.
            var labels = listOf("labelsList", "label");
            labels.setDestinationKey("members");
            labels.setDisabled(true);
            labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(loop.formatted("{id: member.id, values: " + values + "}"))));
            var context = contextOf(List.of(labels), MEMBERS, PROFILES.subList(0, 2));
            var processData = node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData();
            assertEquals(List.of("b 41 Hallo Bob", "c 52 Hallo Cem"), describe(processData.get("members"), "id", "age", "label"), lookup);
        }
    }

    @Test
    void aNewRecordInOneArrayDoesNotCreateAnEmptyOneInAnother() throws Exception {
        var labels = labelsList("$.profiles.map(profile => ({'labelsList-label': 'mit Profil', 'labelsList-role': 'Stufe ' + profile.level}))");
        for (var positions : List.of(List.of(0, 1, -1), List.of(0, -1, 1), List.of(-1, 0, 1))) {
            var context = contextOf(List.of(labels, remarksList()), MEMBERS, PROFILES.subList(0, 2));
            var processData = node.onEventFromStaffTaskView(context, arrangeRemarks(context, positions), "complete").orElseThrow().getProcessData();
            assertEquals(List.of("a mit Profil", "b mit Profil", "c null"), describe(processData.get("members"), "id", "label"), positions.toString());
            assertEquals(positions.stream().map(index -> List.of("null null neu", "a Stufe 1 null", "b Stufe 2 null").get(index + 1)).toList(), describe(processData.get("profiles"), "id", "role", "remark"), positions.toString());
        }

        // A further member also stays behind the others if the list for both arrays comes later.
        var both = labelsList("$.members.map(member => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Stufe ' + member.age}))");
        var context = contextOf(List.of(remarksList(), both), MEMBERS, PROFILES.subList(0, 2));
        var processData = node.onEventFromStaffTaskView(context, arrangeRemarks(context, List.of(-1, 0, 1)), "complete").orElseThrow().getProcessData();
        assertEquals(List.of("a Hallo Ada", "b Hallo Bob", "c Hallo Cem"), describe(processData.get("members"), "id", "label"));
        assertEquals(List.of("null neu", "a null", "b null"), describe(((List<?>) processData.get("profiles")).subList(0, 3), "id", "remark"));
    }

    @Test
    void computedRowsOnlyReadByPositionWhatIsStillAtThisPosition() throws Exception {
        var row = "({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Stufe ' + %s[index].level})";
        for (var source : List.of("[...$.members].reverse()", "$.members.filter(member => member.age > 40)")) {
            for (var code : List.of(source + ".map((member, index) => " + row.formatted("$.profiles") + ")", "const list = $.profiles; " + source + ".map((member, index) => ({id: member.id, values: " + row.formatted("list") + "}))")) {
                var context = contextOf(List.of(labelsList(code)), MEMBERS, PROFILES);
                assertTrue(rejectedStates(context, node.getStaffTaskView(context).data()).get("labelsList").getError().startsWith("Die Datensätze dieser Liste"), code);
            }
        }
        // Another list has moved the profiles before.
        for (var code : List.of("const list = $.profiles; $.members.map((member, index) => " + row.formatted("list") + ")",
                "const list = $.profiles; $.members.map((member, index) => ({id: member.id, values: " + row.formatted("list") + "}))")) {
            for (var positions : List.of(List.of(1, 0, 2), List.of(-1, 0, 1, 2))) {
                assertUnknownRows(List.of(remarksList(), labelsList(code)), MEMBERS, PROFILES, positions, code + positions);
            }
        }
    }

    @Test
    void recordsBehindTheComputedRowsCanBeRemovedAndAdded() throws Exception {
        var row = "({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': %s})";
        var members = MEMBERS.subList(0, 2);
        for (var code : List.of("$.members.map(member => " + row.formatted("'Stufe ' + member.age") + ")", "$.members.map((member, index) => " + row.formatted("'Stufe ' + $.profiles[index].level") + ")",
                "$.members.map((member, index) => ({id: member.id, values: " + row.formatted("'Stufe ' + $.profiles[index].level") + "}))")) {
            var roles = code.contains("age") ? List.of("a Stufe 33 1", "b Stufe 41 2") : List.of("a Stufe 1 1", "b Stufe 2 2");
            for (var lists : List.of(List.of(remarksList(), labelsList(code)), List.of(labelsList(code), remarksList()))) {
                // The third profile belongs to nobody.
                var context = contextOf(lists, members, PROFILES);
                var processData = node.onEventFromStaffTaskView(context, arrangeRemarks(context, List.of(0, 1)), "complete").orElseThrow().getProcessData();
                assertEquals(List.of("a Hallo Ada 33", "b Hallo Bob 41"), describe(processData.get("members"), "id", "label", "age"), code);
                assertEquals(roles, describe(processData.get("profiles"), "id", "role", "level"), code);

                // Somebody adds the missing profile of Bob, which also gets his role.
                if (code.contains("member.age")) {
                    context = contextOf(lists, members, PROFILES.subList(0, 1));
                    processData = node.onEventFromStaffTaskView(context, arrangeRemarks(context, List.of(0, -1)), "complete").orElseThrow().getProcessData();
                    assertEquals(List.of("Stufe 33 null", "Stufe 41 neu"), describe(processData.get("profiles"), "role", "remark"), code);
                }
            }
        }
    }

    @Test
    void rowsCanBeChangedWhileTheComputationReturnsNone() throws Exception {
        var names = listOf("remarksList", "remark");
        names.setDestinationKey("members");
        for (var member : List.of("$.members[index]?.name", "$.members.find(member => member.id === profile.id)?.name")) {
            var labels = labelsList("$.profiles.map((profile, index) => ({'labelsList-label': 'Hallo ' + " + member + ", 'labelsList-role': profile.level}))");
            for (var lists : List.of(List.of(names, labels), List.of(labels, names))) {
                for (var positions : List.of(List.of(0), List.of(1), List.of(1, 0), List.of(-1, 0, 1))) {
                    // Nobody has entered a profile yet.
                    var context = contextOf(lists, MEMBERS.subList(0, 2), List.of());
                    var processData = node.onEventFromStaffTaskView(context, arrangeRemarks(context, positions), "complete").orElseThrow().getProcessData();
                    assertEquals(positions.stream().map(index -> index < 0 ? "null null" : List.of("a 33", "b 41").get(index)).toList(), describe(processData.get("members"), "id", "age"), member + positions);
                    assertEquals(List.of(), processData.get("profiles"));
                }
            }
        }
    }

    @Test
    void computedListsWithoutDataKeyNeverRemoveRecords() throws Exception {
        var row = "({'labelsList-label': 'Hallo ' + %s?.name, 'labelsList-role': profile.role})";
        for (var count : List.of(0, 1)) {
            for (var code : List.of("const members = $.members; $.profiles.map(profile => " + row.formatted("members.find(member => member.id === profile.id)") + ")",
                    "const byId = Object.fromEntries($.members.map(member => [member.id, member])); $.profiles.map(profile => " + row.formatted("byId[profile.id]") + ")",
                    "$.profiles.map(profile => " + row.formatted("$.members.find(member => member.id === profile.id)") + ")")) {
                var processData = completeLabels(code, MEMBERS, PROFILES.subList(0, count));
                assertEquals(MEMBERS, withoutLabels(processData.get("members")), code);
                assertEquals(PROFILES.subList(0, count), processData.get("profiles"), code);
            }
        }
        // The profile of somebody who is left out stays as well.
        var filtered = completeLabels("$.members.filter(member => member.age !== 41).map(member => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': $.profiles.find(profile => profile.id === member.id).role}))",
                MEMBERS.stream().map(member -> with(member, "label", "Hallo " + member.get("name"))).toList(), PROFILES);
        assertEquals(List.of("a 33 Hallo Ada", "b 41 Hallo Bob", "c 52 Hallo Cem"), describe(filtered.get("members"), "id", "age", "label"));
        assertEquals(PROFILES, filtered.get("profiles"));
    }

    @Test
    void appendedRowsDoNotOverwriteAFurtherRecord() throws Exception {
        var labels = labelsList("$.members.concat([{name: 'Neu'}]).map(member => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Beirat'}))");
        var both = listOf("bothList", "members[*].name", "profiles[*].level");
        both.setDisabled(true);
        // The first list shows a third row, in which only the profile exists.
        var context = contextOf(List.of(both, labels), MEMBERS.subList(0, 2), PROFILES);
        var processData = node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData();
        assertEquals(List.of("a Beirat 1", "b Beirat 2", "c Archiv 3", "null Beirat null"), describe(processData.get("profiles"), "id", "role", "level"));
        assertEquals(List.of("a Hallo Ada", "b Hallo Bob", "null null", "null Hallo Neu"), describe(processData.get("members"), "id", "label"));

        // Without a further profile, the new row is at the end of both arrays.
        processData = completeLabels("$.members.concat([{name: 'Neu'}]).map(member => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Beirat'}))", MEMBERS.subList(0, 2), PROFILES.subList(0, 2));
        assertEquals(List.of("a Beirat", "b Beirat", "null Beirat"), describe(processData.get("profiles"), "id", "role"));
    }

    @Test
    void computedRowsSeeTheNewOrderOfAnArrayOnlyAfterTheListThatBringsItIntoThisOrder() throws Exception {
        var labels = listOf("labelsList", "label");
        labels.setDestinationKey("members");
        labels.setDisabled(true);
        labels.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("$.members.map(member => ({'labelsList-label': 'Hallo ' + member.name}))")));
        // The profiles decide the order, and this list takes it over for the members.
        var both = listOf("bothList", "members[*].name", "profiles[*].role");
        for (var lists : List.of(List.of(remarksList(), labels, both), List.of(remarksList(), both, labels))) {
            var processData = completeRemarks(lists, List.of(2, 0, 1));
            assertEquals(Set.of("a Ada 33 Hallo Ada", "b Bob 41 Hallo Bob", "c Cem 52 Hallo Cem"), Set.copyOf(describe(processData.get("members"), "id", "name", "age", "label")));
            assertEquals(List.of("c Archiv 3", "a Vorsitz 1", "b Kasse 2"), describe(processData.get("profiles"), "id", "role", "level"));
        }
    }

    @Test
    void idsCountForComputedRowsEvenIfAnotherListHasLeftTheRowsInTheirPlace() throws Exception {
        var labels = labelsList("$.members.filter(member => member.id !== 'c').map(member => ({id: member.id, values: {'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Beirat'}}))");

        // Both arrays have the same people in different orders, and the role of Ada would become the one of Cem.
        assertUnknownRows(List.of(remarksList(), labels), MEMBERS, PROFILES.reversed(), List.of(0, 1, 2), "other order");
        var context = contextOf(List.of(remarksList(), labels), MEMBERS, PROFILES);
        assertEquals(List.of("a Beirat 1", "b Beirat 2", "c Archiv 3"), describe(node.onEventFromStaffTaskView(context, arrangeRemarks(context, List.of(0, 1, 2)), "complete").orElseThrow()
                .getProcessData().get("profiles"), "id", "role", "level"));
    }

    @Test
    void anArrayStaysAsItIsIfNobodyEntersSomethingForANewRecordOfAnotherOne() throws Exception {
        var labels = labelsList("$.members.map(member => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': $.staging.find(entry => entry.id === member.id)?.role}))");
        var shown = listOf("shownList", "members[*].name", "profiles[*].role");
        shown.setDisabled(true);
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(shown));
        for (var lists : List.of(List.of(remarksList(), labels), List.of(labels, remarksList()), List.of(remarksList(), shown), List.of(remarksList(), summary))) {
            // Nobody has entered a member for the new profile.
            var processData = completeRemarks(lists, List.of(-1, 0, 1, 2));
            assertEquals(MEMBERS, withoutLabels(processData.get("members")), lists.getLast().getId());
            assertEquals(List.of("null neu", "1 null", "2 null", "3 null"), describe(processData.get("profiles"), "level", "remark"));

            // A following task reads the members as records.
            var names = new TextInputElement();
            names.setId("names");
            names.setDestinationKey("names");
            names.setDisabled(true);
            names.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("$.members.map(member => member.name).filter(name => name).join(', ')")));
            assertEquals("Ada, Bob, Cem", complete(names, processData).getProcessData().get("names"));
        }

        // A row that the computation appends does not become the member of the further profile.
        var appended = labelsList("[{name: 'Neu'}, ...$.members].map(member => ({'labelsList-label': 'Hallo ' + member.name, 'labelsList-role': 'Beirat'}))");
        assertUnknownRows(List.of(remarksList(), appended), List.of(ADA, BOB), PROFILES, List.of(0, 1, 2), "further profile");
    }

    @Test
    void anArrayOfPlainValuesStaysAsItIsIfAnotherOneGetsANewRecord() throws Exception {
        var phones = listOf("phonesList", "phones[*]", "profiles[*].role");
        phones.getChildren().getFirst().setId("phone");
        phones.setDisabled(true);
        var context = staffContext(configuration(List.of(remarksList(), phones), null), Map.of("phones", List.of("0123", "0456"), "profiles", List.of(ADA_PROFILE, BOB_PROFILE)));
        assertEquals(List.of("0123", "0456"),
                node.onEventFromStaffTaskView(context, arrangeRemarks(context, List.of(-1, 0, 1)), "complete").orElseThrow().getProcessData().get("phones"));
    }

    @Test
    void rowsWithDifferentStructuresCanBeRemovedFromAListWhoseDataKeyIsSetAtRuntime() throws Exception {
        var list = ListRowTestSupport.membersListWithPets();
        list.setDestinationKey("staging");
        var pets = (ReplicatingContainerLayoutElement) list.getChildren().getLast();
        pets.setDestinationKey("tiere");
        list.setChildren(List.of(list.getChildren().getFirst(), redirected(pets, ".replace('\"tiere\"', ctx.effectiveValues.memberName === 'Bob' ? '\"tiere\"' : '\"pets\"')")));
        var form = redirected(list, ".replace('staging', 'members')");
        form.setId("outerGroup");

        for (var ids : List.of(List.of("a", "b", "c"), List.of("", "", ""))) {
            var members = List.of(Map.<String, Object>of("id", ids.get(0), "name", "Ada", "age", 33), Map.<String, Object>of("id", ids.get(1), "name", "Bob", "age", 41),
                    Map.<String, Object>of("id", ids.get(2), "name", "Cem", "age", 52));
            var staging = members.stream().map(member -> Map.of("id", member.get("id"), "name", member.get("name"))).toList();
            var context = staffContext(configuration(List.of(form), null), Map.of("members", members, "staging", staging));
            for (var positions : List.of(List.of(1, 2), List.of(0), List.<Integer>of())) {
                var inputs = node.getStaffTaskView(context).data();
                inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", positions, "memberName", ""));
                var stored = (List<?>) node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members");
                assertEquals(positions.stream().map(position -> members.get(position).get("age")).toList(), stored == null ? List.of() : agesOf(stored), ids + " " + positions);
            }
        }
    }

    /** A list without own data key, whose fields address two arrays. */
    private static ReplicatingContainerLayoutElement namesAndRolesList() {
        var list = ListRowTestSupport.membersList();
        list.setDestinationKey(null);
        var name = (TextInputElement) list.getChildren().getFirst();
        name.setDestinationKey("members[*].name");
        var role = (TextInputElement) ListRowTestSupport.rolesList().getChildren().getFirst();
        role.setDestinationKey("staging[*].role");
        list.setChildren(List.of(name, role));
        return list;
    }

    private Object completeRedirected(String code, boolean hasOwnKey, Map<String, Object> processData) throws Exception {
        var list = ListRowTestSupport.computedMembersList(code);
        list.setDestinationKey(hasOwnKey ? "staging" : null);
        if (!hasOwnKey) {
            ((TextInputElement) list.getChildren().getFirst()).setDestinationKey("staging[*].name");
        }
        return complete(redirected(list, ".replace('staging', 'members')"), processData).getProcessData().get("members");
    }

    /** A group whose dynamic structure changes the JSON of its elements. */
    private static GroupLayoutElement redirected(ReplicatingContainerLayoutElement list, String replacement) {
        var group = new GroupLayoutElement();
        group.setId("dynamicGroup");
        group.setChildren(List.of(list));
        group.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("JSON.parse(JSON.stringify(element)" + replacement + ")")));
        return group;
    }

    @Test
    void computedRowsBelongToTheIdThatTheComputationReturnsWhateverTheyShow() throws Exception {
        var ada = Map.<String, Object>of("id", 1, "name", "offen", "age", 33);
        var bob = Map.<String, Object>of("id", 2, "name", "erledigt", "age", 41);
        var cem = Map.<String, Object>of("id", 3, "name", "offen", "age", 52);
        var adaDone = Map.of("id", 1, "name", "erledigt", "age", 33);
        var done = ".map(member => ({id: member.id, values: {memberName: 'erledigt'}}))";

        // Another row had the new value before.
        assertEquals(List.of(adaDone), completeMembers("$.members.filter(member => member.id === 1)" + done, List.of(ada, bob, cem)));
        assertEquals(List.of(adaDone, bob), completeMembers("$.members.slice(0, 2)" + done, List.of(ada, bob, cem)));
        // The process data do not have the ID of the new row yet.
        assertEquals(List.of(adaDone, bob, Map.of("name", "erledigt")), completeMembers("[...$.members, {id: 3}]" + done, List.of(ada, bob)));
        // Counted rows show nothing, also if no other row has their value.
        assertAmbiguousRows("$.members.filter(member => member.age > 40).map((member, index) => ({id: index + 1, values: {memberName: 'neu'}}))", List.of(ada, bob));
    }

    @Test
    void computedRowsFromOtherDataBelongToTheirIdInsteadOfTheirPosition() throws Exception {
        var ada = Map.<String, Object>of("id", 1, "name", "Ada", "age", 33);
        var bob = Map.<String, Object>of("id", 2, "name", "Bob", "age", 41);
        var renamed = List.of(Map.of("id", 1, "name", "Ada L."), Map.of("id", 2, "name", "Bob L."));

        assertEquals(List.of(Map.of("id", 1, "name", "Ada L.", "age", 33), Map.of("id", 2, "name", "Bob L.", "age", 41)),
                completeFromApplicationWithIds(renamed, List.of(bob, ada)));
        // After Ada was removed, the other data have numbered Bob again. The number and the name say something different.
        assertThrows(ResponseException.class, () -> completeFromApplicationWithIds(List.of(Map.of("id", 1, "name", "Bob")), List.of(ada, bob)));
        // Dana has another ID than Ada, so she is not a renamed Ada.
        var persons = List.of(Map.of("id", "a-1", "name", "Ada", "age", 33));
        assertThrows(ResponseException.class, () -> completeFromApplicationWithIds(List.of(Map.of("id", "c-3", "name", "Dana")), persons));
        // The IDs can also have nothing to do with those of the process data, which the row of Ada shows.
        assertEquals(persons, completeFromApplicationWithIds(List.of(Map.of("id", "c-3", "name", "Ada")), persons));
        assertEquals(List.of(persons.getFirst(), Map.of("id", "b-2", "name", "Bob L.", "age", 41)),
                completeFromApplicationWithIds(List.of(Map.of("id", "c-3", "name", "Ada"), Map.of("id", "d-4", "name", "Bob L.")),
                        List.of(persons.getFirst(), Map.of("id", "b-2", "name", "Bob", "age", 41))));
    }

    private Object completeFromApplicationWithIds(List<?> applicants, List<?> members) throws Exception {
        return complete(ListRowTestSupport.computedMembersList("$.application.persons.map(person => ({id: person.id, values: {memberName: person.name}}))"),
                Map.of("application", Map.of("persons", applicants), "members", members)).getProcessData().get("members");
    }

    private Object completeMembers(String code, List<?> members) throws Exception {
        return complete(ListRowTestSupport.computedMembersList(code), Map.of("members", members)).getProcessData().get("members");
    }

    @Test
    void computedRowsFromOtherDataKeepTheirPlaceIfTheyShowNothingElse() throws Exception {
        var processData = Map.<String, Object>of("levels", List.of("Kasse", "Vorstand"), "members", ListRowTestSupport.PROCESS_DATA.get("members"),
                "application", Map.of("members", List.of(Map.of("role", "Kasse"), Map.of("role", "Vorstand"))));
        for (var code : List.of(
                "$.levels.map(level => ({memberRole: level}))",
                "[...$.levels].sort().map(level => ({memberRole: level}))",
                "[{memberRole: 'Kasse'}, {memberRole: 'Vorstand'}]",
                "$.application.members.map(member => ({memberRole: member.role}))")) {
            var roles = ListRowTestSupport.rolesList();
            roles.setDisabled(true);
            roles.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
            assertEquals(List.of(Map.of("name", "Ada", "age", 33, "role", "Kasse"), Map.of("name", "Bob", "age", 41, "role", "Vorstand")),
                    complete(roles, processData).getProcessData().get("members"), code);
        }

        // The returned IDs show the original rows, also if they are random ones.
        var ada = Map.<String, Object>of("id", UUID.randomUUID().toString(), "name", "Ada");
        var bob = Map.<String, Object>of("id", UUID.randomUUID().toString(), "name", "Bob");
        var roles = ListRowTestSupport.rolesList();
        roles.setDisabled(true);
        roles.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("$.order.map(id => ({id, values: {memberRole: 'Rolle von ' + id}}))")));
        assertEquals(List.of(Map.of("id", bob.get("id"), "name", "Bob", "role", "Rolle von " + bob.get("id")), Map.of("id", ada.get("id"), "name", "Ada", "role", "Rolle von " + ada.get("id"))),
                complete(roles, Map.of("order", List.of(bob.get("id"), ada.get("id")), "members", List.of(ada, bob))).getProcessData().get("members"));
    }

    @Test
    void computedRowsInTheOrderOfOtherDataKeepTheirOtherData() throws Exception {
        var processData = Map.<String, Object>of("order", List.of("Bob", "Ada"), "members", ListRowTestSupport.PROCESS_DATA.get("members"));
        for (var code : List.of(
                "$.order.map(name => ({memberName: $.members.find(member => member.name === name).name}))",
                "$.order.map(name => ({memberName: $.members.map(member => member.name).find(other => other === name)}))",
                "$.order.filter(name => $.members.map(member => member.name).includes(name)).map(name => ({memberName: name}))")) {
            assertEquals(List.of(Map.of("name", "Bob", "age", 41), Map.of("name", "Ada", "age", 33)),
                    complete(ListRowTestSupport.computedMembersList(code), processData).getProcessData().get("members"), code);
        }
    }

    @Test
    void computedRowsInTheOrderOfOtherDataNeverGetTheDataOfSomeoneElse() {
        var processData = Map.<String, Object>of("order", List.of("Bob", "Ada"), "members", ListRowTestSupport.PROCESS_DATA.get("members"));
        for (var code : List.of(
                "$.order.map(name => ({memberName: $.members.find(member => member.name === name).name.toUpperCase()}))",
                "$.order.map(name => $.members.find(member => member.name === name)).map(member => ({memberName: member.name + ' (Mitglied)'}))",
                "const rows = []; for (const name of $.order) { rows.push({memberName: 'Mitglied ' + $.members.find(member => member.name === name).name}); } rows",
                "$.order.map((name, index) => ({memberName: [...$.members].reverse()[index].name + '!'}))",
                "$.members.map((member, index) => ({memberName: [...$.members].reverse()[index].name + '!'}))",
                "$.members.map((member, index) => $.members.find(other => other.name === $.order[index])).map(member => ({memberName: member.name + '!'}))",
                "const rows = []; for (const member of $.members) { rows.push({memberName: $.members.find(other => other.name === $.order[rows.length]).name + '!'}); } rows",
                "$.members.map(member => ({memberName: member.name + '!'})).reverse()",
                "$.members.map(member => ({memberName: '(' + member.name})).reverse().map(member => ({memberName: member.memberName + ')'}))",
                "$.members.map(member => member.name === 'Ada' ? 1 : 0).map(index => ({memberName: $.members[index].name + '!'}))",
                // These functions move rows that they have stored in a variable or grouped before.
                "const list = $.members; const rows = []; rows.push(...[...list].reverse().map(member => ({memberName: member.name + '!'}))); rows",
                "const list = [...$.members]; const rows = []; while (list.length) { rows.push({memberName: list.pop().name + '!'}); } rows",
                "$.order.map(name => $.members.filter(member => member.name === name)).map(group => group.sort()).flat().map(member => ({memberName: member.name + '!'}))")) {
            assertThrows(ResponseException.class, () -> complete(ListRowTestSupport.computedMembersList(code), processData), code);
        }
    }

    @Test
    void computedRowsKeepTheirPlaceHoweverTheComputationIsWritten() throws Exception {
        var processData = Map.<String, Object>of("cities", List.of(Map.of("id", 7, "name", "Musterstadt")), "members", List.of(
                Map.of("id", 1, "name", "Ada", "geburtsort", "Ulm", "cityId", 7, "age", 33),
                Map.of("id", 2, "name", "Bob", "geburtsort", "Bonn", "cityId", 7, "age", 41)));
        for (var code : List.of(
                "$.members.map(member => ({memberName: 'geboren in ' + member.geburtsort}))",
                "$.members.map(member => ({memberName: member.name[0]}))",
                "$.members.map(member => ({memberName: [member.name, member.geburtsort].filter(Boolean).join(', ')}))",
                "$.members.map(member => ({memberName: $.cities.find(city => city.id === member.cityId).name}))",
                "$.members.map((member, index) => ({id: index, values: {memberName: member.name + '!'}}))",
                "$.members.map((member, index) => ({id: 'row-' + index, values: {memberName: member.name + '!'}}))",
                "// Sort later\nconst members = $.members || []; members.map(member => ({memberName: member.name + '!'}))",
                "(() => { return $.members.map(member => ({memberName: member.name + '!'})); })()",
                "const rows = []; for (const member of $.members) { rows.push({memberName: member.name + '!'}); } rows",
                // These functions change the values of one row and not the rows.
                "$.members.map(member => ({memberName: member.geburtsort.split('').reverse().join('')}))",
                "const rows = []; for (const member of $.members) { rows.push({memberName: member.geburtsort.split('').reverse().join('')}); } rows",
                "$.members.map(member => ({memberName: member.geburtsort.split('').sort().join(', ')}))",
                "$.members.map(member => ({memberName: [...member.geburtsort].filter(letter => letter !== 'n').join('')}))",
                "[...$.members].map(member => ({memberName: member.name.slice(0, 1)}))",
                "Object.values($).find(value => value[0].age).map(member => ({memberName: member.name + '!'}))")) {
            var members = assertInstanceOf(List.class, complete(ListRowTestSupport.computedMembersList(code), processData).getProcessData().get("members"));
            assertEquals(List.of(33, 41), members.stream().map(member -> ((Map<?, ?>) member).get("age")).toList(), code);
        }
    }

    @Test
    void computedRowsDoNotGetTheDataOfOtherRowsBecauseOfNumbersOrHiddenFields() throws Exception {
        var members = List.of(Map.of("id", 1, "name", "Ada", "age", 33), Map.of("id", 2, "name", "Bob", "age", 41), Map.of("id", 3, "name", "Cem", "age", 52));
        assertEquals(members.subList(1, 3), complete(ListRowTestSupport.computedMembersList(
                "$.members.filter(member => member.age > 40).map((member, index) => ({id: index + 1, values: {memberName: member.name}}))"),
                Map.of("members", members)).getProcessData().get("members"));
        assertAmbiguousRows("$.members.filter(member => member.age > 40).map((member, index) => ({id: index + 1, values: {memberName: member.name + '!'}}))", members);
        assertAmbiguousRows("[$.members[0].name, 'Dana'].map((name, index) => ({id: index + 1, values: {memberName: name}}))", members);

        // Dana shares the type with Ada. The name is hidden for the company, which must not hide the difference.
        var type = new TextInputElement();
        type.setId("memberType");
        type.setDestinationKey("type");
        var name = new TextInputElement();
        name.setId("memberName");
        name.setDestinationKey("name");
        name.setVisibility(new ElementVisibilityFunctions().setJavascriptCode(JavascriptCode.of("ctx.effectiveValues.memberType === 'Person'")));
        var list = ListRowTestSupport.computedMembersList("$.application.persons.map(person => ({memberType: person.type, memberName: person.name}))");
        list.setChildren(List.of(type, name));
        assertThrows(ResponseException.class, () -> complete(list, Map.of(
                "application", Map.of("persons", List.of(Map.of("type", "Firma"), Map.of("type", "Person", "name", "Dana"))),
                "members", List.of(Map.of("type", "Person", "name", "Ada", "age", 33), Map.of("type", "Firma", "age", 41)))));
    }

    @Test
    void computedRowsThatReadAnotherListInTheFormFollowItsRows() throws Exception {
        var roles = ListRowTestSupport.rolesList();
        roles.setDisabled(true);
        roles.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "(ctx.effectiveValues.membersList || []).map(row => ({memberRole: 'Rolle von ' + row.values.memberName}))")));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), roles), null), ListRowTestSupport.PROCESS_DATA);
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1, -1, 0), "memberName", "Dana"));

        assertEquals(List.of(Map.of("name", "Bob", "age", 41, "role", "Rolle von Bob"), Map.of("name", "Dana", "role", "Rolle von Dana"),
                        Map.of("name", "Ada", "age", 33, "role", "Rolle von Ada")),
                node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members"));
    }

    @Test
    void computedRowsFromElsewhereOnlyFollowTheirPositionUntilSomeoneMovesTheRows() throws Exception {
        var roles = ListRowTestSupport.rolesList();
        roles.setDisabled(true);
        // Sorting other data moves no rows of the array.
        roles.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("['Vorstand', 'Kasse'].sort().map(role => ({memberRole: role}))")));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), roles), null), ListRowTestSupport.PROCESS_DATA);
        var inputs = node.getStaffTaskView(context).data();

        assertEquals(List.of(Map.of("name", "Ada", "age", 33, "role", "Kasse"), Map.of("name", "Bob", "age", 41, "role", "Vorstand")),
                node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members"));

        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1, 0), "memberName", ""));
        assertNotNull(rejectedStates(context, inputs).get("rolesList").getError());
    }

    @Test
    void computedColumnsOfNestedListsStayInTheirRow() throws Exception {
        var total = new TextInputElement();
        total.setId("itemTotal");
        total.setDestinationKey("total");
        var items = new ReplicatingContainerLayoutElement();
        items.setId("orderItems");
        items.setDestinationKey("items");
        items.setChildren(List.of(total));
        var orders = ListRowTestSupport.computedMembersList(
                "$.orders.map(order => ({orderItems: order.items.map(item => ({itemTotal: String(item.quantity * 10)}))}))");
        orders.setDestinationKey("orders");
        orders.setChildren(List.of(items));

        // Another item had the same total before.
        var completed = complete(orders, Map.of("orders", List.of(Map.of("number", 1, "items",
                List.of(Map.of("quantity", 3, "total", "20"), Map.of("quantity", 2, "total", "30"))))));

        assertEquals(List.of(Map.of("number", 1, "items", List.of(Map.of("quantity", 3, "total", "30"), Map.of("quantity", 2, "total", "20")))),
                completed.getProcessData().get("orders"));
    }

    @Test
    void computedListsFollowTheChangesOfAnotherListForTheSameData() throws Exception {
        var greetings = "$.members.map(member => ({memberLabel: 'Hallo ' + member.name}))";
        var ada = Map.of("name", "Ada", "age", 33, "label", "Hallo Ada");
        var bob = Map.of("name", "Bob", "age", 41, "label", "Hallo Bob");
        var dana = Map.of("name", "Dana", "label", "Hallo Dana");
        var eve = Map.of("name", "Eve", "label", "Hallo Eve");

        assertEquals(List.of(ada, bob), completeWithLabels(greetings, List.of("Ada", "Bob")));
        assertEquals(List.of(bob, dana, eve, Map.of("name", "Ada L.", "age", 33, "label", "Hallo Ada L.")),
                completeWithLabels(greetings, List.of("Bob", "Dana", "Eve", "Ada L.")));
        assertEquals(List.of(bob, dana), completeWithLabels(greetings, List.of("Bob", "Dana")));

        // Rows that the computation leaves out get no value, and no other row gets theirs.
        var filtered = "$.members.filter(member => member.name !== 'Dana').map(member => ({labelName: member.name, memberLabel: 'Hallo ' + member.name}))";
        assertEquals(List.of(Map.of("name", "Dana"), eve, Map.of("name", "Ada L.", "age", 33, "label", "Hallo Ada L.")),
                completeWithLabels(filtered, List.of("Dana", "Eve", "Ada L.")));
        // Nothing shows which greeting belongs to which member.
        assertThrows(ResponseException.class, () -> completeWithLabels("[...$.members].reverse().map(member => ({memberLabel: 'Hallo ' + member.name}))",
                List.of("Ada", "Bob")));
    }

    /** Changes the names in a list and adds a list after it that computes a label for each member. */
    private Object completeWithLabels(String code, List<String> names) throws Exception {
        var label = new TextInputElement();
        label.setId("memberLabel");
        label.setDestinationKey("label");
        var labelName = new TextInputElement();
        labelName.setId("labelName");
        labelName.setDestinationKey("name");
        var labels = ListRowTestSupport.computedMembersList(code);
        labels.setId("labelsList");
        labels.setChildren(code.contains("labelName") ? List.of(labelName, label) : List.of(label));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), labels), null), ListRowTestSupport.PROCESS_DATA);
        var inputs = node.getStaffTaskView(context).data();
        var positions = names.stream().map(name -> name.startsWith("Ada") ? 0 : name.equals("Bob") ? 1 : -1).toList();
        var rows = ListRowTestSupport.arrange(inputs, "membersList", positions, "memberName", "");
        for (var index = 0; index < names.size(); index++) {
            rows.get(index).getValues().putLiteral("memberName", names.get(index));
        }
        return node.onEventFromStaffTaskView(context, inputs.putLiteral("membersList", rows), "complete").orElseThrow().getProcessData().get("members");
    }

    @Test
    void computedRowsThatWereReadBeforeAnotherListChangedThemStayWithTheirRow() throws Exception {
        var label = new TextInputElement();
        label.setId("memberLabel");
        label.setDestinationKey("label");
        var labels = ListRowTestSupport.computedMembersList("$.members.map(member => ({memberLabel: 'Alter: ' + member.age}))");
        labels.setId("labelsList");
        labels.setChildren(List.of(label));
        var context = staffContext(configuration(List.of(labels, ListRowTestSupport.membersList()), null), ListRowTestSupport.PROCESS_DATA);
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1, 0), "memberName", ""));

        assertEquals(List.of(Map.of("name", "Bob", "age", 41, "label", "Alter: 41"), Map.of("name", "Ada", "age", 33, "label", "Alter: 33")),
                node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members"));
    }

    @Test
    void aSummaryDoesNotDecideTheRowsOfAListThatPeopleCanEdit() throws Exception {
        var shownName = new TextInputElement();
        shownName.setId("shownName");
        shownName.setDestinationKey("name");
        var shownMembers = new ReplicatingContainerLayoutElement();
        shownMembers.setId("shownMembers");
        shownMembers.setDestinationKey("members");
        shownMembers.setChildren(List.of(shownName));
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(shownMembers));
        var context = staffContext(configuration(List.of(summary, ListRowTestSupport.membersList()), null), ListRowTestSupport.PROCESS_DATA);
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1, -1), "memberName", "Dana"));

        assertEquals(List.of(Map.of("name", "Bob", "age", 41), Map.of("name", "Dana")),
                node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members"));
    }

    @Test
    void aNewRowStaysIfTheOtherListForTheSameArrayDoesNotHaveIt() throws Exception {
        var shownMembers = ListRowTestSupport.membersList();
        shownMembers.setId("shownMembers");
        shownMembers.getChildren().getFirst().setId("shownName");
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(shownMembers));
        var withoutOwnKey = ListRowTestSupport.membersList();
        withoutOwnKey.setDestinationKey(null);
        ((TextInputElement) withoutOwnKey.getChildren().getFirst()).setDestinationKey("members[*].name");

        for (var lists : List.<List<BaseFormElement>>of(
                List.of(ListRowTestSupport.membersList(), ListRowTestSupport.rolesList()),
                List.of(withoutOwnKey, ListRowTestSupport.rolesList()),
                List.of(ListRowTestSupport.membersList(), summary),
                List.of(summary, ListRowTestSupport.membersList()))) {
            var context = staffContext(configuration(lists, null), ListRowTestSupport.PROCESS_DATA);
            var inputs = node.getStaffTaskView(context).data();
            inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(0, 1, -1), "memberName", "Dana"));

            assertEquals(List.of(Map.of("name", "Ada", "age", 33), Map.of("name", "Bob", "age", 41), Map.of("name", "Dana")),
                    withoutNulls(node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members")));
        }
    }

    @Test
    void aSummaryDoesNotDecideTheRowsOfAComputedList() throws Exception {
        var shownMembers = ListRowTestSupport.membersList();
        shownMembers.setId("shownMembers");
        shownMembers.getChildren().getFirst().setId("shownName");
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(shownMembers));
        var computed = ListRowTestSupport.computedMembersList("$.members.filter(member => member.age > 40).map(member => ({memberName: member.name}))");

        for (var elements : List.of(List.of(summary, computed), List.of(computed, summary))) {
            var context = staffContext(configuration(elements, null), ListRowTestSupport.PROCESS_DATA);
            assertEquals(List.of(Map.of("name", "Bob", "age", 41)),
                    node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow().getProcessData().get("members"));
        }
    }

    /** Fields that nobody has filled in are stored without a value. */
    private static List<Map<?, ?>> withoutNulls(Object rows) {
        return ((List<?>) rows).stream().<Map<?, ?>>map(row -> {
            var values = new HashMap<>((Map<?, ?>) row);
            values.values().removeIf(Objects::isNull);
            return values;
        }).toList();
    }

    @Test
    void rowsThatShowAnotherArrayInASummaryDoNotMixItsItems() throws Exception {
        var name = new TextInputElement();
        name.setId("memberName");
        name.setDestinationKey("members[*].name");
        var title = new TextInputElement();
        title.setId("jobTitle");
        title.setDestinationKey("jobs[*].title");
        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(title));
        var list = new ReplicatingContainerLayoutElement();
        list.setId("membersList");
        list.setChildren(List.of(name, summary));
        var bakery = Map.of("title", "Bäckerei", "place", "Musterstadt");
        var school = Map.of("title", "Schule", "place", "Neustadt");
        var context = staffContext(configuration(List.of(list), null), Map.of("members", List.of(Map.of("name", "Ada"), Map.of("name", "Bob")), "jobs", List.of(bakery, school)));
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1), "memberName", ""));

        var processData = node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData();
        assertEquals(List.of(Map.of("name", "Bob")), processData.get("members"));
        assertEquals(List.of(school), processData.get("jobs"));
    }

    @Test
    void rowsCanBeRemovedInTheFirstListIfOnlyComputedOrHiddenFieldsDifferInTheSecond() throws Exception {
        var greeting = new TextInputElement();
        greeting.setId("greeting");
        greeting.setDestinationKey("greeting");
        greeting.setDisabled(true);
        greeting.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("'Hallo'")));
        var hidden = new TextInputElement();
        hidden.setId("hiddenNote");
        hidden.setDestinationKey("note");
        hidden.setVisibility(ElementVisibilityFunctions.of(new NoCodeProcessDataReference("showNote")));
        var age = new TextInputElement();
        age.setId("ageAsText");
        age.setDestinationKey("age");
        var roles = ListRowTestSupport.rolesList();
        roles.setChildren(List.of(roles.getChildren().getFirst(), greeting, hidden, age));
        var context = staffContext(configuration(List.of(ListRowTestSupport.membersList(), roles), null), Map.of("showNote", false, "members", List.of(
                Map.of("name", "Ada", "age", 33, "role", "Kasse", "note", "Vertraulich"), Map.of("name", "Bob", "age", 41, "role", "Vorstand", "note", "Vertraulich"))));
        var inputs = node.getStaffTaskView(context).data();
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", List.of(1), "memberName", ""));

        assertEquals(List.of(Map.of("name", "Bob", "age", "41", "role", "Vorstand", "note", "Vertraulich", "greeting", "Hallo")),
                node.onEventFromStaffTaskView(context, inputs.clone(), "complete").orElseThrow().getProcessData().get("members"));

        ReplicatingContainerLayoutElement._formatValue(inputs.getLiteral("rolesList")).getFirst().getValues().putLiteral("ageAsText", "34");
        assertNotNull(rejectedStates(context, inputs).get("rolesList").getError());
    }

    @Test
    void aNestedListThatNobodyCanEditDoesNotDecideTheRows() throws Exception {
        var names = ListRowTestSupport.membersListWithPets();
        ((ReplicatingContainerLayoutElement) names.getChildren().getLast()).setDisabled(true);
        var chip = new TextInputElement();
        chip.setId("petChip");
        chip.setDestinationKey("chip");
        var chips = new ReplicatingContainerLayoutElement();
        chips.setId("chipsList");
        chips.setDestinationKey("pets");
        chips.setChildren(List.of(chip));
        var roles = ListRowTestSupport.rolesList();
        roles.setChildren(List.of(chips));
        var context = staffContext(configuration(List.of(names, roles), null), Map.of("members", List.of(
                Map.of("name", "Ada", "pets", List.of(Map.of("name", "Mia", "chip", "1"), Map.of("name", "Rex", "chip", "2"))))));
        var inputs = node.getStaffTaskView(context).data();
        var ada = ReplicatingContainerLayoutElement._formatValue(inputs.getLiteral("rolesList")).getFirst().getValues();
        ada.putLiteral("chipsList", ListRowTestSupport.arrange(ada, "chipsList", List.of(1, -1), "petChip", "3"));

        assertEquals(List.of(Map.of("name", "Ada", "pets", List.of(Map.of("name", "Rex", "chip", "2"), Map.of("chip", "3")))),
                node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members"));
    }

    private Object completeNamesAndRoles(List<Integer> names, List<Integer> roles) throws Exception {
        return completeNamesAndRoles(ListRowTestSupport.membersList(), names, roles, null);
    }

    private void assertConflictingRows(List<Integer> names, List<Integer> roles) {
        assertConflictingRows(names, roles, null);
    }

    private void assertConflictingRows(List<Integer> names, List<Integer> roles, String firstRole) {
        var list = ListRowTestSupport.membersList();
        list.setLabel("Namen");
        var error = assertThrows(ResponseException.class, () -> completeNamesAndRoles(list, names, roles, firstRole));
        var states = assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates();
        assertTrue(states.get("rolesList").getError().startsWith("Diese Liste und die Liste „Namen“"));
        assertNull(states.get("membersList").getError());
    }

    private Object completeNamesAndRoles(ReplicatingContainerLayoutElement namesList, List<Integer> names, List<Integer> roles, String firstRole) throws Exception {
        var context = staffContext(configuration(List.of(namesList, ListRowTestSupport.rolesList()), null), Map.of("members", List.of(
                Map.of("name", "Ada", "age", 33, "role", "Kasse"), Map.of("name", "Bob", "age", 41, "role", "Vorstand"))));
        var inputs = node.getStaffTaskView(context).data();
        if (firstRole != null) {
            ReplicatingContainerLayoutElement._formatValue(inputs.getLiteral("rolesList")).getFirst().getValues().putLiteral("memberRole", firstRole);
        }
        inputs.putLiteral("membersList", ListRowTestSupport.arrange(inputs, "membersList", names, "memberName", "Dana"))
                .putLiteral("rolesList", ListRowTestSupport.arrange(inputs, "rolesList", roles, "memberRole", "Vorsitz"));
        return node.onEventFromStaffTaskView(context, inputs, "complete").orElseThrow().getProcessData().get("members");
    }

    private ComputedElementStates rejectedStates(ProcessNodeExecutionContextUIStaff<DataChangeActionNodeV1Config> context, AuthoredElementValues inputs) {
        var error = assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context, inputs, "complete"));
        return assertInstanceOf(DerivedRuntimeElementData.class, error.getDetails()).getElementStates();
    }

    private ProcessNodeExecutionResultTaskCompleted complete(BaseFormElement list, Map<String, Object> processData) throws Exception {
        var context = staffContext(configuration(List.of(list), null), processData);
        return assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.onEventFromStaffTaskView(context, node.getStaffTaskView(context).data(), "complete").orElseThrow());
    }

    private static ProcessNodeExecutionContextUIStaff<DataChangeActionNodeV1Config> draftContext(AuthoredElementValues configuration,
                                                                                                 AuthoredElementValues draft,
                                                                                                 Map<String, Object> processData) throws Exception {
        return new ProcessNodeExecutionContextUIStaff<>(logger(), processNode(configuration), processInstance("process-owner"),
                task(77L, Map.of(ProcessNodeDefinition.STAFF_TASK_VIEW_DATA_RUNTIME_KEY, draft), Map.of(), processData),
                null, user("staff-1"), nodeConfiguration(configuration), currentProcessData(processData));
    }

    private static AuthoredElementValues configuration() {
        return configuration(null);
    }

    private static AuthoredElementValues configuration(String taskDescription) {
        return configuration("applicant.name", taskDescription);
    }

    private static AuthoredElementValues configuration(String destinationKey, String taskDescription) {
        var valueField = new TextInputElement();
        valueField.setId("applicantName");
        valueField.setLabel("Name");
        valueField.setDestinationKey(destinationKey);

        return configuration(List.of(valueField), taskDescription);
    }

    private static AuthoredElementValues configuration(List<? extends BaseFormElement> children, String taskDescription) {
        var contentRoot = new GroupLayoutElement();
        contentRoot.setId("data-change-root");
        contentRoot.setChildren(new java.util.ArrayList<BaseFormElement>(children));

        var configuration = new AuthoredElementValues();
        configuration.putLiteral("data_definition", contentRoot);
        configuration.putLiteral("assignment_context", assignmentContext());
        if (taskDescription != null) {
            configuration.putLiteral("task_description", taskDescription);
        }

        return configuration;
    }

    private static ProcessNodeExecutionContextUIStaff<DataChangeActionNodeV1Config> staffContext(
            AuthoredElementValues configuration, Map<String, Object> processData) throws ElementDataConversionException {
        return new ProcessNodeExecutionContextUIStaff<>(
                logger(), processNode(configuration), processInstance("process-owner"),
                task(77L, Map.of(), Map.of(), processData), null, user("staff-1"),
                nodeConfiguration(configuration), currentProcessData(processData)
        );
    }

    private static AuthoredElementValues configurationWithTemporalFields() {
        var contentRoot = new GroupLayoutElement();
        contentRoot.setId("data-change-root");

        var dateField = new DateInputElement();
        dateField.setId("dateField");
        dateField.setLabel("Datum");
        dateField.setDestinationKey("date");

        var dateTimeField = new DateTimeInputElement();
        dateTimeField.setId("dateTimeField");
        dateTimeField.setLabel("Datum und Uhrzeit");
        dateTimeField.setDestinationKey("datetime");

        contentRoot.setChildren(List.of(dateField, dateTimeField));

        var configuration = new AuthoredElementValues();
        configuration.putLiteral("data_definition", contentRoot);
        configuration.putLiteral("assignment_context", assignmentContext());
        return configuration;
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
                .setName("Daten ändern")
                .setDataKey("dataChangeNode")
                .setProcessNodeDefinitionKey("de.aivot.core.data_change")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(configuration)
                .setOutputMappings(Map.of());
    }

    private static DataChangeActionNodeV1Config nodeConfiguration(AuthoredElementValues configuration)
            throws ElementDataConversionException {
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("data_definition", configuration.getLiteral("data_definition"));
        effectiveValues.put("task_description", configuration.getLiteral("task_description"));
        var assignment = (AssignmentContextInputElementValue) configuration.getLiteral("assignment_context");
        effectiveValues.put(AssignmentContextPreset.selectionId("assignment_context"), assignment.getDomainAndUserSelection());
        effectiveValues.put(AssignmentContextPreset.generalId("assignment_context"), assignment.getGeneralAssigneePreference());
        return ElementPOJOMapper.mapToPOJO(effectiveValues, DataChangeActionNodeV1Config.class);
    }

    private static ProcessExecutionData currentProcessData(Map<String, Object> processData) {
        return new ProcessExecutionData().addProcessData(processData);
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
