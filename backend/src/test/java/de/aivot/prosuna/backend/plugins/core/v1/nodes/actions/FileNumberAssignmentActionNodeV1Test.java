package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperator;
import de.aivot.prosuna.backend.nocode.models.NoCodeProcessDataReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.providers.NoCodeOperatorsProvider;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeAndOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.FileNumberGeneratorService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FileNumberAssignmentActionNodeV1Test {
    private final AssignmentContextAssigneeResolverService resolver = mock(AssignmentContextAssigneeResolverService.class);
    private final FileNumberGeneratorService generator = mock(FileNumberGeneratorService.class);
    private final FileNumberAssignmentActionNodeV1 node = new FileNumberAssignmentActionNodeV1(resolver, generator,
            derivationService(), new ElementDataTransformService(), new AuthoredInputValueService(JsonMapperTestUtils.createMapper()));

    @Test
    void existingModeAssignsTheTrimmedFileNumberViaTheOutputPort() throws Exception {
        var config = config("existing");
        config.existingFileNumber = "  32.1-0815/2026 ";

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(initContext(config)));

        assertEquals("output", result.getViaPort());
        assertEquals("32.1-0815/2026", result.getAssignedFileNumber());
        assertEquals(Map.of("fileNumber", "32.1-0815/2026"), result.getNodeData());
        assertEquals(Map.of("case", "data"), result.getProcessData());
        assertEquals(node.getOutputs().stream().map(ProcessNodeOutput::key).toList(),
                List.copyOf(result.getNodeData().keySet()));
        verifyNoInteractions(generator, resolver);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \t"})
    void existingModeFailsWithoutAValue(String value) {
        var config = config("existing");
        config.existingFileNumber = value;

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(initContext(config)));
    }

    @Test
    void existingModeRejectsFileNumbersLongerThanTheStorageLimit() throws Exception {
        var config = config("existing");
        config.existingFileNumber = "A".repeat(96);
        assertEquals("A".repeat(96),
                ((ProcessNodeExecutionResultTaskCompleted) node.init(initContext(config))).getAssignedFileNumber());

        config.existingFileNumber = "A".repeat(97);
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(initContext(config)));
    }

    @Test
    void automaticModeAssignsTheGeneratedFileNumber() throws Exception {
        when(generator.generateFileNumber("AZ-%YYYY-%I(4)")).thenReturn("AZ-2026-0042");
        var config = config(null);

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(initContext(config)));

        assertEquals("output", result.getViaPort());
        assertEquals("AZ-2026-0042", result.getAssignedFileNumber());
        assertEquals(Map.of("fileNumber", "AZ-2026-0042"), result.getNodeData());
        assertEquals(Map.of("case", "data"), result.getProcessData());
    }

    @Test
    void automaticModeReportsGeneratorErrorsAsInvalidConfiguration() throws Exception {
        when(generator.generateFileNumber(anyString()))
                .thenThrow(ResponseException.conflict("Der Zähler für dieses Kennungsmuster ist ausgeschöpft."));

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(initContext(config("automatic"))));
        assertEquals("Der Zähler für dieses Kennungsmuster ist ausgeschöpft.", error.getMessage());

        var withoutTemplate = config("automatic");
        withoutTemplate.template = null;
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext(withoutTemplate)));
    }

    @Test
    void automaticModeGeneratesUuidsWithoutACounter() throws Exception {
        var config = config("automatic");
        config.generation = "uuid";

        var result = (ProcessNodeExecutionResultTaskCompleted) node.init(initContext(config));

        assertTrue(result.getAssignedFileNumber().matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}"),
                result.getAssignedFileNumber());
        verifyNoInteractions(generator);
    }

    @Test
    void automaticModeGeneratesSerialFileNumbers() throws Exception {
        when(generator.generateSerialFileNumber()).thenReturn("42");
        var config = config("automatic");
        config.generation = "serial";

        var result = (ProcessNodeExecutionResultTaskCompleted) node.init(initContext(config));

        assertEquals("42", result.getAssignedFileNumber());
        assertEquals(Map.of("fileNumber", "42"), result.getNodeData());
    }

    @Test
    void unknownGenerationIsAnInvalidConfiguration() {
        var config = config("automatic");
        config.generation = "random";

        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext(config)));
        assertEquals(Map.of("generation", List.of("Wählen Sie unter „Generierungslogik“ „UUID“, „Seriell fortlaufend“ oder „Formatvorlage“.")),
                node.validateConfiguration(validationContext(config)));
        verifyNoInteractions(generator);
    }

    @Test
    void manualModeAssignsATaskWithTheProcessingDeadline() throws Exception {
        var config = config("manual");
        when(resolver.resolveAssignee(eq(42), eq(3), eq(99L), eq(12), eq(17L), isNull(), eq("owner"),
                same(config.assignmentContext), eq(List.of("process_instance.edit_task")))).thenReturn(Optional.of("clerk"));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskAssigned.class, node.init(initContext(config)));

        assertEquals("clerk", result.getAssignedUserId());
        assertEquals("processing", result.getNewDeadlineKey());
        assertEquals(Map.of("case", "data"), result.getProcessData());
        assertEquals(Map.of(), result.getNodeData());
        verifyNoInteractions(generator);
    }

    @Test
    void manualModeFailsWhenNobodyCanBeAssigned() {
        when(resolver.resolveAssignee(anyInt(), anyInt(), anyLong(), anyInt(), anyLong(), nullable(Long.class),
                nullable(String.class), any(), anyList())).thenReturn(Optional.empty());

        assertThrows(ProcessNodeExecutionExceptionInvalidAssignment.class, () -> node.init(initContext(config("manual"))));
    }

    @Test
    void unknownModeIsAnInvalidConfiguration() {
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext(config("unknown"))));
        assertEquals(Map.of("mode", List.of("Wählen Sie unter „Art der Vergabe“ „Bestehendes Aktenzeichen verwenden“, „Automatisch vergeben“ oder „Manuell vergeben“.")),
                node.validateConfiguration(validationContext(config("unknown"))));
    }

    @Test
    void staffTaskViewAsksForTheFileNumber() throws Exception {
        var view = node.getStaffTaskView(staffContext(config("manual")));

        var field = assertInstanceOf(TextInputElement.class, ((GroupLayoutElement) view.layout()).getChildren().getFirst());
        assertEquals("fileNumber", field.getId());
        assertEquals("Aktenzeichen", field.getLabel());
        assertEquals(true, field.getRequired());
        assertEquals(96, field.getMaxCharacters());
        assertEquals(List.of("assign"), view.events().stream().map(event -> event.event()).toList());
    }

    @Test
    void staffEventCompletesWithTheEnteredFileNumberAndTheActingUser() throws Exception {
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.onEventFromStaffTaskView(
                staffContext(config("manual")), new AuthoredElementValues().putLiteral("fileNumber", " AZ 7/26 "), "assign")
                .orElseThrow());

        assertEquals("output", result.getViaPort());
        assertEquals("AZ 7/26", result.getAssignedFileNumber());
        assertEquals(Map.of("fileNumber", "AZ 7/26", "processedByUserId", "clerk"), result.getNodeData());
        assertEquals(Map.of("case", "data"), result.getProcessData());
    }

    @Test
    void staffEventRejectsMissingOrTooLongValuesAndUnknownEvents() {
        var context = staffContext(config("manual"));

        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context,
                new AuthoredElementValues().putLiteral("fileNumber", " "), "assign"));
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context,
                new AuthoredElementValues().putLiteral("fileNumber", "A".repeat(97)), "assign"));
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(context,
                new AuthoredElementValues().putLiteral("fileNumber", "AZ 7/26"), "reject"));
    }

    @Test
    void manualModeWithAnIncompleteUiDefinitionFailsBeforeAssigningTheTask() {
        var config = uiDefinitionConfig();
        config.fileNumberDataKey = null;

        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(initContext(config)));
        verifyNoInteractions(resolver);
    }

    @Test
    void uiDefinitionTaskViewShowsACopyPrefilledFromProcessData() throws Exception {
        var config = uiDefinitionConfig();
        var processData = Map.<String, Object>of("antrag", Map.of("az", "AZ 7/26"));

        var view = node.getStaffTaskView(staffContext(config, processData));

        var shown = (GroupLayoutElement) ((GroupLayoutElement) view.layout()).getChildren().getFirst();
        assertEquals("az-root", shown.getId());
        assertNotSame(config.uiDefinition, shown);
        assertEquals("AZ 7/26", view.data().getLiteral("az-field"));
        assertEquals(List.of("assign"), view.events().stream().map(event -> event.event()).toList());
    }

    @Test
    void uiDefinitionEventReadsTheFileNumberFromItsDataKeyAndStoresTheProcessData() throws Exception {
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.onEventFromStaffTaskView(
                staffContext(uiDefinitionConfig(), Map.of("case", "data")),
                new AuthoredElementValues().putLiteral("az-field", " AZ 8/26 "), "assign").orElseThrow());

        assertEquals("AZ 8/26", result.getAssignedFileNumber());
        assertEquals(Map.of("fileNumber", "AZ 8/26", "processedByUserId", "clerk"), result.getNodeData());
        assertEquals("data", result.getProcessData().get("case"));
        assertEquals(Map.of("az", "AZ 8/26"), result.getProcessData().get("antrag"));
    }

    @Test
    void uiDefinitionEventEvaluatesVisibilityWithTheProcessDataInsteadOfFallingBackToTheStoredNumber() throws Exception {
        var processData = Map.<String, Object>of("zeigen", "ja", "antrag", Map.of("az", "AZ OLD"));
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.onEventFromStaffTaskView(
                staffContext(fieldShownByProcessData(), processData),
                new AuthoredElementValues().putLiteral("az-field", "AZ NEW"), "assign").orElseThrow());

        assertEquals("AZ NEW", result.getAssignedFileNumber());
        assertEquals(Map.of("az", "AZ NEW"), result.getProcessData().get("antrag"));
    }

    @Test
    void uiDefinitionEventDoesNotTakeTheFileNumberOfAHiddenFieldFromTheProcessData() {
        var processData = Map.<String, Object>of("zeigen", "nein", "antrag", Map.of("az", "AZ OLD"));
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(
                staffContext(fieldShownByProcessData(), processData),
                new AuthoredElementValues().putLiteral("az-field", "AZ NEW"), "assign"));
    }

    @Test
    void uiDefinitionEventRejectsAMissingFileNumber() {
        assertThrows(ResponseException.class, () -> node.onEventFromStaffTaskView(
                staffContext(uiDefinitionConfig(), Map.of()), new AuthoredElementValues(), "assign"));
    }

    @Test
    void validationRequiresAnInputWithTheDataKey() {
        var config = uiDefinitionConfig();
        assertNull(node.validateConfiguration(validationContext(config)));

        config.fileNumberDataKey = "antrag.andere";
        var expected = Map.of("fileNumberDataKey", List.of(
                "Die UI-Definition der Aufgabe enthält kein Eingabeelement mit dem Datenschlüssel „antrag.andere“."));
        assertEquals(expected, node.validateConfiguration(validationContext(config)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"aktenzeichen", "feldgruppe_fuer_mehrere_eintraege[*].aktenzeichen", "$.$.feldgruppe_fuer_mehrere_eintraege[*].aktenzeichen"})
    void validationReportsOneFileNumberErrorForInputsInRepeatingGroups(String dataKey) throws Exception {
        var config = uiDefinitionConfig();
        config.fileNumberDataKey = dataKey;
        var input = (TextInputElement) config.uiDefinition.getChildren().getFirst();
        input.setDestinationKey("aktenzeichen");
        var repeating = new ReplicatingContainerLayoutElement();
        repeating.setId("rows");
        repeating.setDestinationKey("feldgruppe_fuer_mehrere_eintraege");
        repeating.setChildren(List.of(input));
        config.uiDefinition.setChildren(List.of(repeating));

        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(42), new ProcessVersionEntity().setProcessVersion(3), processNode()));
        var keyInput = layout.findChild("fileNumberDataKey", ProcessDataKeyInputElement.class).orElseThrow();
        assertEquals(Boolean.FALSE, keyInput.getDisableWildCards());
        assertDoesNotThrow(() -> keyInput.performValidation(dataKey));
        assertEquals(Map.of("fileNumberDataKey", List.of(
                        "Das Eingabeelement für das Aktenzeichen darf nicht in einer Feldgruppe für mehrere Einträge liegen.")),
                node.validateConfiguration(validationContext(config)));
    }

    @Test
    void onlyTheUiDefinitionTaskViewAnnouncesProcessDataWrites() {
        var previous = ProcessNodeDefinitionMetadata.empty();
        assertSame(previous, node.getMetadata(processNode(), config("manual"), previous));
        assertTrue(node.getMetadata(processNode(), uiDefinitionConfig(), previous).forwardedProcessDataKeys().stream()
                .anyMatch(key -> key.processDataKey().equals("antrag.az")));
    }

    @Test
    void validationChecksTheTemplateOnlyInAutomaticMode() {
        var config = config("automatic");
        assertNull(node.validateConfiguration(validationContext(config)));

        config.template = "AZ-%I(3)";
        assertEquals(Map.of("template", List.of("Die Zählerbreite muss zwischen 4 und 12 Stellen liegen.")),
                node.validateConfiguration(validationContext(config)));

        config.mode = "existing";
        assertNull(node.validateConfiguration(validationContext(config)));
    }

    @Test
    void onlyTheManualModeHasADeadlineAndATaskAssignmentContext() {
        var manual = config("manual");
        assertEquals(List.of("processing"), node.getDeadlines(manual).stream().map(definition -> definition.key()).toList());
        assertEquals(Optional.of(manual.assignmentContext), node.getTaskAssignmentContext(manual));

        for (var mode : new String[]{"existing", "automatic"}) {
            assertTrue(node.getDeadlines(config(mode)).isEmpty());
            assertTrue(node.getTaskAssignmentContext(config(mode)).isEmpty());
        }
    }

    @Test
    void offersOneOutputPortForEveryConfiguration() {
        assertEquals(List.of("output"), node.getPorts(new FileNumberAssignmentActionNodeV1Config()).stream()
                .map(ProcessNodePort::key).toList());
        assertEquals(List.of("output"), node.getPorts(config("manual")).stream().map(ProcessNodePort::key).toList());
    }

    @Test
    void configurationLayoutOffersTheThreeModes() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(42), new ProcessVersionEntity().setProcessVersion(3), processNode()));

        assertEquals(List.of("existing", "automatic", "manual"), optionValues(layout.findChild("mode", SelectInputElement.class).orElseThrow()));
        assertEquals(List.of("uuid", "serial", "template"), optionValues(layout.findChild("generation", SelectInputElement.class).orElseThrow()));
        assertEquals(List.of("text", "uiDefinition"), optionValues(layout.findChild("taskView", SelectInputElement.class).orElseThrow()));
        assertEquals(List.of("mode", "existingFileNumber", "generation", "template", "taskView", "uiDefinition",
                "fileNumberDataKey", "assignmentContext"), layout.getChildren().stream().map(field -> field.getId()).toList());
        for (var fieldId : List.of("existingFileNumber", "generation", "template", "assignmentContext", "taskView",
                "uiDefinition", "fileNumberDataKey")) {
            assertNotNull(layout.findChild(fieldId).orElseThrow().getVisibility(), fieldId);
        }
    }

    @Test
    void configurationShowsOnlyTheFieldsOfTheSelectedOptions() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(42), new ProcessVersionEntity().setProcessVersion(3), processNode()));
        var fields = List.of("existingFileNumber", "generation", "template", "assignmentContext", "taskView",
                "uiDefinition", "fileNumberDataKey");

        assertEquals(List.of("generation", "template"), visibleFields(layout, fields, Map.of("mode", "automatic", "generation", "template")));
        assertEquals(List.of("generation"), visibleFields(layout, fields, Map.of("mode", "automatic", "generation", "uuid")));
        assertEquals(List.of("existingFileNumber"), visibleFields(layout, fields, Map.of("mode", "existing", "generation", "template")));
        assertEquals(List.of("assignmentContext", "taskView"), visibleFields(layout, fields, Map.of("mode", "manual", "taskView", "text")));
        assertEquals(List.of("assignmentContext", "taskView", "uiDefinition", "fileNumberDataKey"),
                visibleFields(layout, fields, Map.of("mode", "manual", "taskView", "uiDefinition")));
    }

    @Test
    void exportRemovesTheInstallationSpecificAssignmentContext() {
        var configuration = new AuthoredElementValues()
                .putLiteral("mode", "manual")
                .putLiteral("template", "AZ-%I(4)")
                .putLiteral("assignmentContext", Map.of("domainAndUserSelection", List.of()));

        var cleaned = node.cleanConfigurationForExport(configuration);

        assertFalse(cleaned.containsKey("assignmentContext"));
        assertEquals("AZ-%I(4)", cleaned.getLiteral("template"));
    }

    @Test
    void listRowsKeepTheirOtherDataWhenARowIsRemoved() throws Exception {
        var config = uiDefinitionConfig();
        config.uiDefinition.setChildren(List.of(config.uiDefinition.getChildren().getFirst(), ListRowTestSupport.membersList()));
        var context = staffContext(config, ListRowTestSupport.PROCESS_DATA);

        var inputs = ListRowTestSupport.withoutFirstRow(node.getStaffTaskView(context).data()).putLiteral("az-field", "AZ 8/26");
        var result = node.onEventFromStaffTaskView(context, inputs, "assign").orElseThrow();

        assertEquals(ListRowTestSupport.MEMBERS_WITHOUT_ADA, result.getProcessData().get("members"));
    }

    @Test
    void theTaskViewReportsConflictingRowsOfTwoListsForTheSameData() throws Exception {
        var config = uiDefinitionConfig();
        config.uiDefinition.setChildren(List.of(config.uiDefinition.getChildren().getFirst(), ListRowTestSupport.membersList(), ListRowTestSupport.rolesList()));
        var context = staffContext(config, ListRowTestSupport.PROCESS_DATA);
        var inputs = ListRowTestSupport.withAnotherRole(node.getStaffTaskView(context).data());
        var view = node.getStaffTaskView(context);

        // The controller derives like this and rejects the event before the node handles it.
        var states = derivationService().derive(new ElementDerivationRequest((BaseElement) view.layout(), inputs,
                new ElementDerivationOptions().setPrefilledValues(view.prefilledValues()), context.getCurrentProcessExecutionData())).getElementStates();

        assertTrue(states.get("rolesList").getError().startsWith("Diese Liste und eine andere Liste"));
    }

    private static List<String> visibleFields(de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement layout,
                                              List<String> fieldIds, Map<String, String> values) {
        var authored = new AuthoredElementValues();
        values.forEach(authored::putLiteral);
        var states = derivationService().derive(new ElementDerivationRequest(layout, authored, new ElementDerivationOptions()))
                .getElementStates();
        return fieldIds.stream().filter(id -> Boolean.TRUE.equals(states.get(id).getVisible())).toList();
    }

    private static List<String> optionValues(SelectInputElement field) {
        return field.getOptions().stream().map(option -> option.getValue()).toList();
    }

    private static FileNumberAssignmentActionNodeV1Config uiDefinitionConfig() {
        var field = new TextInputElement();
        field.setId("az-field");
        field.setLabel("Aktenzeichen laut Fachsystem");
        field.setDestinationKey("antrag.az");
        var uiDefinition = new GroupLayoutElement();
        uiDefinition.setId("az-root");
        uiDefinition.setChildren(List.of(field));

        var config = config("manual");
        config.taskView = "uiDefinition";
        config.uiDefinition = uiDefinition;
        config.fileNumberDataKey = "antrag.az";
        return config;
    }

    /** The file number field is only shown when the process data contains {@code zeigen = "ja"}. */
    private static FileNumberAssignmentActionNodeV1Config fieldShownByProcessData() {
        var config = uiDefinitionConfig();
        config.uiDefinition.getChildren().getFirst().setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of(
                NoCodeEqualsOperator.OPERATOR_ID, new NoCodeProcessDataReference("zeigen"), new NoCodeStaticValue("ja"))));
        return config;
    }

    private static ElementDerivationService derivationService() {
        return new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(operators())),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                new AssetSelectionValidationService(mock(AssetRepository.class))
        );
    }

    private static NoCodeOperatorsProvider operators() {
        var provider = mock(NoCodeOperatorsProvider.class);
        when(provider.getOperators()).thenReturn(new NoCodeOperator[]{new NoCodeAndOperator(), new NoCodeEqualsOperator()});
        return provider;
    }

    private static FileNumberAssignmentActionNodeV1Config config(String mode) {
        var config = new FileNumberAssignmentActionNodeV1Config();
        config.mode = mode;
        config.template = "AZ-%YYYY-%I(4)";
        config.assignmentContext = new AssignmentContextInputElementValue()
                .setDomainAndUserSelection(List.of(new DomainAndUserSelectInputElementValue("user", "clerk")));
        return config;
    }

    private static ProcessNodeConfigurationValidationContext<FileNumberAssignmentActionNodeV1Config> validationContext(
            FileNumberAssignmentActionNodeV1Config config) {
        return new ProcessNodeConfigurationValidationContext<>(processNode(), config,
                new DerivedRuntimeElementData(), ProcessNodeConfigurationValidationPhase.Authoring);
    }

    private static ProcessNodeExecutionInitContext<FileNumberAssignmentActionNodeV1Config> initContext(
            FileNumberAssignmentActionNodeV1Config config) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), processNode(),
                instance(), task(), null, new ProcessExecutionData().addProcessData(Map.of("case", "data")), config);
    }

    private static ProcessNodeExecutionContextUIStaff<FileNumberAssignmentActionNodeV1Config> staffContext(
            FileNumberAssignmentActionNodeV1Config config) {
        return staffContext(config, Map.of("case", "data"));
    }

    private static ProcessNodeExecutionContextUIStaff<FileNumberAssignmentActionNodeV1Config> staffContext(
            FileNumberAssignmentActionNodeV1Config config, Map<String, Object> processData) {
        return new ProcessNodeExecutionContextUIStaff<>(mock(ProcessNodeExecutionLogger.class), processNode(),
                instance(), task().setProcessData(processData), null, new UserEntity().setId("clerk"), config,
                new ProcessExecutionData().addProcessData(processData));
    }

    private static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity().setId(12).setProcessId(42).setProcessVersion(3);
    }

    private static ProcessInstanceEntity instance() {
        return new ProcessInstanceEntity().setId(99L).setAssignedUserId("owner");
    }

    private static ProcessInstanceTaskEntity task() {
        return new ProcessInstanceTaskEntity().setId(17L).setProcessData(Map.of("case", "data"))
                .setRuntimeData(Map.of()).setAssignedUserId("clerk");
    }
}
