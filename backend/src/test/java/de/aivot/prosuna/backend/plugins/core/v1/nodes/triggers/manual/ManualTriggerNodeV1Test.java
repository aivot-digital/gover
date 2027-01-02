package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IconSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.*;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class ManualTriggerNodeV1Test {
    private final JsonMapper previous = JsonMapperTestUtils.installMapper();
    private final ManualTriggerNodeV1 definition = new ManualTriggerNodeV1();
    private final ProcessNodeEntity node = new ProcessNodeEntity().setId(3).setName("Anruf").setDataKey("start");
    private final ManualTriggerConfigV1 config = new ManualTriggerConfigV1();
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setStarted(Instant.parse("2026-10-01T10:00:00Z"));

    @AfterEach
    void restoreMapper() {
        JsonMapperTestUtils.restoreMapper(previous);
    }

    @Test
    void acceptsOptionalStaffLayoutAndAnnouncesMappedFields() throws Exception {
        var process = new ProcessEntity();
        var version = new ProcessVersionEntity();
        var layout = definition.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(null, process, version, node));
        var icon = layout.findChild(ManualTriggerConfigV1.ICON_FIELD_ID, IconSelectInputElement.class).orElseThrow();
        assertEquals(ElementType.IconSelectInput, icon.getType());
        assertFalse(Boolean.TRUE.equals(icon.getRequired()));
        var input = layout.findChild(ManualTriggerConfigV1.UI_DEFINITION_FIELD_ID, UiDefinitionInputElement.class).orElseThrow();
        assertEquals(ElementType.GroupLayout, input.getElementType());
        assertEquals(ElementDisplayContext.StaffFacing, input.getDisplayContext());
        assertFalse(Boolean.TRUE.equals(input.getRequired()));
        var ports = definition.getPorts(config);
        assertEquals(1, ports.size());
        assertEquals("output", ports.getFirst().key());
        var metadata = ProcessNodeDefinitionMetadata.empty();
        assertTrue(definition.getMetadata(node, config, metadata).forwardedProcessDataKeys().isEmpty());

        config.uiDefinition = new GroupLayoutElement();
        config.uiDefinition.setId("start");
        var field = new TextInputElement();
        field.setId("name");
        field.setLabel("Name");
        field.setDestinationKey("person.name");
        config.uiDefinition.addChild(field);
        var stored = new EffectiveElementValues();
        stored.put(ManualTriggerConfigV1.ICON_FIELD_ID, "call");
        stored.put(ManualTriggerConfigV1.UI_DEFINITION_FIELD_ID, JsonMapperFactory.getInstance().convertValue(config.uiDefinition, Map.class));
        var restored = ElementPOJOMapper.mapToPOJO(stored, ManualTriggerConfigV1.class);
        assertEquals("call", restored.icon);
        assertEquals("person.name", restored.uiDefinition.findChild("name", TextInputElement.class).orElseThrow().getDestinationKey());
        assertEquals(ports, definition.getPorts(config));
        assertEquals("person.name", definition.getMetadata(node, config, metadata).forwardedProcessDataKeys().getFirst().processDataKey());
        assertEquals(ManualTriggerConfigV1.UI_DEFINITION_FIELD_ID, definition.getMetadata(node, config, metadata).reusableUiDefinitions().getFirst().fieldId());
        for (var phase : ProcessNodeConfigurationValidationPhase.values()) {
            assertNull(definition.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(node, config,
                    DerivedRuntimeElementData.empty(), phase)));
        }
        var values = new AuthoredElementValues();
        values.putLiteral(ManualTriggerConfigV1.ICON_FIELD_ID, "call");
        assertEquals("call", definition.cleanConfigurationForExport(values).getLiteral(ManualTriggerConfigV1.ICON_FIELD_ID));
        values.putLiteral(ManualTriggerConfigV1.UI_DEFINITION_FIELD_ID, config.uiDefinition);
        assertEquals(config.uiDefinition, definition.cleanConfigurationForExport(values).getLiteral(ManualTriggerConfigV1.UI_DEFINITION_FIELD_ID));
        assertFalse(definition.getTestingLayout(new ProcessNodeDefinitionTestingLayoutContext<>(new UserEntity(), process,
                version, node, new ProcessTestClaimEntity(), config)).getChildren().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void completesViaOutputAndKeepsActorAndUnmappedValuesOutOfProcessData(boolean withData) throws Exception {
        var data = withData ? Map.of("person", Map.of("name", "Ada")) : Map.of();
        var values = withData ? Map.of("name", "Ada", "note", "intern") : Map.of();
        instance.setInitialPayload(Map.of("data", data, "unmapped", values, "startedByUserId", "abc", "startedByName", "Kim"));
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, definition.init(context()));
        assertEquals("output", result.getViaPort());
        assertEquals(data, result.getProcessData());
        assertEquals(values, result.getNodeData().get("unmapped"));
        assertEquals("abc", result.getNodeData().get("startedByUserId"));
        assertEquals(instance.getStarted().toString(), result.getNodeData().get("started"));
        assertEquals(definition.getOutputs().stream().map(ProcessNodeOutput::key).collect(Collectors.toSet()), result.getNodeData().keySet());
        assertEquals(result.getNodeData(), definition.init(context()).getNodeData());
        var summary = definition.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(config, node, instance,
                new ProcessInstanceTaskEntity().setNodeData(result.getNodeData()), null, null, null, "output"));
        assertTrue(summary.contains("„Kim“ hat den Vorgang"));
        assertFalse(summary.contains("intern"));
    }

    @Test
    void rejectsMalformedStartData() {
        for (var payload : List.<Map<String, Object>>of(Map.of(), Map.of("data", "bad", "unmapped", Map.of(), "startedByUserId", "abc"),
                Map.of("data", Map.of(), "unmapped", Map.of(), "startedByUserId", ""))) {
            instance.setInitialPayload(payload);
            assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> definition.init(context()));
        }
    }

    private ProcessNodeExecutionInitContext<ManualTriggerConfigV1> context() {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), node, instance,
                new ProcessInstanceTaskEntity(), null, new ProcessExecutionData(), config);
    }
}
