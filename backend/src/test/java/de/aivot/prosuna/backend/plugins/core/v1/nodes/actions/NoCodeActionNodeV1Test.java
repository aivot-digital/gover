package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperator;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperand;
import de.aivot.prosuna.backend.nocode.models.NoCodeProcessDataReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.nocode.providers.NoCodeOperatorsProvider;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.DataTypeValidationControlNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.math.NoCodeAddOperator;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElementItem;
import jakarta.annotation.Nonnull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NoCodeActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;

    private NoCodeActionNodeV1 node;
    private ZoneId originalZone;

    @BeforeEach
    void setUp() {
        originalZone = ApplicationTimeZone.getZoneId();
        ApplicationTimeZone.configure(ZoneId.of("Europe/Berlin"));
        node = new NoCodeActionNodeV1(new NoCodeEvaluationService(List.of()), JsonMapper.builder().build());
    }

    @Test
    void configurationLayout_VariablesAreSortableBecauseTheyRunInOrder() throws Exception {
        ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(NoCodeActionNodeV1Config.class);

        var variables = layout.findChild("variables", ReplicatingContainerLayoutElement.class).orElseThrow();

        assertEquals(Boolean.TRUE, variables.getSortable());
        assertEquals(Boolean.TRUE, layout.findChild("name", ProcessDataKeyInputElement.class).orElseThrow().getDisableWildCards());
    }

    @Test
    void getOutputs_ShouldExposeStructuredVariableTypes() {
        var variablesOutput = node
                .getOutputs()
                .stream()
                .filter(output -> "variables".equals(output.key()))
                .findFirst()
                .orElseThrow();
        var variableCountOutput = node
                .getOutputs()
                .stream()
                .filter(output -> "variableCount".equals(output.key()))
                .findFirst()
                .orElseThrow();

        assertEquals(
                "Array<{ rowIndex: number; configuredPath: string; resolvedPath: string; wildcardIndices: Array<number>; resultName?: string; " +
                        "targetType: \"any\" | \"string\" | \"number\" | \"boolean\" | \"date\" | \"time\" | \"datetime\"; value: unknown; }>",
                variablesOutput.typeDefinition()
        );
        assertEquals("number", variableCountOutput.typeDefinition());
    }

    @Test
    void sharedDataTypesUseTheSameLabelsAsDataValidation() throws Exception {
        var context = new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity(), new ProcessVersionEntity(), processNode()
        );
        var conversionLabels = node.getConfigurationLayout(context)
                .findChild("targetType", SelectInputElement.class).orElseThrow().getOptions().stream()
                .collect(Collectors.toMap(SelectInputElementOption::getValue, SelectInputElementOption::getLabel));
        var validationLabels = new DataTypeValidationControlNodeV1().getConfigurationLayout(context)
                .findChild("expectedType", SelectInputElement.class).orElseThrow().getOptions().stream()
                .collect(Collectors.toMap(SelectInputElementOption::getValue, SelectInputElementOption::getLabel));

        for (var expected : Map.of("string", "Text", "number", "Zahl", "boolean", "Ja/Nein").entrySet()) {
            assertEquals(expected.getValue(), conversionLabels.get(expected.getKey()));
            assertEquals(validationLabels.get(expected.getKey()), conversionLabels.get(expected.getKey()));
        }
        assertEquals("Unverändert", conversionLabels.get("any"));
        assertEquals("Beliebig (nur Vorhandensein)", validationLabels.get("any"));
    }

    @AfterEach
    void tearDown() {
        ApplicationTimeZone.configure(originalZone);
    }

    @Test
    void getMetadata_ShouldNormalizeValidPathsAndSkipInvalidPaths() {
        var processNode = processNode();
        var configuration = configuration(
                variable("result.total", null),
                variable(" $.result.date ", null),
                variable("result..invalid", null),
                variable("result.total", null),
                variable("items[0].name", null),
                variable("items[0].name", null),
                variable("items[*].name", null),
                named("row", "unavailable", "results[*].name", new NoCodeStaticValue("Ada")),
                variable(" ", null),
                null
        );

        var metadata = node.getMetadata(
                processNode,
                configuration,
                ProcessNodeDefinitionMetadata
                        .empty()
                        .addForwardedProcessDataKey("existing", "existing", null, processNode)
        );

        assertEquals(
                List.of(
                        new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey("existing", "existing", null, processNode),
                        new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey("result.total", "result.total", null, processNode),
                        new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey("result.date", "result.date", null, processNode),
                        new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey("result.total", "result.total", null, processNode),
                        new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey("items[0].name", "items[0].name", null, processNode),
                        new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey("items[0].name", "items[0].name", null, processNode),
                        new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey("items[*].name", "items[*].name", null, processNode)
                ),
                metadata.forwardedProcessDataKeys()
        );
    }

    @Test
    void init_ShouldWriteWildcardTargetsUsingMatchingIndices() throws Exception {
        var processData = new ProcessExecutionData()
                .addProcessData(Map.of(
                        "personen", List.of(
                                Map.of("name", "Renate", "alter", 22),
                                Map.of("name", "Gerda", "alter", 41)
                        )
                ));

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(new ProcessNodeExecutionInitContext<>(
                        logger(),
                        processNode(),
                        processInstance(),
                        task(),
                        null,
                        processData,
                        configuration(
                                variable(
                                        "personen[*].alterNeu",
                                        new NoCodeProcessDataReference("personen[*].alter")
                                )
                        )
                ))
        );

        @SuppressWarnings("unchecked")
        var personen = (List<Map<String, Object>>) result.getProcessData().get("personen");
        assertEquals(22, personen.getFirst().get("alterNeu"));
        assertEquals(41, personen.get(1).get("alterNeu"));

        @SuppressWarnings("unchecked")
        var variables = (List<Map<String, Object>>) result.getNodeData().get("variables");
        assertEquals(2, variables.size());
        assertEquals("personen[*].alterNeu", variables.getFirst().get("configuredPath"));
        assertEquals("personen[0].alterNeu", variables.getFirst().get("resolvedPath"));
        assertEquals(List.of(0), variables.getFirst().get("wildcardIndices"));
        assertEquals(22, variables.getFirst().get("value"));
        assertEquals("personen[1].alterNeu", variables.get(1).get("resolvedPath"));
        assertEquals(List.of(1), variables.get(1).get("wildcardIndices"));
        assertEquals(41, variables.get(1).get("value"));
        assertEquals(2, result.getNodeData().get("variableCount"));
    }

    @Test
    void init_ShouldRejectImplicitWildcardReferenceWithoutBinding() {
        var processData = new ProcessExecutionData()
                .addProcessData(Map.of(
                        "personen", List.of(
                                Map.of("alter", 22)
                        )
                ));

        var ex = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(new ProcessNodeExecutionInitContext<>(
                        logger(),
                        processNode(),
                        processInstance(),
                        task(),
                        null,
                        processData,
                        configuration(
                                variable(
                                        "result.alter",
                                        new NoCodeProcessDataReference("personen[*].alter")
                                )
                        )
                ))
        );

        assertTrue(ex.getMessage().contains("Platzhalter"), ex.getMessage());
        assertTrue(ex.getMessage().contains("Berechnung 1"), ex.getMessage());
    }

    @Test
    void summaryListsEveryWriteAndItsValueInOrder() throws Exception {
        var value = "Beispiel";
        var result = init(
                variable("result.first_value", new NoCodeStaticValue(value)),
                variable("result.second_value", new NoCodeProcessDataReference("result.first_value")),
                variable("result.second_value", new NoCodeProcessDataReference("result.second_value"))
        );

        assertEquals(Map.of("result", Map.of("first_value", value, "second_value", value)), result.getProcessData());
        assertEquals(3, result.getNodeData().get("variableCount"));
        var markdown = summary(result, "Ergebnis *bereitstellen*");

        assertEquals(
                "Die No-Code-Verarbeitung wurde abgeschlossen."
                        + "\n\nGespeicherte Ergebnisse\n:   3"
                        + "\n\nBerechnung 1\n:   Ergebnis (Text) \"Beispiel\"\n    \n    Speicherort result\\.first\\_value"
                        + "\n\nBerechnung 2\n:   Ergebnis (Text) \"Beispiel\"\n    \n    Speicherort result\\.second\\_value"
                        + "\n\nBerechnung 3\n:   Ergebnis (Text) \"Beispiel\"\n    \n    Speicherort result\\.second\\_value"
                        + "\n\nKurzbeschreibung\n:   Ergebnis \\*bereitstellen\\*",
                markdown
        );
    }

    @Test
    void summaryKeepsStructuredValuesInsideTheirResultDetail() throws Exception {
        var result = init(named("row-1", "bestell_positionen", "bestellung.positionen",
                new NoCodeStaticValue(Map.of("anzahl", 4))));

        assertEquals(
                "Die No-Code-Verarbeitung wurde abgeschlossen."
                        + "\n\nGespeicherte Ergebnisse\n:   1"
                        + "\n\nBerechnung 1 · bestell\\_positionen\n:   Ergebnis (Objekt)"
                        + "\n    \n    ~~~json\n    {\n      \"anzahl\" : 4\n    }\n    ~~~"
                        + "\n    \n    Speicherort bestellung\\.positionen"
                        + "\n\nKurzbeschreibung\n:   Bestellung auswerten",
                summary(result, "Bestellung auswerten")
        );
    }

    @Test
    void summaryUsesConfiguredTemporalFormats() throws Exception {
        var result = init(
                variable("date", "date", new NoCodeStaticValue("2026-11-27")),
                variable("time", "time", new NoCodeStaticValue("08:30")),
                variable("dateTime", "datetime", new NoCodeStaticValue("2026-11-27T08:30:00+01:00")),
                variable("unconverted", new NoCodeStaticValue(LocalDate.of(2026, 11, 27)))
        );

        var markdown = summary(result, null);
        assertTrue(markdown.contains("Berechnung 1\n:   Ergebnis (Datum) \"2026\\-11\\-27\""), markdown);
        assertTrue(markdown.contains("Berechnung 2\n:   Ergebnis (Uhrzeit) \"08:30:00\""), markdown);
        assertTrue(markdown.contains("Berechnung 3\n:   Ergebnis (Datum und Uhrzeit) \"2026\\-11\\-27T08:30:00\\+01:00\""), markdown);
        assertTrue(markdown.contains("Berechnung 4\n:   Ergebnis (Datum)"), markdown);
    }

    @Test
    void summaryFormatsDecimalResultsWithoutExponentsOrTrailingZeros() throws Exception {
        var zero = new BigDecimal("0E-8");
        var small = new BigDecimal("2.5E-7");
        var padded = new BigDecimal("2.50000000");
        var result = init(
                variable("zero", new NoCodeStaticValue(zero)),
                variable("small", new NoCodeStaticValue(small)),
                variable("padded", new NoCodeStaticValue(padded)),
                variable("structured", new NoCodeStaticValue(Map.of("values", List.of(small, padded))))
        );

        var markdown = summary(result, null);
        assertTrue(markdown.contains("Berechnung 1\n:   Ergebnis (Zahl) 0\n"), markdown);
        assertTrue(markdown.contains("Berechnung 2\n:   Ergebnis (Zahl) 0\\.00000025\n"), markdown);
        assertTrue(markdown.contains("Berechnung 3\n:   Ergebnis (Zahl) 2\\.5\n"), markdown);
        assertTrue(markdown.contains("\"values\" : [ 0.00000025, 2.50000000 ]"), markdown);
        assertEquals(Map.of("zero", zero, "small", small, "padded", padded,
                "structured", Map.of("values", List.of(small, padded))), result.getProcessData());
    }

    @Test
    void summaryUsesAPreviewWhenPlainDecimalWouldExceedTheValueLimit() throws Exception {
        var value = new BigDecimal("1E-2000");
        var result = init(variable("small", new NoCodeStaticValue(value)));

        var markdown = summary(result, null);
        assertTrue(markdown.contains("Ergebnis (Zahl) · Vollständiger Wert in den Elementdaten."), markdown);
        assertEquals(value, result.getProcessData().get("small"));
    }

    @Test
    void summaryReportsZeroResultsWithoutClaimingDataChanges() throws Exception {
        var result = init();

        assertEquals(Map.of(), result.getProcessData());
        assertEquals(0, result.getNodeData().get("variableCount"));
        assertEquals(List.of(), result.getNodeData().get("variables"));
        assertEquals(
                "Die No-Code-Verarbeitung wurde abgeschlossen."
                        + "\n\nGespeicherte Ergebnisse\n:   0",
                summary(result, "")
        );
    }

    @Test
    void invalidNumberConversionNamesTheCalculationAndKeepsTheCause() {
        var ex = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> init(variable("result.amount", "number", new NoCodeStaticValue("keine Zahl")))
        );

        assertTrue(ex.getMessage().contains("Berechnung 1"), ex.getMessage());
        assertTrue(ex.getMessage().contains("„Zahl“"), ex.getMessage());
        assertFalse(ex.getMessage().contains("NumberFormatException"), ex.getMessage());
        Throwable rootCause = ex;
        while (rootCause.getCause() != null) {
            rootCause = rootCause.getCause();
        }
        assertInstanceOf(NumberFormatException.class, rootCause);
    }

    @Test
    void init_ShouldPreserveBusinessLocalDateWhenCastingOffsetTimestampStringToDate() throws Exception {
        var result = init(variable(
                "localDate",
                "date",
                new NoCodeStaticValue("2026-05-09T00:00:00+02:00")
        ));

        assertEquals("2026-05-09", result.getProcessData().get("localDate"));

        @SuppressWarnings("unchecked")
        var variables = (List<Map<String, Object>>) result.getNodeData().get("variables");
        assertEquals("2026-05-09", variables.getFirst().get("value"));
    }

    @Test
    void init_ShouldPreserveBusinessLocalDateWhenCastingInstantToDate() throws Exception {
        var result = init(variable(
                "localDate",
                "date",
                new NoCodeStaticValue(Instant.parse("2026-05-08T22:00:00Z"))
        ));

        assertEquals("2026-05-09", result.getProcessData().get("localDate"));
    }

    @Test
    void init_ShouldUseBusinessTimezoneWhenCastingLocalDateToDateTime() throws Exception {
        var result = init(variable(
                "appointment",
                "datetime",
                new NoCodeStaticValue(LocalDate.of(2026, 5, 9))
        ));

        assertEquals("2026-05-09T00:00:00+02:00", result.getProcessData().get("appointment"));
    }

    @Test
    void init_ShouldUseBusinessTimezoneWhenCastingLocalDateTimeToDateTime() throws Exception {
        var result = init(variable(
                "appointment",
                "datetime",
                new NoCodeStaticValue(LocalDateTime.of(2026, 5, 9, 8, 30))
        ));

        assertEquals("2026-05-09T08:30:00+02:00", result.getProcessData().get("appointment"));
    }

    @Test
    void init_ShouldUseBusinessTimezoneWhenCastingLocalDateTimeToString() throws Exception {
        var result = init(variable(
                "appointment",
                "string",
                new NoCodeStaticValue(LocalDateTime.of(2026, 5, 9, 8, 30))
        ));

        assertEquals("2026-05-09T08:30:00+02:00", result.getProcessData().get("appointment"));
    }

    @Test
    void init_ShouldKeepTimeValuesZoneFree() throws Exception {
        var result = init(variable(
                "openingTime",
                "time",
                new NoCodeStaticValue(LocalTime.of(8, 30, 15))
        ));

        assertEquals("08:30:15", result.getProcessData().get("openingTime"));
    }

    @Test
    void init_ShouldCanonicalizeTimeValuesWithZeroSeconds() throws Exception {
        var result = init(
                variable("typedTime", "time", new NoCodeStaticValue("08:30")),
                variable("stringTime", "string", new NoCodeStaticValue(LocalTime.of(8, 30)))
        );

        assertEquals("08:30:00", result.getProcessData().get("typedTime"));
        assertEquals("08:30:00", result.getProcessData().get("stringTime"));
    }

    @Test
    void init_ShouldRejectNonexistentApplicationLocalDateTime() {
        assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> init(variable(
                        "appointment",
                        "datetime",
                        new NoCodeStaticValue(LocalDateTime.of(2026, 3, 29, 2, 30))
                ))
        );
    }

    @Nonnull
    @Test
    void initExposesNamedResultsAndResolvesEarlierCalculationsByRowId() throws Exception {
        var provider = mock(NoCodeOperatorsProvider.class);
        when(provider.getOperators()).thenReturn(new NoCodeOperator[]{new NoCodeAddOperator()});
        node = new NoCodeActionNodeV1(new NoCodeEvaluationService(List.of(provider)), JsonMapper.builder().build());
        var subtotal = named("row-1", "nettobetrag", null, new NoCodeStaticValue(10));
        var total = named("row-2", "gesamtbetrag", "$.rechnung.gesamtbetrag",
                NoCodeExpression.of("add", new NoCodeReference("calculation:row-1"), new NoCodeStaticValue(5)));

        var result = init(subtotal, total);

        assertEquals("output", result.getViaPort());
        assertEquals(Map.of("rechnung", Map.of("gesamtbetrag", new BigDecimal("15"))), result.getProcessData());
        assertEquals(Map.of("nettobetrag", 10, "gesamtbetrag", new BigDecimal("15")), result.getNodeData().get("results"));
        assertEquals(node.getOutputs().stream().map(output -> output.key()).collect(Collectors.toSet()), result.getNodeData().keySet());

        var metadata = node.getMetadata(processNode(), configuration(subtotal, total), ProcessNodeDefinitionMetadata.empty());
        assertEquals(List.of("results.nettobetrag", "results.gesamtbetrag"),
                metadata.inputVariables().stream().map(input -> input.path()).toList());
        assertEquals(List.of("rechnung.gesamtbetrag"),
                metadata.forwardedProcessDataKeys().stream().map(input -> input.processDataKey()).toList());
    }

    @Test
    void rejectsReferencesToLaterRowsAndDuplicateResultNames() {
        var subtotal = named("row-1", "nettobetrag", null, new NoCodeStaticValue(10));
        var total = named("row-2", "gesamtbetrag", null, new NoCodeReference("calculation:row-1"));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> init(total, subtotal));
        assertTrue(exception.getMessage().contains("weiter oben"), exception.getMessage());
        total.resultName = subtotal.resultName;
        exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> init(subtotal, total));
        assertTrue(exception.getMessage().contains("wird bereits verwendet"), exception.getMessage());
    }

    @Test
    void validationReportsAnUnavailableEarlierResult() {
        var subtotal = named("row-1", "nettobetrag", null, new NoCodeStaticValue(10));
        var total = named("row-2", "gesamtbetrag", null, new NoCodeReference("calculation:row-1"));

        for (var phase : ProcessNodeConfigurationValidationPhase.values()) {
            var valid = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                    processNode(), configuration(subtotal, total), new DerivedRuntimeElementData(), phase));
            assertNull(valid);

            var invalid = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                    processNode(), configuration(total, subtotal), new DerivedRuntimeElementData(), phase));
            assertTrue(invalid.get("variables").getFirst().contains("weiter oben"));
        }
    }

    @Test
    void acceptsPathOnlyRowsInBothValidationPhases() throws Exception {
        var pathOnly = variable("rechnung.nettobetrag", new NoCodeStaticValue(60));
        var configuration = configuration(pathOnly);

        for (var phase : ProcessNodeConfigurationValidationPhase.values()) {
            assertNull(node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                    processNode(), configuration, new DerivedRuntimeElementData(), phase)));
        }
        assertEquals(Map.of("rechnung", Map.of("nettobetrag", 60)), init(pathOnly).getProcessData());
    }

    @Test
    void requiresAResultNameWhenTheTargetPathIsMissing() {
        var incomplete = variable(null, new NoCodeStaticValue(60));
        var configuration = configuration(incomplete);

        for (var phase : ProcessNodeConfigurationValidationPhase.values()) {
            var problems = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                    processNode(), configuration, new DerivedRuntimeElementData(), phase));
            assertEquals(List.of("Berechnung 1: Geben Sie einen Ergebnisnamen oder einen Zielpfad an."), problems.get("variables"));
        }
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> init(incomplete));
    }

    @Test
    void legacyWildcardCopiesEachValueIndependentlyAndSkipsEmptyLists() throws Exception {
        var constant = new LinkedHashMap<>(Map.of("name", "Ada"));
        var copy = variable("items[*].person", new NoCodeStaticValue(constant));
        var edit = variable("items[0].person.name", new NoCodeStaticValue("Grace"));

        var result = init(new ProcessExecutionData().addProcessData(Map.of("items", List.of(Map.of(), Map.of()))), copy, edit);

        assertEquals(Map.of("items", List.of(
                Map.of("person", Map.of("name", "Grace")), Map.of("person", Map.of("name", "Ada"))
        )), result.getProcessData());
        var savedResults = assertInstanceOf(List.class, result.getNodeData().get("variables"));
        assertEquals(Map.of("name", "Ada"), assertInstanceOf(Map.class, savedResults.getFirst()).get("value"));

        var empty = init(new ProcessExecutionData().addProcessData(Map.of("items", List.of())), copy);
        assertEquals(0, empty.getNodeData().get("variableCount"));
    }

    @Test
    void preservesEarlierObjectResultsAndDoesNotMutateConstantOperands() throws Exception {
        var constant = new LinkedHashMap<>(Map.of("name", "Ada"));
        var first = named("row-1", "person", "copy", new NoCodeStaticValue(constant));
        var edit = variable("copy.name", new NoCodeStaticValue("Grace"));

        var result = init(first, edit);

        assertEquals(Map.of("name", "Ada"), constant);
        assertEquals(Map.of("copy", Map.of("name", "Grace")), result.getProcessData());
        assertEquals(Map.of("person", Map.of("name", "Ada")), result.getNodeData().get("results"));
        var savedResults = assertInstanceOf(List.class, result.getNodeData().get("variables"));
        assertEquals(Map.of("name", "Ada"), assertInstanceOf(Map.class, savedResults.getFirst()).get("value"));
        assertTrue(summary(result, null).contains("\"name\" : \"Ada\""));

        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () ->
                init(first, edit, variable("failure", "number", new NoCodeStaticValue("ungültig"))));
        assertEquals(Map.of("name", "Ada"), constant);
    }

    @Test
    void nestedOutputMappingsCannotModifyRecordedResults() throws Exception {
        var person = Map.of("names", List.of(Map.of("first", "Ada")));
        var result = init(named("row-1", "person", null, new NoCodeStaticValue(person)));
        var namedResults = result.getNodeData().get("results");
        var calculationEntries = result.getNodeData().get("variables");
        var mapped = new ProcessExecutionData();

        ProcessDataValueUtils.writeProcessDataValue(mapped, "named", namedResults);
        ProcessDataValueUtils.writeProcessDataValue(mapped, "named.person.names[0].first", "Grace");
        ProcessDataValueUtils.writeProcessDataValue(mapped, "entries", calculationEntries);
        ProcessDataValueUtils.writeProcessDataValue(mapped, "entries[0].value.names[0].first", "Grace");

        assertEquals("Grace", ProcessDataValueUtils.resolveProcessDataValue(mapped, "named.person.names[0].first"));
        assertEquals("Grace", ProcessDataValueUtils.resolveProcessDataValue(mapped, "entries[0].value.names[0].first"));
        assertEquals(Map.of("person", person), namedResults);
        assertEquals(person, assertInstanceOf(Map.class, assertInstanceOf(List.class, calculationEntries).getFirst()).get("value"));
    }

    @Test
    void summaryUsesAPreviewForLargeValuesAndPreservesTheFullElementData() throws Exception {
        var details = "ausführlicher Inhalt ".repeat(200);
        var result = init(named("row-1", "daten", null, new NoCodeStaticValue(Map.of("details", details))));

        var markdown = summary(result, null);
        assertTrue(markdown.contains("Vollständiger Wert in den Elementdaten."), markdown);
        assertFalse(markdown.contains(details));
        assertEquals(Map.of("daten", Map.of("details", details)), result.getNodeData().get("results"));
    }

    @Test
    void summaryDistinguishesNullValuesFromText() throws Exception {
        var result = init(
                variable("empty", "date", new NoCodeStaticValue(null)),
                named("row-2", "text", null, new NoCodeStaticValue("null"))
        );

        var markdown = summary(result, null);
        assertTrue(markdown.contains("Ergebnis (Nullwert) null"), markdown);
        assertTrue(markdown.contains("Ergebnis (Text) \"null\""), markdown);
    }

    @Test
    void booleanConversionDoesNotLoseSmallNumbersAndIsIndependentOfLocale() throws Exception {
        var originalLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            var result = init(
                    variable("small", "boolean", new NoCodeStaticValue(new BigDecimal("1e-400"))),
                    variable("zero", "boolean", new NoCodeStaticValue(BigDecimal.ZERO)),
                    variable("text", "boolean", new NoCodeStaticValue("NEIN"))
            );
            assertEquals(Map.of("small", true, "zero", false, "text", false), result.getProcessData());
        } finally {
            Locale.setDefault(originalLocale);
        }
    }

    private static NoCodeActionNodeV1Config.Calculation named(String rowId, String resultName, String targetPath, NoCodeOperand expression) {
        var row = variable(targetPath, expression);
        row.rowId = rowId;
        row.resultName = resultName;
        return row;
    }

    private ProcessNodeExecutionResultTaskCompleted init(NoCodeActionNodeV1Config.Calculation... variables) throws Exception {
        return init(new ProcessExecutionData(), variables);
    }

    private ProcessNodeExecutionResultTaskCompleted init(ProcessExecutionData data, NoCodeActionNodeV1Config.Calculation... variables) throws Exception {
        return assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(new ProcessNodeExecutionInitContext<>(
                        logger(),
                        processNode(),
                        processInstance(),
                        task(),
                        null,
                        data,
                        configuration(variables)
                ))
        );
    }

    private String summary(ProcessNodeExecutionResultTaskCompleted result, String description) {
        var completedTask = task()
                .setProcessData(result.getProcessData())
                .setNodeData(result.getNodeData())
                .setStatus(ProcessTaskStatus.Completed)
                .setFinished(Instant.now());
        return node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                new NoCodeActionNodeV1Config(),
                processNode().setDescription(description), processInstance(), completedTask,
                null, null, null, result.getViaPort()
        ));
    }

    private static NoCodeActionNodeV1Config configuration(NoCodeActionNodeV1Config.Calculation... variables) {
        var configuration = new NoCodeActionNodeV1Config();
        configuration.variables = Arrays.stream(variables).toList();
        return configuration;
    }

    private static NoCodeActionNodeV1Config.Calculation variable(String name,
                                                                                      NoCodeOperand expression) {
        return variable(name, "any", expression);
    }

    private static NoCodeActionNodeV1Config.Calculation variable(String name,
                                                                                      String targetType,
                                                                                      NoCodeOperand expression) {
        var variable = new NoCodeActionNodeV1Config.Calculation();
        variable.name = name;
        variable.targetType = targetType;
        if (expression != null) {
            variable.expression = new NoCodeInputElementItem(expression);
        }
        return variable;
    }

    private static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("No-Code")
                .setDataKey("noCode")
                .setProcessNodeDefinitionKey("de.aivot.core.no-code")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());
    }

    private static ProcessInstanceEntity processInstance() {
        var now = Instant.now();

        return new ProcessInstanceEntity()
                .setId(PROCESS_INSTANCE_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessId(PROCESS_ID)
                .setInitialProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessInstanceStatus.Running)
                .setAssignedFileNumbers(List.of())
                .setIdentities(new IdentityDataMap())
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(Map.of())
                .setInitialNodeId(1);
    }

    private static ProcessInstanceTaskEntity task() {
        var now = Instant.now();

        return new ProcessInstanceTaskEntity()
                .setId(TASK_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessInstanceId(PROCESS_INSTANCE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setProcessNodeId(NODE_ID)
                .setStatus(ProcessTaskStatus.Running)
                .setStarted(now)
                .setUpdated(now)
                .setRuntimeData(Map.of())
                .setNodeData(Map.of())
                .setProcessData(Map.of());
    }

    private static ProcessNodeExecutionLogger logger() {
        var repository = (ProcessInstanceHistoryEventRepository) Proxy.newProxyInstance(
                ProcessInstanceHistoryEventRepository.class.getClassLoader(),
                new Class[]{ProcessInstanceHistoryEventRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> args[0];
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "ProcessInstanceHistoryEventRepositoryProxy";
                    default -> null;
                }
        );
        return new ProcessNodeExecutionLogger(
                PROCESS_INSTANCE_ID,
                TASK_ID,
                null,
                null,
                repository
        );
    }
}
