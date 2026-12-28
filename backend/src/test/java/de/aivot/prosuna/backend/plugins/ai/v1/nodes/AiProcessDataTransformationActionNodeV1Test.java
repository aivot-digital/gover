package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiProcessDataTransformationActionNodeV1Config.ResultField;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiProcessDataTransformationActionNodeV1Test {
    private final AiNodeTestFixture f = new AiNodeTestFixture();
    private final AiProcessDataTransformationActionNodeV1 node = new AiProcessDataTransformationActionNodeV1(f.chat);
    private final AiProcessDataTransformationActionNodeV1Config config = new AiProcessDataTransformationActionNodeV1Config();

    @BeforeEach
    void configure() throws Exception {
        f.configure(config.request);
        config.request.endpointUrl = "https://openai.inference.de-txl.ionos.com/v1";
        config.fields = List.of(field("betrag", "number"));
    }

    private static ResultField field(String key, String type) {
        var field = new ResultField();
        field.key = key;
        field.type = type;
        return field;
    }

    @Test
    void newStructuredElementSendsAndRecordsTheAutomaticEffortAlongsideTheSchema() throws Exception {
        config.request.model = "Qwen/Qwen3.5-9B";
        config.request.reasoningEffort = (String) node.getInitialConfiguration().getLiteral("reasoningEffort");
        f.reply("{\"betrag\":15}");
        var result = node.init(f.context(config));
        var body = f.request();
        assertEquals("json_schema", body.at("/response_format/type").asString());
        assertEquals("none", body.path("reasoning_effort").asString());
        assertEquals("none", f.verifySnapshot(result.getNodeData(), body).at("/parameters/reasoningEffort").asString());
    }

    @Test
    void sendsNothingIfTheTaskHasEnded() throws Exception {
        f.reply("{\"betrag\":15}");
        var ended = new ProcessNodeExecutionExceptionTaskConflict("Aufgabe beendet", "Aufgabe beendet");
        assertSame(ended, assertThrows(ProcessNodeExecutionExceptionTaskConflict.class, () -> node.init(f.context(config, (nodeData, call) -> {
            throw ended;
        }))));
        verify(f.http, never()).sendAsync(any(), any());
    }

    @Test
    void explainsMissingStructuredContentBeforeParsingTheSchema() throws Exception {
        config.request.model = "Qwen/Qwen3.5-9B";
        config.request.reasoningEffort = "default";
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":"","reasoning":"private"}}],
                 "usage":{"completion_tokens":4444,"completion_tokens_details":{"reasoning_tokens":4444}}}
                """);
        var message = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config))).getMessage();
        assertTrue(message.contains("4444 von 4444 Tokens für interne Denkschritte"));
        assertTrue(message.contains("Automatisch (empfohlen)"));
        assertFalse(message.contains("erhöhen"));
        assertFalse(message.contains("private"));
    }

    @Test
    void appliesTheStructuredDefaultAndExplicitReasoningWithTheSchema() throws Exception {
        f.properties.getProcessDataTransformation().setMaxTokens(null);
        config.request.reasoningEffort = "low";
        f.reply("{\"betrag\":15}");
        var result = node.init(f.context(config));
        var body = f.request();
        var snapshot = f.verifySnapshot(result.getNodeData(), body);
        assertEquals(16384, snapshot.at("/parameters/maxTokens").asInt());
        assertEquals("low", snapshot.at("/parameters/reasoningEffort").asString());
        assertEquals(16384, body.path("max_tokens").asInt());
        assertEquals("low", body.path("reasoning_effort").asString());
        assertEquals("json_schema", body.at("/response_format/type").asString());
    }

    @Test
    void schemaAndLocalValidationCoverAllTypesAndNeverReplaceProcessData() throws Exception {
        var category = field("kategorie", "selection");
        category.options = List.of("A", "B");
        category.description = "Rechnungsart";
        config.fields = List.of(field("betrag", "number"), field("name", "text"), field("datum", "date"),
                field("bezahlt", "boolean"), category);
        f.reply("""
                {"betrag":12.5,"name":null,"datum":"2024-02-29","bezahlt":false,"kategorie":"B"}
                """);
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(f.context(config)));
        assertEquals("success", result.getViaPort());
        assertNull(result.getProcessData());
        var values = assertInstanceOf(Map.class, result.getNodeData().get("result"));
        assertTrue(values.containsKey("name"));
        assertNull(values.get("name"));
        assertEquals(new BigDecimal("12.5"), values.get("betrag"));
        assertEquals(false, values.get("bezahlt"));
        assertEquals("2024-02-29", values.get("datum"));
        assertEquals("B", values.get("kategorie"));
        assertEquals(List.of("betrag", "name", "datum", "bezahlt", "kategorie"), result.getNodeData().get("topLevelKeys"));
        assertEquals(node.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()), result.getNodeData().keySet());
        var body = f.request();
        assertEquals(URI.create(config.request.endpointUrl + "/chat/completions"), f.outgoing.getValue().uri());
        assertEquals(4444, body.path("max_tokens").asInt());
        assertEquals("json_schema", body.at("/response_format/type").asString());
        var schema = body.at("/response_format/json_schema/schema");
        f.verifySnapshot(result.getNodeData(), body);
        assertTrue(body.at("/response_format/json_schema/strict").asBoolean());
        assertEquals("number", schema.at("/properties/betrag/type/0").asString());
        assertEquals("date", schema.at("/properties/datum/format").asString());
        assertEquals("Rechnungsart", schema.at("/properties/kategorie/description").asString());
        assertEquals("B", schema.at("/properties/kategorie/enum/1").asString());
        assertTrue(schema.at("/properties/kategorie/enum/2").isNull());
        assertEquals(5, schema.path("required").size());
        assertFalse(schema.path("additionalProperties").asBoolean());
        for (var marker : List.of("Ada", "instance-key", "private/path", "secret-token", "hidden-identity", "hidden-result")) {
            assertFalse(f.bodyText().contains(marker));
        }
    }

    @Test
    void nestedFieldsUseTheSamePathsInTheRequestSnapshotResultAndVariablePicker() throws Exception {
        var amount = field("rechnung.summe.brutto", "number");
        amount.description = "Gesamtbetrag in Euro";
        config.fields = List.of(amount, field("ort", "text"), field("rechnung.nummer", "text"),
                field("rechnung.summe.netto", "number"));
        assertNull(node.validateConfiguration(f.validation(config, Authoring)));
        assertNull(node.validateConfiguration(f.validation(config, Runtime)));
        f.reply("""
                {"ort":"Kiel","rechnung":{"nummer":"123","summe":{"netto":null,"brutto":17.35}}}
                """);
        var result = node.init(f.context(config));
        var body = f.request();
        f.verifySnapshot(result.getNodeData(), body);
        var schema = body.at("/response_format/json_schema/schema");
        assertEquals("[\"rechnung\",\"ort\"]", schema.path("required").toString());
        var bill = schema.at("/properties/rechnung");
        assertEquals("object", bill.path("type").asString());
        assertEquals("[\"summe\",\"nummer\"]", bill.path("required").toString());
        assertFalse(bill.path("additionalProperties").asBoolean(true));
        var total = bill.at("/properties/summe");
        assertEquals("[\"brutto\",\"netto\"]", total.path("required").toString());
        assertFalse(total.path("additionalProperties").asBoolean(true));
        assertEquals("Gesamtbetrag in Euro", total.at("/properties/brutto/description").asString());
        assertEquals("number", total.at("/properties/brutto/type/0").asString());
        assertTrue(body.at("/messages/1/content").asString().contains(schema.path("properties").toString()));
        assertEquals(List.of("rechnung", "ort"), result.getNodeData().get("topLevelKeys"));
        var variables = node.getMetadata(f.node, config, ProcessNodeDefinitionMetadata.empty()).inputVariables();
        var suggestion = variables.getFirst();
        assertEquals("result.rechnung.summe.brutto", suggestion.path());
        assertEquals("number | null", suggestion.typeDefinition());
        var executionData = f.data.addNodeResults(f.node, result.getNodeData());
        var resolver = new InputVariableResolver();
        var reference = new InputVariableReference(InputVariableSource.ElementData, suggestion.path(), suggestion.nodeDataKey());
        assertEquals(new BigDecimal("17.35"), resolver.resolve(reference, executionData).value());
        var empty = resolver.resolve(new InputVariableReference(InputVariableSource.ElementData,
                "result.rechnung.summe.netto", "auswertung"), executionData);
        assertTrue(empty.found());
        assertNull(empty.value());
        assertEquals(Map.of("person", Map.of("name", "Ada")), executionData.getProcessData());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"rechnung.betrag\":1}", "{\"rechnung\":null}", "{\"rechnung\":[]}", "{\"rechnung\":{}}",
            "{\"rechnung\":{\"betrag\":\"1\"}}", "{\"rechnung\":{\"betrag\":1,\"extra\":2}}",
            "{\"rechnung\":{\"betrag\":1,\"betrag\":2}}"
    })
    void rejectsWrongStructuresAndInvalidValuesAtEveryLevel(String reply) throws Exception {
        config.fields = List.of(field("rechnung.betrag", "number"));
        f.reply(reply);
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
    }

    @Test
    void preservesDecimalDigitsWhenReadingAnAmount() throws Exception {
        f.reply("{\"betrag\":1234567890123456.78}");
        var result = node.init(f.context(config)).getNodeData().get("result");
        assertEquals(Map.of("betrag", new BigDecimal("1234567890123456.78")), result);
    }

    @Test
    void rejectsNullCharactersInsideDecodedResultFields() throws Exception {
        config.fields = List.of(field("name", "text"));
        f.reply("{\"name\":\"private\\u0000text\"}");
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertFalse(error.getMessage().contains("private"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{}", "{\"betrag\":true}", "{\"betrag\":\"12\"}", "{\"x\":12}",
            "{\"betrag\":1e309}", "{\"betrag\":1e-500}",
            "{\"betrag\":1,\"x\":2}", "{\"betrag\":1,\"betrag\":2}", "{\"betrag\":2} {}",
            "{\"private\":\"Private answer content\"", "not json"})
    void rejectsInvalidOutputWithoutExposingIt(String input) throws Exception {
        f.reply(input);
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertFalse(error.getMessage().contains("Private"));
        assertNull(error.getCause());
        assertEquals(Map.of("person", Map.of("name", "Ada")), f.data.getProcessData());
    }

    @Test
    void rejectsUnexpectedChoiceInvalidDateAndTruncatedButParseableObject() throws Exception {
        var type = field("kategorie", "selection");
        type.options = List.of("A", "B");
        config.fields = List.of(type);
        f.reply("{\"kategorie\":\"C\"}");
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        config.fields = List.of(field("datum", "date"));
        f.reply("{\"datum\":\"2025-02-29\"}");
        assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":"{\\"datum\\":null}"}}]}
                """);
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("4444 Tokens"));
        assertFalse(error.getMessage().contains("datum"));
    }

    @Test
    void incompleteOrDuplicateFieldsPreventExecutionAndNeverProduceAnUnscopedWrite() {
        for (var fields : List.of(List.<ResultField>of(), List.of(field("a", "text"), field("a", "number")),
                List.of(field("a.b", "boolean"), field("a", "text")),
                List.of(field("a", "text"), field("a.b", "boolean")),
                List.of(field("a.b", "text"), field("a.b", "boolean")),
                List.of(field("x", "selection")), List.of(field("x", "unsupported")))) {
            config.fields = fields;
            assertTrue(node.validateConfiguration(f.validation(config, Authoring)).containsKey("resultFields"));
            assertTrue(node.validateConfiguration(f.validation(config, Runtime)).containsKey("resultFields"));
            assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(f.context(config)));
        }
        config.fields = null;
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(f.context(config)));
        assertEquals("success", node.getPorts(config).getFirst().key());
        verifyNoInteractions(f.http);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".a", "a.", "a..b", "a.1", "a. b", "a[0].b", "a[*]", "a.constructor", "__proto__.b"})
    void rejectsUnsafeOrAmbiguousFieldPathsBeforeAnyRequest(String key) {
        config.fields = List.of(field(key, "text"));
        assertTrue(node.validateConfiguration(f.validation(config, Authoring)).containsKey("resultFields"));
        assertTrue(node.getMetadata(f.node, config, ProcessNodeDefinitionMetadata.empty()).inputVariables().isEmpty());
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(f.context(config)));
        verifyNoInteractions(f.http);
    }

    @Test
    void rejectsPathsTooDeepToSerializeInTheRequest() {
        config.fields = List.of(field("a.".repeat(1000) + "b", "text"));
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("zu tief verschachtelt"));
        verifyNoInteractions(f.http);
    }

    @Test
    void layoutMappingMetadataAndExport() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(null, null, null, f.node));
        assertNotNull(layout.findChild("resultOptions").orElseThrow().getVisibility());
        var values = new EffectiveElementValues();
        values.put("model", "model");
        values.put("contextFields", List.of(Map.of("contextName", "Name", "contextValue", "Ada")));
        values.put("resultFields", List.of(Map.of("resultKey", "betrag", "resultType", "number")));
        var mapped = ElementPOJOMapper.mapToPOJO(values, AiProcessDataTransformationActionNodeV1Config.class);
        assertEquals("model", mapped.request.model);
        assertEquals("Ada", mapped.request.contextFields.getFirst().value);
        assertEquals("betrag", mapped.fields.getFirst().key);
        var previous = ProcessNodeDefinitionMetadata.empty();
        var metadata = node.getMetadata(f.node, mapped, previous);
        assertTrue(previous.inputVariables().isEmpty());
        assertTrue(metadata.forwardedProcessDataKeys().isEmpty());
        var suggestion = metadata.inputVariables().getFirst();
        assertEquals("auswertung", suggestion.nodeDataKey());
        assertEquals("result.betrag", suggestion.path());
        assertEquals("number | null", suggestion.typeDefinition());
        assertNull(node.validateConfiguration(f.validation(config, Authoring)));
        assertNull(node.validateConfiguration(f.validation(config, Runtime)));
        assertEquals(1, node.getPorts(config).size());
        var clean = node.cleanConfigurationForExport(new AuthoredElementValues().putLiteral("apiKeySecret", config.request.apiKeySecret)
                .putLiteral("endpointUrl", config.request.endpointUrl));
        assertFalse(clean.containsKey("apiKeySecret"));
        assertEquals(config.request.endpointUrl, clean.getLiteral("endpointUrl"));
    }

    @Test
    void usesInstallationDefaultForMissingOverride() throws Exception {
        f.properties.setDefaultMaxTokens(2222);
        f.properties.getProcessDataTransformation().setMaxTokens(null);
        f.reply("{\"betrag\":null}");
        node.init(f.context(config));
        assertEquals(2222, f.request().path("max_tokens").asInt());
    }
}
