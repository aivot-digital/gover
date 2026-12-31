package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CodeInputElement;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LowCodeActionNodeV1Test {
    private final LowCodeActionNodeV1 node = new LowCodeActionNodeV1(new JavascriptEngineFactoryService(List.of()));

    @Test
    void getInitialConfiguration_ShouldPreserveExistingProcessData() throws Exception {
        var initialConfiguration = node.getInitialConfiguration();

        var codeValue = assertInstanceOf(
                LiteralAuthoredInputValue.class,
                initialConfiguration.get(LowCodeActionNodeV1.LowCodeActionNodeConfig.CODE)
        );
        var code = assertInstanceOf(String.class, codeValue.value());

        try (var engine = new JavascriptEngine(List.of())) {
            var result = engine
                    .registerGlobalObject("$", Map.of("existing", 42))
                    .evaluateCode(new JavascriptCode().setCode(code));

            assertEquals(Map.of("existing", 42), result.asMap());
        }
    }

    @Test
    void getConfigurationLayout_ShouldExplainProcessDataReplacement() throws Exception {
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null,
                new ProcessEntity(),
                new ProcessVersionEntity(),
                new ProcessNodeEntity()
        ));

        var codeInput = assertInstanceOf(CodeInputElement.class, layout.getChildren().getFirst());
        assertEquals("Low-Code-Skript (JavaScript)", codeInput.getLabel());
        assertTrue(codeInput.getHint().contains("...$"));

        var notice = assertInstanceOf(AlertContentElement.class, layout.getChildren().get(1));
        assertEquals(AlertType.Info, notice.getAlertType());
        assertTrue(notice.getText().contains("Das Ergebnisobjekt ersetzt die bisherigen Vorgangsdaten vollständig."));
    }

    @Test
    void getPorts_ShouldOfferSingleOutput() {
        var ports = node.getPorts(new LowCodeActionNodeV1.LowCodeActionNodeConfig());

        assertEquals(List.of("output"), ports.stream().map(ProcessNodePort::key).toList());
    }

    /** Scripts replace all process data and may change attachments, which is not allowed outside the transaction. */
    @Test
    void runsOutsideTransaction_ShouldKeepScriptsInTheTransaction() {
        assertFalse(node.runsOutsideTransaction());
    }

    @Test
    void init_ShouldReplaceProcessDataWithScriptObjectAndStoreDeclaredOutputs() throws Exception {
        var execData = execData();

        var result = execute(execData, """
                console.log("berechnet");
                console.error("Hinweis");
                ({ anzahl: $.anzahl, gesamtbetrag: $.anzahl * $.einzelpreis });
                """);

        assertEquals("output", result.getViaPort());
        assertEquals(Map.of("anzahl", 3, "gesamtbetrag", 30), result.getProcessData());
        assertEquals(
                node.getOutputs().stream().map(ProcessNodeOutput::key).toList(),
                List.copyOf(result.getNodeData().keySet())
        );
        assertEquals("berechnet\n", result.getNodeData().get("stdout"));
        assertEquals("Hinweis\n", result.getNodeData().get("stderr"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "({ ...$, ergaenzt: true })",
            "$.ergaenzt = true; $",
            "Object.assign(Object.create(null), $, { ergaenzt: true })",
    })
    void init_ShouldAcceptPlainObjectResults(String code) throws Exception {
        var result = execute(execData(), code);

        assertEquals(Map.of("anzahl", 3, "einzelpreis", 10, "ergaenzt", true), result.getProcessData());
    }

    @Test
    void init_ShouldClearProcessDataForExplicitlyEmptyObject() throws Exception {
        var result = execute(execData(), "({})");

        assertEquals(Map.of(), result.getProcessData());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "undefined", "$.anzahl = 4; console.log($.anzahl)"})
    void init_ShouldKeepProcessDataForNullOrUndefined(String code) throws Exception {
        var execData = execData();

        var result = execute(execData, code);

        assertEquals("output", result.getViaPort());
        assertEquals(Map.of("anzahl", 3, "einzelpreis", 10), result.getProcessData());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "42 | Zahl",
            "true | Wahrheitswert",
            "$.person = { name: \"Erika\" }; $.person.name = \"Erika\" | Text",
            "[1, 2] | Liste",
            "new Date(0) | Date",
            "new Map([[\"anzahl\", 1]]) | Map",
            "(async () => ({ ...$ }))() | Promise",
            "() => ({ ...$ }) | Funktion",
    })
    void init_ShouldRejectResultsThatAreNoPlainObject(String code, String expectedType) {
        var execData = execData();

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> execute(execData, code)
        );

        assertTrue(exception.getMessage().contains("Erhaltenes Ergebnis: " + expectedType + "."));
        assertEquals(Map.of("anzahl", 3, "einzelpreis", 10), execData.getProcessData());
    }

    @Test
    void init_ShouldNameOnlyTheTypeOfAnAssignedValue() {
        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> execute(execData(), "$.email = \"erika.mustermann@example.org\"")
        );

        // The assigned value can be process data, so the message must not repeat it.
        assertTrue(exception.getMessage().contains("Erhaltenes Ergebnis: Text."));
        assertTrue(exception.getMessage().contains("Endet das Skript mit einer Zuweisung"));
        assertFalse(exception.getMessage().contains("erika.mustermann"));
    }

    @Test
    void init_ShouldFailForScriptErrors() {
        assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> execute(execData(), "throw new Error(\"Skriptfehler\")")
        );
    }

    private static ProcessExecutionData execData() {
        return new ProcessExecutionData()
                .addProcessData(new HashMap<>(Map.of("anzahl", 3, "einzelpreis", 10)));
    }

    private ProcessNodeExecutionResultTaskCompleted execute(ProcessExecutionData execData, String code) throws Exception {
        var config = new LowCodeActionNodeV1.LowCodeActionNodeConfig();
        config.code = code;

        @SuppressWarnings("unchecked")
        ProcessNodeExecutionInitContext<LowCodeActionNodeV1.LowCodeActionNodeConfig> context =
                mock(ProcessNodeExecutionInitContext.class);
        when(context.getCurrentProcessExecutionData()).thenReturn(execData);
        when(context.getConfigurationOfExecutingNode()).thenReturn(config);
        return assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context));
    }
}
