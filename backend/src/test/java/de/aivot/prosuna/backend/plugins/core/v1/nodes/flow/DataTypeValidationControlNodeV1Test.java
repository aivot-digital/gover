package de.aivot.prosuna.backend.plugins.core.v1.nodes.flow;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.NoCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.DataTypeValidationControlNodeV1.DataTypeValidationControlNodeConfig;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.DataTypeValidationControlNodeV1.DataTypeValidationRuleConfig;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionTestingLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DataTypeValidationControlNodeV1Test {
    private final DataTypeValidationControlNodeV1 node = new DataTypeValidationControlNodeV1();

    @Test
    void exposesTheFixedRuleFieldsAndPortsInV1() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), new ProcessNodeEntity()));
        var rules = layout.findChild("rules", ReplicatingContainerLayoutElement.class).orElseThrow();
        var key = layout.findChild("path", ProcessDataKeyInputElement.class).orElseThrow();
        var type = layout.findChild("expectedType", SelectInputElement.class).orElseThrow();
        assertEquals(true, rules.getSortable());
        assertNull(rules.getInputModePolicy());
        assertNull(key.getInputModePolicy());
        assertNull(type.getInputModePolicy());
        assertEquals("Datenschlüssel", key.getLabel());
        assertEquals(false, key.getDisableWildCards());
        assertDoesNotThrow(() -> key.performValidation("people[*].name"));
        assertEquals("Anforderung", type.getLabel());
        assertEquals(List.of("any", "string", "number", "boolean", "object", "array", "null"),
                type.getOptions().stream().map(SelectInputElementOption::getValue).toList());
        assertEquals("1.0.0", node.getComponentVersion());
        assertEquals(List.of("valid", "invalid"), node.getPorts(config()).stream().map(ProcessNodePort::key).toList());
    }

    @Test
    void executesPreviouslyStoredLiteralRulesWithTheNewFields() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), new ProcessNodeEntity()));
        var row = new ReplicatingContainerLayoutElementValue()
                .setId("0190a6f2-1a2b-7c3d-8e4f-000000000001")
                .setValues(new AuthoredElementValues()
                        .putLiteral("path", "people[*].name")
                        .putLiteral("expectedType", "string"));
        var derived = derivationService().derive(layout, new AuthoredElementValues().putLiteral("rules", List.of(row)));
        assertFalse(derived.hasAnyError());
        var config = ElementPOJOMapper.mapToPOJO(derived.getEffectiveValues(), node.getNodeConfigurationClass());
        var data = new ProcessExecutionData().addProcessData("people", List.of(Map.of("name", "Ada")));
        assertEquals("valid", execute(data, config).getViaPort());
    }

    @Test
    void evaluatesReorderedRulesInTheirSavedOrder() throws Exception {
        var nameRule = new ReplicatingContainerLayoutElementValue().setId("name-rule")
                .setValues(new AuthoredElementValues().putLiteral("path", "person.name").putLiteral("expectedType", "string"));
        var ageRule = new ReplicatingContainerLayoutElementValue().setId("age-rule")
                .setValues(new AuthoredElementValues().putLiteral("path", "person.age").putLiteral("expectedType", "number"));
        var original = new AuthoredElementValues().putLiteral("rules", List.of(nameRule, ageRule));
        var reordered = new AuthoredElementValues().putLiteral("rules", List.of(ageRule, nameRule));
        var stored = new ProcessNodeEntity().setConfiguration(reordered);
        node.requireConfigurationForSave(stored, original);
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), stored));
        var derived = derivationService().derive(layout, stored.getConfiguration());
        assertFalse(derived.hasAnyError());
        var config = ElementPOJOMapper.mapToPOJO(derived.getEffectiveValues(), node.getNodeConfigurationClass());

        var result = execute(stored, new ProcessExecutionData().addProcessData("person", Map.of("age", "42")), config);

        assertEquals("invalid", result.getViaPort());
        assertEquals(2, result.getNodeData().get("validatedRuleCount"));
        assertEquals(List.of(1, 2), errors(result).stream().map(error -> error.get("rowIndex")).toList());
        assertEquals(List.of("$.person.age", "$.person.name"),
                errors(result).stream().map(error -> error.get("resolvedPath")).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"rules", "path", "expectedType"})
    void derivesAndExecutesPreviouslyStoredDynamicRules(String dynamicField) throws Exception {
        var row = new AuthoredElementValues().putLiteral("path", "people[*].name").putLiteral("expectedType", "string");
        var authored = new AuthoredElementValues().putLiteral("rules", List.of(new ReplicatingContainerLayoutElementValue()
                .setId("0190a6f2-1a2b-7c3d-8e4f-000000000001").setValues(row)));
        switch (dynamicField) {
            case "rules" -> authored.put("rules", new VariableAuthoredInputValue(
                    new InputVariableReference(InputVariableSource.ProcessData, "savedRules", null, false)));
            case "path" -> row.put("path", new NoCodeAuthoredInputValue(NoCodeStaticValue.of("people[*].name")));
            case "expectedType" -> row.put("expectedType", new LowCodeAuthoredInputValue("$.requiredType"));
            default -> throw new IllegalArgumentException(dynamicField);
        }
        var mapper = JsonMapperFactory.getInstance();
        var stored = new ProcessNodeEntity().setConfiguration(mapper.readValue(mapper.writeValueAsString(authored), AuthoredElementValues.class));
        var process = new ProcessEntity();
        var version = new ProcessVersionEntity().setStatus(ProcessVersionStatus.Published);
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(null, process, version, stored));
        var service = derivationService();

        var authoring = service.derive(new ElementDerivationRequest(layout, stored.getConfiguration()), InputModeEvaluationContext.Authoring);
        assertFalse(authoring.hasAnyError(), () -> authoring.getElementStates().toString());
        var authoringConfig = ElementPOJOMapper.mapToPOJO(authoring.getEffectiveValues(), node.getNodeConfigurationClass());
        var validation = new ProcessNodeConfigurationValidationContext<>(
                stored, authoringConfig, authoring, ProcessNodeConfigurationValidationPhase.Authoring);
        assertTrue("rules".equals(dynamicField) ? validation.isDeferred("rules") : validation.isDeferred("rules", 0, dynamicField));
        assertNull(node.validateConfiguration(validation));

        var testLayout = node.getTestingLayout(new ProcessNodeDefinitionTestingLayoutContext<>(
                new UserEntity(), process, version, stored, new ProcessTestClaimEntity(), authoringConfig));
        assertTrue(testLayout.findChild("example-data", RichTextContentElement.class).isEmpty());
        assertEquals(AlertType.Info, testLayout.findChild("example-data-dynamic-rules", AlertContentElement.class).orElseThrow().getAlertType());

        var rules = layout.findChild("rules", ReplicatingContainerLayoutElement.class).orElseThrow();
        var path = layout.findChild("path", ProcessDataKeyInputElement.class).orElseThrow();
        var type = layout.findChild("expectedType", SelectInputElement.class).orElseThrow();
        var policies = Map.of("rules", rules, "path", path, "expectedType", type);
        var policy = policies.get(dynamicField).getInputModePolicy();
        assertNotNull(policy);
        assertEquals(List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode), policy.allowedModes());
        policies.forEach((field, input) -> {
            if (!field.equals(dynamicField)) {
                assertNull(input.getInputModePolicy(), field);
            }
        });

        var data = new ProcessExecutionData()
                .addProcessData("savedRules", List.of(Map.of("path", "people[*].name", "expectedType", "string")))
                .addProcessData("requiredType", "string")
                .addProcessData("people", List.of(Map.of("name", "Ada")));
        var request = new ElementDerivationRequest(layout, stored.getConfiguration(), data);
        var runtime = service.derive(request, InputModeEvaluationContext.Runtime);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), node.getNodeConfigurationClass());
        assertEquals("valid", execute(stored, data, config).getViaPort());

        data.addProcessData("people", List.of(Map.of("name", 42)));
        var invalidRuntime = service.derive(request, InputModeEvaluationContext.Runtime);
        assertFalse(invalidRuntime.hasAnyError(), () -> invalidRuntime.getElementStates().toString());
        var invalidConfig = ElementPOJOMapper.mapToPOJO(invalidRuntime.getEffectiveValues(), node.getNodeConfigurationClass());
        var invalid = execute(stored, data, invalidConfig);
        assertEquals("invalid", invalid.getViaPort());
        assertEquals("$.people[0].name", errors(invalid).getFirst().get("resolvedPath"));
    }

    @Test
    void rejectsNewDynamicFieldsAndRowsEvenWhenAnotherFieldIsAlreadyDynamic() throws Exception {
        var existing = storedRule("legacy", "$.originalPath");
        var fixed = storedRule("fixed", null);
        var saved = new AuthoredElementValues().putLiteral("rules", List.of(existing, fixed));
        var edited = storedRule("legacy", "$.updatedPath");
        var submitted = new ProcessNodeEntity().setName("Personendaten prüfen").setDataKey("personenpruefung");

        assertDoesNotThrow(() -> node.requireConfigurationForSave(
                submitted.setConfiguration(new AuthoredElementValues().putLiteral("rules", List.of(fixed, edited))), saved));
        var newRow = storedRule("new", "$.updatedPath");
        assertThrows(ResponseException.class, () -> node.requireConfigurationForSave(
                submitted.setConfiguration(new AuthoredElementValues().putLiteral("rules", List.of(existing, fixed, newRow))), saved));
        assertThrows(ResponseException.class, () -> node.requireConfigurationForSave(
                submitted.setConfiguration(new AuthoredElementValues().putLiteral("rules", List.of(existing, edited))), saved));

        edited.getValues().put("expectedType", new LowCodeAuthoredInputValue("$.requiredType"));
        assertThrows(ResponseException.class, () -> node.requireConfigurationForSave(
                submitted.setConfiguration(new AuthoredElementValues().putLiteral("rules", List.of(edited, fixed))), saved));
    }

    @Test
    void editedDynamicRuleWithoutAnIdCanStillExecute() throws Exception {
        var previous = new AuthoredElementValues().putLiteral("rules", List.of(storedRule(null, "$.oldPath")));
        var newRow = new AuthoredElementValues().putLiteral("rules", List.of(storedRule("new-row", "$.oldPath")));
        var stored = new ProcessNodeEntity().setConfiguration(newRow);
        assertThrows(ResponseException.class, () -> node.requireConfigurationForSave(stored, previous));
        var edited = new AuthoredElementValues().putLiteral("rules", List.of(storedRule(null, "$.newPath")));
        stored.setConfiguration(edited);
        node.requireConfigurationForSave(stored, previous);
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), stored));
        var data = new ProcessExecutionData()
                .addProcessData("newPath", "person.name")
                .addProcessData("person", Map.of("name", "Ada"));

        var runtime = derivationService().derive(new ElementDerivationRequest(layout, edited, data), InputModeEvaluationContext.Runtime);

        assertFalse(runtime.hasAnyError());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), node.getNodeConfigurationClass());
        assertEquals("valid", execute(stored, data, config).getViaPort());
    }

    private static ReplicatingContainerLayoutElementValue storedRule(@Nullable String id, @Nullable String dynamicPath) {
        var values = new AuthoredElementValues().putLiteral("path", "person.name").putLiteral("expectedType", "string");
        if (dynamicPath != null) {
            values.put("path", new LowCodeAuthoredInputValue(dynamicPath));
        }
        return new ReplicatingContainerLayoutElementValue().setId(id).setValues(values);
    }

    @Test
    void conflictingRequirementsFromStoredDynamicRulesUseTheInvalidPort() throws Exception {
        var dynamicRow = new AuthoredElementValues().putLiteral("path", "person.age");
        dynamicRow.put("expectedType", new LowCodeAuthoredInputValue("$.requiredType"));
        var fixedRow = new AuthoredElementValues().putLiteral("path", "person.age").putLiteral("expectedType", "number");
        var authored = new AuthoredElementValues().putLiteral("rules", List.of(
                new ReplicatingContainerLayoutElementValue().setValues(dynamicRow),
                new ReplicatingContainerLayoutElementValue().setValues(fixedRow)));
        var stored = new ProcessNodeEntity().setConfiguration(authored);
        var data = new ProcessExecutionData().addProcessData(Map.of("person", Map.of("age", 42), "requiredType", "string"));
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), stored));
        var request = new ElementDerivationRequest(layout, authored, data);
        var runtime = derivationService().derive(request, InputModeEvaluationContext.Runtime);
        assertFalse(runtime.hasAnyError(), () -> runtime.getElementStates().toString());
        var config = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), node.getNodeConfigurationClass());

        var result = execute(stored, data, config);

        assertEquals("invalid", result.getViaPort());
        assertEquals(2, result.getNodeData().get("validatedValueCount"));
        assertEquals(List.of("$.person.age"), errors(result).stream().map(error -> error.get("resolvedPath")).toList());
    }

    @Test
    void shouldValidateConcreteIndicesAndNestedWildcards() throws Exception {
        var data = new ProcessExecutionData().addProcessData("matrix",
                List.of(List.of(Map.of("name", "Ada"), Map.of("name", "Grace"))));
        assertEquals("valid", execute(data, "matrix[0][1].name").getViaPort());
        assertEquals("valid", execute(data, "matrix[*][*].name").getViaPort());
    }

    @Test
    void shouldReportMissingIndicesAndWrongContainerTypes() throws Exception {
        var data = new ProcessExecutionData().addProcessData("people", List.of(Map.of("name", "Ada")));
        var missingIndex = execute(data, "people[1].name");
        assertEquals("invalid", missingIndex.getViaPort());
        assertEquals("$.people[1]", errors(missingIndex).getFirst().get("resolvedPath"));
        var wrongContainer = execute(data, "people[0].name[0]");
        assertEquals("invalid", wrongContainer.getViaPort());
        assertEquals("$.people[0].name", errors(wrongContainer).getFirst().get("resolvedPath"));
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> execute(data, "people.0.name"));
    }

    @Test
    void reportsAllListDeviationsInIndexOrderEvenWhenAnEntryLacksTheKey() throws Exception {
        var data = new ProcessExecutionData().addProcessData("people",
                List.of(Map.of("name", 123), Map.of("id", 2), Map.of("name", false)));
        var result = execute(data, "people[*].name");

        assertEquals("invalid", result.getViaPort());
        assertEquals(data.getProcessData(), result.getProcessData());
        assertEquals(node.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()),
                result.getNodeData().keySet());
        assertEquals(1, result.getNodeData().get("validatedRuleCount"));
        assertEquals(2, result.getNodeData().get("validatedValueCount"));
        assertEquals(List.of(
                Map.of("rowIndex", 1, "path", "people[*].name", "resolvedPath", "$.people[0].name",
                        "error", "Erwartet wurde „Text“. Vorhanden ist „Zahl“."),
                Map.of("rowIndex", 1, "path", "people[*].name", "resolvedPath", "$.people[1].name",
                        "error", "Der Wert fehlt."),
                Map.of("rowIndex", 1, "path", "people[*].name", "resolvedPath", "$.people[2].name",
                        "error", "Erwartet wurde „Text“. Vorhanden ist „Ja/Nein“.")), errors(result));
        var summary = summary(result);
        assertTrue(summary.contains("Gewählter Ausgang\n:   Prüfregeln nicht erfüllt"));
        assertTrue(summary.contains("Geprüfte vorhandene Werte\n:   2"));
        assertTrue(summary.contains("Festgestellte Abweichungen\n:   3"));
        assertTrue(summary.contains("Regel 1 · $\\.people\\[1\\]\\.name\n:   Der Wert fehlt\\."));
        assertFalse(summary.contains("Weitere Abweichungen"));
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 6})
    void summaryShowsAtMostFiveDeviationsAndKeepsTheFullListInElementData(int deviationCount) throws Exception {
        var data = new ProcessExecutionData().addProcessData("people", Collections.nCopies(deviationCount, Map.of()));
        var result = execute(data, "people[*].name");

        var summary = summary(result);
        assertTrue(summary.contains("Geprüfte vorhandene Werte\n:   0"));
        assertTrue(summary.contains("Festgestellte Abweichungen\n:   " + deviationCount));
        assertEquals(5, summary.lines().filter(line -> line.startsWith("Regel 1 · $\\.people")).count());
        assertTrue(summary.contains("$\\.people\\[4\\]\\.name"));
        assertFalse(summary.contains("$\\.people\\[5\\]\\.name"));
        assertEquals(deviationCount > 5, summary.contains("Die vollständige Liste finden Sie unter „Elementdaten“\\."));
        assertEquals(deviationCount, errors(result).size());
        assertEquals("$.people[" + (deviationCount - 1) + "].name", errors(result).getLast().get("resolvedPath"));
    }

    @Test
    void checksRemainingNestedBranchesAndRulesAfterAnInvalidContainer() throws Exception {
        var data = new ProcessExecutionData().addProcessData(Map.of(
                "matrix", List.of(List.of(Map.of("name", "Ada")), "falscher Datentyp", List.of(Map.of())),
                "status", true
        ));
        var result = execute(data, config(rule("matrix[*][*].name", "string"), rule("status", "boolean")));
        assertEquals("invalid", result.getViaPort());
        assertEquals(2, result.getNodeData().get("validatedRuleCount"));
        assertEquals(2, result.getNodeData().get("validatedValueCount"));
        assertEquals(List.of("$.matrix[1]", "$.matrix[2][0].name"),
                errors(result).stream().map(error -> error.get("resolvedPath")).toList());
    }

    @Test
    void countsExplicitNullAsPresentAndDistinguishesItFromAMissingValue() throws Exception {
        var data = new ProcessExecutionData().addProcessData("person", null);
        assertEquals("valid", execute(data, "person", "any").getViaPort());
        assertEquals("valid", execute(data, "person", "null").getViaPort());
        var typeMismatch = execute(data, "person", "object");
        assertEquals("invalid", typeMismatch.getViaPort());
        assertEquals(1, typeMismatch.getNodeData().get("validatedValueCount"));
        var missing = execute(data, "missing", "null");
        assertEquals("invalid", missing.getViaPort());
        assertEquals(0, missing.getNodeData().get("validatedValueCount"));
    }

    @Test
    void reportsConflictingFixedRequirementsWhenAuthoringAndAbortsExecution() {
        var config = config(rule("person.age", "string"), rule("person . age", "number"));

        var validation = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                new ProcessNodeEntity(), config, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));
        var message = "Die Regeln 1 und 2 verlangen für „$.person.age“ unterschiedliche Datentypen („Text“ und „Zahl“).";
        assertEquals(Map.of("rules", List.of(message)), validation);
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> execute(new ProcessExecutionData(), config));
        assertEquals(message, exception.getMessage());
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> execute(new ProcessExecutionData(), config(rule("people", "number"), rule("people[*].name", "string"))));
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> execute(new ProcessExecutionData(), config()));
    }

    @Test
    void emptyListPassesWithoutClaimingThatAnyValuesWereChecked() throws Exception {
        var result = execute(new ProcessExecutionData().addProcessData("people", List.of()), "people[*].name");

        assertEquals("valid", result.getViaPort());
        assertEquals(true, result.getNodeData().get("isValid"));
        assertEquals(1, result.getNodeData().get("validatedRuleCount"));
        assertEquals(0, result.getNodeData().get("validatedValueCount"));
        assertEquals(List.of(), result.getNodeData().get("errors"));
        assertEquals(
                "Die Prüfung hat keine Abweichungen von den festgelegten Regeln ergeben."
                        + "\n\nGewählter Ausgang\n:   Prüfregeln erfüllt"
                        + "\n\nAusgewertete Regeln\n:   1"
                        + "\n\nGeprüfte vorhandene Werte\n:   0"
                        + "\n\nFestgestellte Abweichungen\n:   0",
                summary(result)
        );
    }

    @Test
    void numericTextUsesTheInvalidBranchWithReadableTypeNames() throws Exception {
        var result = execute(
                new ProcessExecutionData().addProcessData("person", Map.of("age", "37")),
                "person.age",
                "number"
        );

        assertEquals("invalid", result.getViaPort());
        assertEquals(false, result.getNodeData().get("isValid"));
        assertEquals(1, result.getNodeData().get("validatedRuleCount"));
        assertEquals(1, result.getNodeData().get("validatedValueCount"));
        var errors = errors(result);
        assertEquals(1, errors.size());
        var error = errors.getFirst();
        assertEquals(1, error.get("rowIndex"));
        assertEquals("person.age", error.get("path"));
        assertEquals("$.person.age", error.get("resolvedPath"));
        assertEquals("Erwartet wurde „Zahl“. Vorhanden ist „Text“.", error.get("error"));

        var markdown = summary(result);
        assertTrue(markdown.startsWith("Die Prüfung hat Abweichungen von den festgelegten Regeln ergeben."), markdown);
        assertTrue(markdown.contains("Regel 1 · $\\.person\\.age\n:   Erwartet wurde „Zahl“\\. Vorhanden ist „Text“\\."), markdown);
        assertFalse(markdown.contains("number"), markdown);
        assertFalse(markdown.contains("string"), markdown);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void showsHowToGetExampleDataWhenNoRulesAreConfigured(
            @Nullable List<DataTypeValidationRuleConfig> rules
    ) throws Exception {
        var config = new DataTypeValidationControlNodeConfig();
        config.rules = rules;

        var layout = node.getTestingLayout(testingContext(config));

        assertInstanceOf(RichTextContentElement.class, layout.getChildren().getFirst());
        var hint = assertInstanceOf(AlertContentElement.class, layout.getChildren().get(1));
        assertEquals(2, layout.getChildren().size());
        assertEquals(AlertType.Info, hint.getAlertType());
        assertEquals("Prüfregeln fehlen", hint.getTitle());
        assertEquals("Für Beispieldaten benötigen Sie mindestens eine gespeicherte Prüfregel.", hint.getText());
    }

    @Test
    void showsTheSpecificWarningForAnIncompleteRule() throws Exception {
        var config = config(new DataTypeValidationRuleConfig());

        var layout = node.getTestingLayout(testingContext(config));

        assertInstanceOf(RichTextContentElement.class, layout.getChildren().getFirst());
        var warning = assertInstanceOf(AlertContentElement.class, layout.getChildren().get(1));
        assertEquals(2, layout.getChildren().size());
        assertEquals(AlertType.Warning, warning.getAlertType());
        assertEquals("Die Beispieldaten konnten nicht erstellt werden.", warning.getTitle());
        assertEquals("Geben Sie in Regel 1 einen Datenschlüssel an.", MarkdownRenderer.renderPlainText(warning.getText()));
    }

    @Test
    void preservesWildcardNotationWhenRenderingAnInvalidPathWarning() throws Exception {
        var config = config(rule("personen[*]..name", "string"));

        var layout = node.getTestingLayout(testingContext(config));
        var warning = layout.findChild("example-data-warning", AlertContentElement.class).orElseThrow();

        assertEquals("""
                <p>Der Datenschlüssel „personen[*]..name“ in Regel 1 ist ungültig. Gültige Beispiele sind person.name, personen[0].name und personen[*].name.</p>
                """, MarkdownRenderer.renderHtml(warning.getText()));
    }

    @Test
    void shouldBuildExamplesForNestedArraysAndBoundPreviewAllocation() throws Exception {
        var rule = rule("matrix[1][*].name", "string");
        var config = config(rule);
        var context = testingContext(config);
        var layout = node.getTestingLayout(context);
        var introduction = assertInstanceOf(RichTextContentElement.class, layout.getChildren().getFirst());
        assertTrue(introduction.getContent().startsWith("Führen Sie einen Testvorgang"));
        var example = example(config);
        assertEquals("example", ProcessDataValueUtils.resolveDestinationKeyValue(example, "matrix[1][0].name"));
        assertEquals("valid", execute(new ProcessExecutionData().addProcessData(example), config).getViaPort());

        rule.path = "matrix[2147483647].name";
        var warning = node.getTestingLayout(context).findChild("example-data-warning", AlertContentElement.class).orElseThrow();
        assertEquals(AlertType.Warning, warning.getAlertType());
        assertTrue(warning.getText().contains("1000 Einträge"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void showsExamplesThatMeetPresenceAndTypeRequirementsInEitherOrder(boolean reversed) throws Exception {
        var rules = new ArrayList<>(List.of(
                rule("amount", "any"), rule("amount", "number"),
                rule("notice", "null"), rule("notice", "any")
        ));
        var config = new DataTypeValidationControlNodeConfig();
        config.rules = reversed ? rules.reversed() : rules;

        var example = example(config);
        assertInstanceOf(Number.class, example.get("amount"));
        assertTrue(example.containsKey("notice"));
        assertNull(example.get("notice"));
        assertEquals("valid", execute(new ProcessExecutionData().addProcessData(example), config).getViaPort());
    }

    @Test
    void showsExamplesThatApplyWildcardRulesToGapsAndFixedEntries() throws Exception {
        var config = config(
                rule("people", "array"),
                rule("people[*].name", "any"),
                rule("people[*].name", "string"),
                rule("people[2]", "object"),
                rule("people[2].age", "number")
        );

        var example = example(config);
        assertEquals(List.of(Map.of("name", "example"), Map.of("name", "example"), Map.of("name", "example", "age", 123)),
                example.get("people"));
        assertEquals("valid", execute(new ProcessExecutionData().addProcessData(example), config).getViaPort());
    }

    @Test
    void showsAnEmptyListWhenWildcardRulesCanOnlyBeSatisfiedWithoutEntries() throws Exception {
        var config = config(rule("people[*].name", "string"), rule("people[*].name", "number"));

        var example = example(config);
        assertEquals(Map.of("people", List.of()), example);
        var result = execute(new ProcessExecutionData().addProcessData(example), config);
        assertEquals("valid", result.getViaPort());
        assertEquals(0, result.getNodeData().get("validatedValueCount"));

        var layout = node.getTestingLayout(testingContext(config));
        var hint = layout.findChild("example-empty-lists", AlertContentElement.class).orElseThrow();
        assertEquals(AlertType.Info, hint.getAlertType());
        assertTrue(hint.getText().contains("keine Einträge zu prüfen"));
    }

    @Test
    void includesAnExplicitNullListEntryInTheExample() throws Exception {
        var config = config(rule("items[*]", "any"), rule("items[*]", "null"));

        var example = example(config);
        var items = assertInstanceOf(List.class, example.get("items"));
        assertEquals(1, items.size());
        assertNull(items.getFirst());
        var result = execute(new ProcessExecutionData().addProcessData(example), config);
        assertEquals("valid", result.getViaPort());
        assertEquals(2, result.getNodeData().get("validatedValueCount"));
    }

    @Test
    void warnsWhenWildcardRulesConflictOnARequiredListEntry() throws Exception {
        var config = config(rule("people[*].name", "string"), rule("people[*].name", "number"), rule("people[0]", "any"));

        var layout = node.getTestingLayout(testingContext(config));
        assertTrue(layout.findChild("example-data", RichTextContentElement.class).isEmpty());
        var warning = layout.findChild("example-data-warning", AlertContentElement.class).orElseThrow();
        assertEquals("Die Regeln 1 und 2 verlangen für „$.people[0].name“ unterschiedliche Datentypen („Text“ und „Zahl“).",
                MarkdownRenderer.renderPlainText(warning.getText()));
    }

    private ProcessNodeDefinitionTestingLayoutContext<DataTypeValidationControlNodeConfig> testingContext(
            DataTypeValidationControlNodeConfig config
    ) {
        return new ProcessNodeDefinitionTestingLayoutContext<>(
                new UserEntity(), new ProcessEntity(), new ProcessVersionEntity(), new ProcessNodeEntity(),
                new ProcessTestClaimEntity(), config
        );
    }

    private ProcessNodeExecutionResultTaskCompleted execute(ProcessExecutionData data, String path) throws Exception {
        return execute(data, path, "string");
    }

    private ProcessNodeExecutionResultTaskCompleted execute(ProcessExecutionData data, String path, String expectedType) throws Exception {
        return execute(data, config(rule(path, expectedType)));
    }

    private ProcessNodeExecutionResultTaskCompleted execute(ProcessExecutionData data, DataTypeValidationControlNodeConfig config) throws Exception {
        return execute(new ProcessNodeEntity(), data, config);
    }

    private ProcessNodeExecutionResultTaskCompleted execute(ProcessNodeEntity stored, ProcessExecutionData data,
                                                           DataTypeValidationControlNodeConfig config) throws Exception {
        var context = new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), stored,
                new ProcessInstanceEntity(), new ProcessInstanceTaskEntity(), null, data, config);
        return assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context));
    }

    private static ElementDerivationService derivationService() {
        return new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of()),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperFactory.getInstance()),
                new InputVariableResolver(),
                mock(AssetSelectionValidationService.class)
        );
    }

    private static DataTypeValidationRuleConfig rule(String path, String expectedType) {
        var rule = new DataTypeValidationRuleConfig();
        rule.path = path;
        rule.expectedType = expectedType;
        return rule;
    }

    private static DataTypeValidationControlNodeConfig config(DataTypeValidationRuleConfig... rules) {
        var config = new DataTypeValidationControlNodeConfig();
        config.rules = List.of(rules);
        return config;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> example(DataTypeValidationControlNodeConfig config) throws Exception {
        var layout = node.getTestingLayout(testingContext(config));
        var content = layout.findChild("example-data", RichTextContentElement.class).orElseThrow().getContent();
        var json = content.substring(content.indexOf("```json\n") + 8, content.lastIndexOf("```")).trim();
        return JsonMapperFactory.getInstance().readValue(json, Map.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> errors(ProcessNodeExecutionResultTaskCompleted result) {
        return (List<Map<String, Object>>) result.getNodeData().get("errors");
    }

    private String summary(ProcessNodeExecutionResultTaskCompleted result) {
        return node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                new DataTypeValidationControlNodeConfig(),
                new ProcessNodeEntity(),
                new ProcessInstanceEntity(),
                new ProcessInstanceTaskEntity().setNodeData(result.getNodeData()),
                null, null, null, result.getViaPort()
        ));
    }
}
