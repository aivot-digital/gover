package de.aivot.prosuna.backend.plugins.core.v1.nodes.flow;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.SelectInputPresentation;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IfFlowControlNodeV1Test {
    private final JavascriptEngineFactoryService javascript = new JavascriptEngineFactoryService(List.of());
    private final NoCodeEvaluationService noCode = new NoCodeEvaluationService(List.of(
            new CommonOperatorsV1(null, null, new BusinessTime(ZoneId.of("Europe/Berlin"), Clock.systemUTC()))
    ));
    private final IfFlowControlNodeV1 node = new IfFlowControlNodeV1(
            javascript,
            noCode
    );
    private final ElementDerivationService derivationService = new ElementDerivationService(
            javascript,
            noCode,
            new ElementDataTransformService(),
            new CodeListElementOptionsService(null, null),
            new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
            new InputVariableResolver(),
            mock(AssetSelectionValidationService.class)
    );

    @Test
    void shouldOfferBothConditionTypesAsRadioOptionsWithNoCodeAsDefault() throws Exception {
        var layout = layout(new ProcessNodeEntity());
        var selection = layout.findChild(FlowConditionSupport.CONDITION_TYPE_FIELD_ID, SelectInputElement.class).orElseThrow();

        assertEquals(SelectInputPresentation.Radio, selection.getPresentation());
        assertEquals(Boolean.TRUE, selection.getToggleButtons());
        assertEquals(List.of("no-code", "low-code"), selection.getOptions().stream().map(SelectInputElementOption::getValue).toList());
        assertEquals(List.of("No-Code", "Low-Code (JavaScript)"), selection.getOptions().stream().map(SelectInputElementOption::getLabel).toList());
        assertEquals("no-code", assertInstanceOf(NoCodeStaticValue.class, selection.getValue().getNoCode()).getValue());
    }

    @Test
    void shouldSelectThePortFromTheConfiguredConditionType() throws Exception {
        var executionData = new ProcessExecutionData().addProcessData("betrag", 1000);
        var noCode = new IfFlowControlNodeV1Config();
        noCode.conditionType = FlowConditionSupport.CONDITION_TYPE_VALUE_NO_CODE;
        noCode.conditionNoCode = new NoCodeInputElementItem(new NoCodeStaticValue(true));
        noCode.condition = "false";
        var noCodeResult = execute(noCode, executionData);
        assertEquals("true", noCodeResult.getViaPort());
        assertEquals(Map.of("betrag", 1000), noCodeResult.getProcessData());

        var lowCode = new IfFlowControlNodeV1Config();
        lowCode.conditionType = FlowConditionSupport.CONDITION_TYPE_VALUE_LOW_CODE;
        lowCode.condition = "$.betrag > 1000";
        var result = execute(lowCode, executionData);
        assertEquals("false", result.getViaPort());
        assertEquals(Map.of("betrag", 1000), result.getProcessData());
        assertEquals(Map.of(
                "conditionExpression", "$.betrag > 1000",
                "conditionEvaluated", "false",
                "conditionValue", false
        ), result.getNodeData());
    }

    @Test
    void shouldFallBackToLowCodeForLegacyNodesWithoutConditionType() throws Exception {
        var legacy = new IfFlowControlNodeV1Config();
        legacy.condition = "true";
        assertEquals("true", execute(legacy).getViaPort());
    }

    @Test
    void shouldRequireTheSelectedConditionEvenWhenAnOldScriptIsAvailable() {
        var config = new IfFlowControlNodeV1Config();
        config.conditionType = "no-code";
        config.condition = "true";

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> execute(config));
    }

    @ParameterizedTest
    @EnumSource(value = InputModeEvaluationContext.class, names = {"Authoring", "Runtime"})
    void shouldDeriveTheLegacyScriptBeforeEvaluatingTheCondition(InputModeEvaluationContext context) throws Exception {
        var values = new AuthoredElementValues().putLiteral("condition", "true");
        var savedNode = new ProcessNodeEntity().setConfiguration(values);

        var derived = derive(savedNode, values, context);

        assertFalse(derived.hasAnyError());
        assertEquals(Boolean.TRUE, derived.getElementStates().get("condition").getVisible());
        assertEquals(Boolean.FALSE, derived.getElementStates().get("conditionNoCode").getVisible());
        var config = mapConfiguration(derived);
        assertEquals("low-code", config.conditionType);
        assertEquals("true", config.condition);
        assertEquals("true", execute(config).getViaPort());
        assertFalse(values.containsKey("conditionType"));
    }

    @Test
    void shouldKeepLowCodeWhenResavingALegacyScriptWithoutAType() throws Exception {
        var savedNode = new ProcessNodeEntity().setConfiguration(new AuthoredElementValues().putLiteral("condition", "true"));
        var draft = savedNode.getConfiguration().clone().putLiteral("condition", "false");

        var authoring = derive(savedNode, draft, InputModeEvaluationContext.Authoring);
        assertFalse(authoring.hasAnyError());
        assertEquals("false", mapConfiguration(authoring).condition);

        var mapper = JsonMapperTestUtils.createMapper();
        savedNode.setConfiguration(mapper.readValue(mapper.writeValueAsString(draft), AuthoredElementValues.class));
        var runtime = derive(savedNode, savedNode.getConfiguration(), InputModeEvaluationContext.Runtime);
        assertFalse(runtime.hasAnyError());
        assertEquals("false", execute(mapConfiguration(runtime)).getViaPort());
    }

    @Test
    void shouldPrefillLowCodeWhenImportingALegacyScript() throws Exception {
        var legacy = new AuthoredElementValues().putLiteral("condition", "false");

        var imported = node.prefillConfigurationOnImport(legacy);

        assertEquals("low-code", imported.getLiteral("conditionType"));
        assertEquals("false", imported.getLiteral("condition"));
        assertFalse(legacy.containsKey("conditionType"));
        assertEquals(imported, node.prefillConfigurationOnImport(imported));
        var derived = derive(new ProcessNodeEntity().setConfiguration(imported), imported, InputModeEvaluationContext.Runtime);
        assertFalse(derived.hasAnyError());
        assertEquals("false", execute(mapConfiguration(derived)).getViaPort());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecognizeALegacyScriptBesideAnEmptyNoCodeInput(boolean roundTripThroughJson) throws Exception {
        var values = new AuthoredElementValues()
                .putLiteral("condition", "true")
                .putLiteral("conditionNoCode", new NoCodeInputElementItem());
        if (roundTripThroughJson) {
            var mapper = JsonMapperTestUtils.createMapper();
            values = mapper.readValue(mapper.writeValueAsString(values), AuthoredElementValues.class);
        }

        assertEquals("low-code", node.prefillConfigurationOnImport(values).getLiteral("conditionType"));
        var derived = derive(new ProcessNodeEntity().setConfiguration(values), values, InputModeEvaluationContext.Authoring);
        assertFalse(derived.hasAnyError());
        assertEquals("true", execute(mapConfiguration(derived)).getViaPort());
    }

    @Test
    void shouldPreferAnExistingNoCodeExpressionWhenTheConditionTypeIsMissing() throws Exception {
        var values = new AuthoredElementValues()
                .putLiteral("condition", "true")
                .putLiteral("conditionNoCode", new NoCodeInputElementItem(new NoCodeStaticValue(false)));

        assertFalse(node.prefillConfigurationOnImport(values).containsKey("conditionType"));
        var derived = derive(new ProcessNodeEntity().setConfiguration(values), values, InputModeEvaluationContext.Runtime);
        assertFalse(derived.hasAnyError());
        assertEquals("false", execute(mapConfiguration(derived)).getViaPort());
    }

    @Test
    void shouldKeepAnExplicitNoCodeSelectionAlongsideAnOldScript() throws Exception {
        var selected = new AuthoredElementValues()
                .putLiteral("conditionType", "no-code")
                .putLiteral("condition", "false")
                .putLiteral("conditionNoCode", new NoCodeInputElementItem(new NoCodeStaticValue(true)));
        var imported = node.prefillConfigurationOnImport(selected);

        assertEquals(selected, imported);
        var derived = derive(new ProcessNodeEntity().setConfiguration(imported), imported, InputModeEvaluationContext.Runtime);
        assertFalse(derived.hasAnyError());
        assertEquals(Boolean.FALSE, derived.getElementStates().get("condition").getVisible());
        assertEquals("true", execute(mapConfiguration(derived)).getViaPort());
    }

    @Test
    void shouldRespectNoCodeChosenWhileEditingALegacyCondition() throws Exception {
        var stored = new AuthoredElementValues().putLiteral("condition", "false");
        var draft = stored.clone()
                .putLiteral("conditionType", "no-code")
                .putLiteral("conditionNoCode", new NoCodeInputElementItem(new NoCodeStaticValue(true)));

        var derived = derive(new ProcessNodeEntity().setConfiguration(stored), draft, InputModeEvaluationContext.Authoring);

        assertFalse(derived.hasAnyError());
        assertEquals(Boolean.FALSE, derived.getElementStates().get("condition").getVisible());
        assertEquals("true", execute(mapConfiguration(derived)).getViaPort());
    }

    @Test
    void shouldRejectNonBooleanLowCodeResults() {
        assertTrue(lowCodeError("'ja'").contains("Die Low-Code-Bedingung der bedingten Verzweigung konnte nicht ausgewertet werden. Prüfen Sie das Skript und sein Ergebnis."));
        assertTrue(lowCodeError("undefined").contains("Die Low-Code-Bedingung der bedingten Verzweigung muss true (erfüllt) oder false (nicht erfüllt) ergeben."));
    }

    private String lowCodeError(String condition) {
        var config = new IfFlowControlNodeV1Config();
        config.conditionType = FlowConditionSupport.CONDITION_TYPE_VALUE_LOW_CODE;
        config.condition = condition;
        return assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> execute(config)).getMessage();
    }

    private ConfigLayoutElement layout(ProcessNodeEntity savedNode) throws Exception {
        return node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), savedNode));
    }

    private DerivedRuntimeElementData derive(ProcessNodeEntity savedNode,
                                             AuthoredElementValues authoredValues,
                                             InputModeEvaluationContext context) throws Exception {
        var request = new ElementDerivationRequest(layout(savedNode), authoredValues, new ElementDerivationOptions());
        return derivationService.derive(request, context);
    }

    private IfFlowControlNodeV1Config mapConfiguration(DerivedRuntimeElementData data) throws Exception {
        return ElementPOJOMapper.mapToPOJO(data.getEffectiveValues(), node.getNodeConfigurationClass());
    }

    private ProcessNodeExecutionResultTaskCompleted execute(IfFlowControlNodeV1Config config) throws Exception {
        return execute(config, new ProcessExecutionData());
    }

    @SuppressWarnings("unchecked")
    private ProcessNodeExecutionResultTaskCompleted execute(IfFlowControlNodeV1Config config, ProcessExecutionData executionData) throws Exception {
        ProcessNodeExecutionInitContext<IfFlowControlNodeV1Config> context =
                mock(ProcessNodeExecutionInitContext.class);
        when(context.getCurrentProcessExecutionData()).thenReturn(executionData);
        when(context.getConfigurationOfExecutingNode()).thenReturn(config);
        return assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context));
    }
}
