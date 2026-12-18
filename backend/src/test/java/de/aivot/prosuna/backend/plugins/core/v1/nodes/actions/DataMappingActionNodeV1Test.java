package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CheckboxInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataMappingActionNodeV1Config.MappingRule;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataMappingActionNodeV1Config.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class DataMappingActionNodeV1Test {
    private final InputVariableResolver resolver = new InputVariableResolver();
    private final DataMappingActionNodeV1 definition = new DataMappingActionNodeV1(resolver);
    private final ProcessNodeEntity node = new ProcessNodeEntity().setDescription("Export vorbereiten");
    private JsonMapper previousMapper;

    @BeforeEach
    void setUp() {
        previousMapper = JsonMapperTestUtils.installMapper();
    }

    @AfterEach
    void tearDown() {
        JsonMapperTestUtils.restoreMapper(previousMapper);
    }

    @Test
    void registersTheUpdatedActionUnderTheExistingVersionAndPort() {
        var definitions = new ProcessNodeDefinitionService(List.of(definition));

        assertEquals("data_mapping", definition.getComponentKey());
        assertEquals("1.0.0", definition.getComponentVersion());
        assertSame(definition, definitions.getProcessNodeDefinition(definition.getKey(), 1).orElseThrow());
        assertTrue(definitions.getProcessNodeDefinition(definition.getKey(), 2).isEmpty());
        assertEquals(List.of("output"), definition.getPorts(configuration(false)).stream().map(ProcessNodePort::key).toList());
    }

    @Test
    void derivesTheOperationAndTargetFieldsInEachRule() throws Exception {
        var layout = definition.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), node));
        assertEquals(Boolean.TRUE, layout.findChild(RULES_FIELD_ID, ReplicatingContainerLayoutElement.class).orElseThrow().getSortable());
        assertEquals(List.of("copy", "move", "delete"), layout.findChild(OPERATION_FIELD_ID, SelectInputElement.class).orElseThrow()
                .getOptions().stream().map(SelectInputElementOption::getValue).toList());
        assertTrue(layout.findChild(CLEANUP_SOURCE_FIELD_ID, CheckboxInputElement.class).orElseThrow().getTechnical());
        assertTrue(layout.findChild(DELETE_ONLY_FIELD_ID, CheckboxInputElement.class).orElseThrow().getTechnical());

        var authored = new AuthoredElementValues().putLiteral(RULES_FIELD_ID, List.of(
                authoredRow("copy", Map.of(SOURCE_FIELD_ID, "items[*].name", TARGET_FIELD_ID, "copied[*].name")),
                authoredRow("delete", Map.of(OPERATION_FIELD_ID, "delete", SOURCE_FIELD_ID, "draft")),
                authoredRow("move", Map.of(OPERATION_FIELD_ID, "move", SOURCE_FIELD_ID, "original"))
        ));
        var derived = derive(authored, InputModeEvaluationContext.Authoring);

        var rows = derived.getElementStates().get(RULES_FIELD_ID).getSubStates();
        assertNull(rows.get(0).getStates().get(TARGET_FIELD_ID).getError());
        assertFalse(rows.get(1).getStates().get(TARGET_FIELD_ID).getVisible());
        assertNotNull(rows.get(2).getStates().get(TARGET_FIELD_ID).getError());
        var config = ElementPOJOMapper.mapToPOJO(derived.getEffectiveValues(), DataMappingActionNodeV1Config.class);
        assertEquals("copy", config.rules.getFirst().operation);
        assertEquals("copied[*].name", config.rules.getFirst().target);
    }

    @ParameterizedTest
    @ValueSource(strings = {SOURCE_FIELD_ID, TARGET_FIELD_ID})
    void explicitlyAllowsWildcardsInTheRulePathFields(String fieldId) throws Exception {
        var layout = definition.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), node));

        var field = layout.findChild(fieldId, ProcessDataKeyInputElement.class).orElseThrow();
        assertEquals(Boolean.FALSE, field.getDisableWildCards());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "missing", value = {
            "missing | missing | missing | copy",
            "missing | true | missing | move",
            "missing | true | true | delete",
            "missing | false | true | copy",
            "copy | true | true | copy",
    })
    void keepsTheActionOfStoredRulesAndGivesAnExplicitSelectionPriority(String operation, Boolean cleanupSource,
                                                                      Boolean deleteOnly, String expected) throws Exception {
        var values = new LinkedHashMap<String, Object>(Map.of(SOURCE_FIELD_ID, "source", TARGET_FIELD_ID, "target"));
        if (operation != null) {
            values.put(OPERATION_FIELD_ID, operation);
        }
        if (cleanupSource != null) {
            values.put(CLEANUP_SOURCE_FIELD_ID, cleanupSource);
        }
        if (deleteOnly != null) {
            values.put(DELETE_ONLY_FIELD_ID, deleteOnly);
        }
        var authored = new AuthoredElementValues().putLiteral(RULES_FIELD_ID, List.of(authoredRow("existing", values)));

        var editor = derive(authored, InputModeEvaluationContext.Authoring);
        assertFalse(editor.hasAnyError());
        var editorRule = ElementPOJOMapper.mapToPOJO(editor.getEffectiveValues(), DataMappingActionNodeV1Config.class).rules.getFirst();
        assertEquals(expected, editorRule.operation);
        var rowStates = editor.getElementStates().get(RULES_FIELD_ID).getSubStates().getFirst().getStates();
        assertEquals(!"delete".equals(expected), rowStates.get(TARGET_FIELD_ID).getVisible());

        var runtime = derive(authored, InputModeEvaluationContext.Runtime);
        assertFalse(runtime.hasAnyError());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), DataMappingActionNodeV1Config.class);
        var result = execute(Map.of("source", "Ada", "target", "keep"), config);
        var expectedData = switch (expected) {
            case "copy" -> Map.of("source", "Ada", "target", "Ada");
            case "move" -> Map.of("target", "Ada");
            case "delete" -> Map.of("target", "keep");
            default -> throw new IllegalArgumentException(expected);
        };
        assertEquals(expectedData, result.getProcessData());
    }

    @ParameterizedTest
    @ValueSource(strings = {"copy", "move"})
    void handlesExplicitNullAndMissingFieldsIndependentlyAtTheirOriginalListIndices(String operation) throws Exception {
        var input = Map.of(
                "persons", List.of(Collections.singletonMap("name", null), Map.of("id", 1), Map.of("name", "Grace")),
                "copied", List.of(Map.of("name", "old zero"), Map.of("name", "keep"))
        );

        var result = execute(input, configuration(false, rule(operation, "persons[*].name", "copied[*].name")));

        assertEquals(List.of(Collections.singletonMap("name", null), Map.of("name", "keep"), Map.of("name", "Grace")),
                result.getProcessData().get("copied"));
        assertEquals("move".equals(operation) ? List.of(Map.of(), Map.of("id", 1), Map.of()) : input.get("persons"),
                result.getProcessData().get("persons"));
        assertEquals(List.of(resultEntry(1, operation, "persons[*].name", "copied[*].name", 2, 2)),
                result.getNodeData().get("ruleResults"));
        assertEquals(Map.of("name", "old zero"), input.get("copied").getFirst());
    }

    @Test
    void preservesExistingTargetsWhenSourcesAndListMatchesAreMissing() throws Exception {
        var input = Map.of("destination", "keep", "empty", List.of());

        var result = execute(input, configuration(true,
                rule("copy", "missing.name", "destination"),
                rule("move", "absent[*].name", "items[*].name"),
                rule("copy", "empty[*].name", "items[*].name"),
                rule("delete", "absent.value", null)));

        assertEquals(input, result.getProcessData());
        assertEquals(4, result.getNodeData().get("mappedRuleCount"));
        assertEquals(List.of(
                resultEntry(1, "copy", "missing.name", "destination", 0, 0),
                resultEntry(2, "move", "absent[*].name", "items[*].name", 0, 0),
                resultEntry(3, "copy", "empty[*].name", "items[*].name", 0, 0),
                resultEntry(4, "delete", "absent.value", null, 0, 0)
        ), result.getNodeData().get("ruleResults"));
    }

    @Test
    void copiesObjectsAndListsIndependentlyAndReportsOperationsWithoutStoringTheValues() throws Exception {
        var person = Map.of("name", "Ada", "tags", List.of("original", "private"));
        var input = Map.<String, Object>of("person", person, "replacement", "Grace");

        var config = configuration(false,
                rule("copy", "person", "copy"),
                rule("copy", "replacement", "copy.name"),
                rule("move", "copy.tags[1]", "temporary"),
                rule("delete", "temporary", null));
        var result = execute(input, config);

        assertEquals(person, result.getProcessData().get("person"));
        assertEquals(Map.of("name", "Grace", "tags", List.of("original")), result.getProcessData().get("copy"));
        assertFalse(result.getProcessData().containsKey("temporary"));
        assertEquals(Map.of("person", person, "replacement", "Grace"), input);
        assertEquals(List.of(
                resultEntry(1, "copy", "person", "copy", 1, 1),
                resultEntry(2, "copy", "replacement", "copy.name", 1, 1),
                resultEntry(3, "move", "copy.tags[1]", "temporary", 1, 1),
                resultEntry(4, "delete", "temporary", null, 1, 1)
        ), result.getNodeData().get("ruleResults"));
        assertEquals(definition.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()), result.getNodeData().keySet());

        var summary = definition.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(config, node,
                new ProcessInstanceEntity(), new ProcessInstanceTaskEntity().setNodeData(result.getNodeData()), null, null, null, "output"));
        assertTrue(summary.contains("Es wurden 4 Regeln"));
        assertTrue(summary.contains("\n\nRegel 1 · Kopieren\n:   person → copy · 1 Wert verarbeitet"));
        assertTrue(summary.contains("\n\nRegel 4 · Löschen\n:   temporary · 1 Wert verarbeitet"));
        assertTrue(summary.endsWith("\n\nKurzbeschreibung\n:   Export vorbereiten"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"copy", "move"})
    void treatsEquivalentPathsAsNoChange(String operation) throws Exception {
        var input = Map.of("persons", List.of(Map.of("name", "Ada")));

        var result = execute(input, configuration(true, rule(operation, "persons [ * ] . name", "persons[*].name")));

        assertEquals(input, result.getProcessData());
        assertEquals(List.of(resultEntry(1, operation, "persons[*].name", "persons[*].name", 1, 0)),
                result.getNodeData().get("ruleResults"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "copy | person | person.copy | ineinander",
            "move | person.name | person | ineinander",
            "move | absent[*].name | person.name | Listenplatzhalter",
            "move | person.name | | Geben Sie ein Ziel an",
            "move | items[0] | items[1] | Listenposition am Ziel verschieben",
            "move | groups[*].items[0] | groups[*].items[1].name | Listenposition am Ziel verschieben",
            "copy | person..name | target | Datenschlüssel ist ungültig",
    })
    void identifiesTheInvalidRuleAtAuthoringAndAtExecution(String operation, String source, String target, String message) {
        var config = configuration(false, rule(operation, source, target));
        for (var phase : ProcessNodeConfigurationValidationPhase.values()) {
            var problems = definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                    node, config, DerivedRuntimeElementData.empty(), phase));
            assertTrue(problems.get(RULES_FIELD_ID).getFirst().contains(message));
            assertTrue(problems.get(RULES_FIELD_ID).getFirst().startsWith("Regel 1."));
        }
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> execute(Map.of(), config));
        assertTrue(error.getMessage().contains(message));
    }

    @Test
    void rejectsOverlapAcrossConcreteListPathsWithoutPublishingEarlierRules() {
        var input = Map.of("items", List.of(Map.of("id", 1), Map.of("nested", List.of("first", "second"))));
        var current = new ProcessExecutionData().addProcessData(input);
        var config = configuration(false, rule("copy", "items[0]", "previousResult"),
                rule("move", "items[1].nested[*]", "items[*]"));

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> definition.init(context(current, config)));

        assertTrue(error.getMessage().startsWith("Regel 2."));
        assertTrue(error.getMessage().contains("Quelltreffer"));
        assertEquals(input, current.getProcessData());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"items[0] | items[1] | false", "items[0].name | items[1].name | true"})
    void rejectsMovingWhenASourceRemovalWouldShiftTheTargetIndex(String source, String target, boolean prune) {
        var input = Map.of("items", List.of(Map.of("name", "Ada"), Map.of("name", "Grace")));

        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> execute(input, configuration(prune, rule("move", source, target))));

        assertTrue(error.getMessage().contains("Listenposition am Ziel verschieben"));
    }

    @Test
    void permitsMovingToALaterListEntryWhenTheSourceEntryRemains() throws Exception {
        var result = execute(Map.of("items", List.of(Map.of("name", "Ada", "id", 1), Map.of("name", "Grace"))),
                configuration(true, rule("move", "items[0].name", "items[1].name")));

        assertEquals(List.of(Map.of("id", 1), Map.of("name", "Ada")), result.getProcessData().get("items"));
    }

    @Test
    void removesNestedListEntriesInReverseIndexOrderAndReportsDeletions() throws Exception {
        var items = List.of(Map.of("codes", List.of(1, 2)), Map.of("codes", List.of(3, 4)));
        var input = Map.of("items", items, "draft", Collections.singletonMap("value", null));
        var result = execute(input, configuration(true,
                rule("move", "items[*].codes[*]", "previous[*].codes[*]"),
                rule("delete", "draft.value", null)));

        assertEquals(Map.of("previous", items), result.getProcessData());
        assertEquals(List.of(resultEntry(1, "move", "items[*].codes[*]", "previous[*].codes[*]", 4, 4),
                resultEntry(2, "delete", "draft.value", null, 1, 1)), result.getNodeData().get("ruleResults"));
    }

    @Test
    void declaresOnlyPossibleWriteTargetsAsMetadata() {
        var previous = ProcessNodeDefinitionMetadata.empty();
        var metadata = definition.getMetadata(node, configuration(false,
                rule("copy", "people[*].name", " copy [*] . name "),
                rule("delete", "draft", null),
                rule("move", "person.name", "person . name"),
                rule("move", "person", "person.copy")
        ), previous);

        assertEquals(List.of("copy[*].name"), metadata.forwardedProcessDataKeys().stream()
                .map(ProcessNodeDefinitionMetadata.ForwardedProcessDataKey::processDataKey).toList());
        assertTrue(previous.forwardedProcessDataKeys().isEmpty());
    }

    private ProcessNodeExecutionResultTaskCompleted execute(Map<String, ?> input, DataMappingActionNodeV1Config configuration) throws Exception {
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                definition.init(context(new ProcessExecutionData().addProcessData(input), configuration)));
        assertEquals("output", result.getViaPort());
        return result;
    }

    private ProcessNodeExecutionInitContext<DataMappingActionNodeV1Config> context(ProcessExecutionData data, DataMappingActionNodeV1Config config) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), node,
                new ProcessInstanceEntity(), new ProcessInstanceTaskEntity(), null, data, config);
    }

    private static DataMappingActionNodeV1Config configuration(boolean prune, MappingRule... rules) {
        var configuration = new DataMappingActionNodeV1Config();
        configuration.cleanupEmptyContainers = prune;
        configuration.rules = List.of(rules);
        return configuration;
    }

    private static MappingRule rule(String operation, String source, String target) {
        var rule = new MappingRule();
        rule.operation = operation;
        rule.source = source;
        rule.target = target;
        return rule;
    }

    private DerivedRuntimeElementData derive(AuthoredElementValues authored, InputModeEvaluationContext context) throws Exception {
        var layout = definition.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), node.setConfiguration(authored)));
        var service = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, new BusinessTime(ZoneId.of("Europe/Berlin"), Clock.systemUTC())))),
                new ElementDataTransformService(), new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()), resolver, mock(AssetSelectionValidationService.class)
        );
        return service.derive(new ElementDerivationRequest(layout, authored, new ProcessExecutionData()), context);
    }

    private static ReplicatingContainerLayoutElementValue authoredRow(String id, Map<String, ?> fields) {
        var values = new AuthoredElementValues();
        fields.forEach(values::putLiteral);
        return new ReplicatingContainerLayoutElementValue().setId(id).setValues(values);
    }

    private static Map<String, Object> resultEntry(int number, String operation, String source, String target, int matched, int affected) {
        var result = new LinkedHashMap<String, Object>();
        result.put("ruleNumber", number);
        result.put("operation", operation);
        result.put("source", source);
        result.put("target", target);
        result.put("status", affected == 0 ? "skipped" : "applied");
        result.put("matchedCount", matched);
        result.put("affectedCount", affected);
        return result;
    }
}
