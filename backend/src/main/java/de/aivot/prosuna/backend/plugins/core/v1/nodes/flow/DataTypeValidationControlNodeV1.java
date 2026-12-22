package de.aivot.prosuna.backend.plugins.core.v1.nodes.flow;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.AuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.InputModePolicy;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionTestingLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntPredicate;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.list;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.map;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;

@Component
public class DataTypeValidationControlNodeV1 implements ProcessNodeDefinition<DataTypeValidationControlNodeV1.DataTypeValidationControlNodeConfig> {
    public static final String NODE_KEY = "data_type_validation";

    private static final String PORT_NAME_VALID = "valid";
    private static final String PORT_NAME_INVALID = "invalid";
    private static final String PORT_LABEL_VALID = "Prüfregeln erfüllt";
    private static final String PORT_LABEL_INVALID = "Prüfregeln nicht erfüllt";

    private static final String RULES_FIELD_ID = "rules";
    private static final String RULE_PATH_FIELD_ID = "path";
    private static final String RULE_TYPE_FIELD_ID = "expectedType";
    private static final InputModePolicy LEGACY_RULE_INPUT_MODES = new InputModePolicy(
            List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode), InputMode.Literal);

    private static final String OUTPUT_NAME_VALIDATED_RULE_COUNT = "validatedRuleCount";
    private static final String OUTPUT_NAME_VALIDATED_VALUE_COUNT = "validatedValueCount";
    private static final String OUTPUT_NAME_IS_VALID = "isValid";
    private static final String OUTPUT_NAME_ERRORS = "errors";
    private static final String VALIDATED_VALUE_COUNT_LABEL = "Geprüfte vorhandene Werte";
    private static final String ERRORS_LABEL = "Festgestellte Abweichungen";
    private static final int SUMMARY_DEVIATION_LIMIT = 5;
    // Earlier V1 executions did not provide a resolved path for missing values.
    private static final String OUTPUT_ERRORS_TYPE_DEFINITION =
            "Array<{ rowIndex: number; path: string; resolvedPath?: string; error: string; }>";

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<DataTypeValidationControlNodeV1.DataTypeValidationControlNodeConfig> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var valid = Boolean.TRUE.equals(summary.data(OUTPUT_NAME_IS_VALID));
        var markdown = new StringBuilder(valid ? "Die Prüfung hat keine Abweichungen von den festgelegten Regeln ergeben." : "Die Prüfung hat Abweichungen von den festgelegten Regeln ergeben.");
        var portLabel = switch (context.viaPort()) {
            case PORT_NAME_VALID -> PORT_LABEL_VALID;
            case PORT_NAME_INVALID -> PORT_LABEL_INVALID;
            case null, default -> null;
        };
        var deviations = list(summary.data(OUTPUT_NAME_ERRORS));
        markdown.append(detail("Gewählter Ausgang", portLabel))
                .append(detail("Ausgewertete Regeln", summary.data(OUTPUT_NAME_VALIDATED_RULE_COUNT)))
                .append(detail(VALIDATED_VALUE_COUNT_LABEL, summary.data(OUTPUT_NAME_VALIDATED_VALUE_COUNT)))
                .append(detail(ERRORS_LABEL, deviations.size()));

        var shownCount = Math.min(deviations.size(), SUMMARY_DEVIATION_LIMIT);
        for (var entry : deviations.subList(0, shownCount)) {
            var error = map(entry);
            var path = error.get("resolvedPath") != null ? error.get("resolvedPath") : error.get("path");
            var rowIndex = error.get("rowIndex");
            var label = rowIndex == null ? String.valueOf(path) : "Regel %s · %s".formatted(rowIndex, path);
            markdown.append(detail(label, error.get("error")));
        }
        if (shownCount < deviations.size()) {
            markdown.append(detail("Weitere Abweichungen", "Die vollständige Liste finden Sie unter „Elementdaten“."));
        }
        return markdown.append(detail("Kurzbeschreibung", context.thisNode().getDescription())).toString();
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return NODE_KEY;
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public ProcessNodeType getType() {
        return ProcessNodeType.FlowControl;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Struktur der Vorgangsdaten prüfen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Prüft automatisch das Vorhandensein und den Datentyp ausgewählter Vorgangsdaten.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Prüfen Sie automatisch, ob ausgewählte Vorgangsdaten vorhanden sind und die erwarteten Datentypen haben. Das Ergebnis bestimmt, über welchen Ausgang der Vorgang fortgesetzt wird.

                # Was richten Sie ein?

                Legen Sie für jede **Prüfregel** einen **Datenschlüssel** und eine **Anforderung** fest. Wählen Sie **Nur Vorhandensein** oder einen Datentyp wie Text, Zahl oder Liste.

                Beim Beispiel `personen[0].name` bezeichnet `[0]` den ersten Listeneintrag. Beim Beispiel `personen[*].name` steht `[*]` für alle vorhandenen Listeneinträge.

                Verbinden Sie die Ausgänge **Prüfregeln erfüllt** und **Prüfregeln nicht erfüllt** mit den jeweils passenden nächsten Schritten.

                # Was passiert bei der Ausführung?

                Prosuna wertet alle Regeln aus und hält jede Abweichung fest. Der Vorgang wird über **Prüfregeln erfüllt** fortgesetzt, wenn alle Regeln erfüllt sind. Sobald mindestens eine Abweichung vorliegt, wählt Prosuna **Prüfregeln nicht erfüllt**. Eine ungültige Regel, etwa mit einem fehlerhaften Datenschlüssel, führt zu einer fehlgeschlagenen Aufgabe.

                # Welches Ergebnis steht danach bereit?

                Die Elementdaten enthalten das Prüfergebnis, die Anzahl ausgewerteter Regeln und geprüfter vorhandener Werte sowie alle Abweichungen mit Regelnummer und konkreter Position. Die Zusammenfassung im Vorgangsverlauf nennt den gewählten Ausgang, die Gesamtzahl der Abweichungen und bis zu fünf Details. Über die Ausgangsdatenzuordnung können Sie die Ergebnisse für weitere Schritte in die Vorgangsdaten übernehmen.

                # Wie sieht ein Beispiel aus?

                Vor einem automatischen Export soll `person.name` als Text und `person.alter` als Zahl vorliegen. Legen Sie für jeden Wert eine Prüfregel an. Fehlt der Name oder ist das Alter als Text gespeichert, wird der Vorgang über **Prüfregeln nicht erfüllt** fortgesetzt.

                Im Testbereich finden Sie zu den gespeicherten Regeln Beispieldaten im JSON-Format, sofern Prosuna ein passendes Beispiel erzeugen kann.

                # Was ist zu beachten?

                Ein vorhandener Nullwert (`null`) erfüllt **Nur Vorhandensein** und **Nullwert (null)**. Ein fehlender Wert erfüllt keine Regel. Ein leerer Text gilt als Text.

                Bei einer leeren Liste ist eine Regel mit `[*]` ohne geprüfte Listeneinträge erfüllt. Mit **Objekt** oder **Liste** prüfen Sie den Strukturtyp. Legen Sie für enthaltene Werte eigene Regeln an.

                Dieselben Daten können bei mehreren Regeln mehrfach gezählt werden. Die Prüfung umfasst das Vorhandensein und die Datentypen der ausgewählten Werte.
                """;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(DataTypeValidationControlNodeConfig.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für die Datenprüfung konnten nicht geladen werden.");
        }

        // Keep the earlier input modes available for fields that already use them in a saved V1 configuration.
        for (var field : dynamicRuleFields(context.thisNode().getConfiguration())) {
            layout.findChild(field, BaseInputElement.class)
                    .ifPresent(input -> input.setInputModePolicy(LEGACY_RULE_INPUT_MODES));
        }

        layout
                .findChild(RULE_TYPE_FIELD_ID, SelectInputElement.class)
                .ifPresent(expectedTypeInput -> {
                    expectedTypeInput.setValue(new ElementValueFunctions()
                            .setType(ValueFunctionType.NoCode)
                            .setNoCode(new NoCodeStaticValue(ValueType.ANY.key)));
                    expectedTypeInput.setOptions(Arrays.stream(ValueType.values())
                            .map(type -> SelectInputElementOption.of(type.key, type.label))
                            .toList());
                });

        return layout;
    }

    @Override
    public void requireConfigurationForSave(@Nonnull ProcessNodeEntity node,
                                            @Nullable AuthoredElementValues previousConfiguration) throws ResponseException {
        var configuration = node.getConfiguration();
        if (isDynamic(configuration.get(RULES_FIELD_ID))) {
            if (previousConfiguration == null || !isDynamic(previousConfiguration.get(RULES_FIELD_ID))) {
                throw ResponseException.badRequest(
                        "Die Liste der Prüfregeln im %s wird dynamisch erzeugt. Verwenden Sie für neue Einstellungen feste Werte.",
                        describeNode(node));
            }
            return;
        }

        List<ReplicatingContainerLayoutElementValue> rows;
        try {
            rows = literalRuleRows(configuration);
        } catch (IllegalArgumentException | JacksonException e) {
            throw ResponseException.badRequest("Die Prüfregeln im %s konnten nicht gelesen werden. Prüfen Sie die Konfiguration.",
                    describeNode(node));
        }
        if (rows.stream().noneMatch(row -> isDynamic(row, RULE_PATH_FIELD_ID) || isDynamic(row, RULE_TYPE_FIELD_ID))) {
            return;
        }

        List<ReplicatingContainerLayoutElementValue> previousRows;
        try {
            previousRows = literalRuleRows(previousConfiguration);
        } catch (IllegalArgumentException | JacksonException e) {
            // An unreadable previous configuration cannot establish that a submitted dynamic value already existed.
            previousRows = List.of();
        }
        var previousRowsById = new HashMap<String, ReplicatingContainerLayoutElementValue>();
        var legacyRows = new ArrayList<ReplicatingContainerLayoutElementValue>();
        for (var row : previousRows) {
            var id = StringUtils.toNullableTrimmedString(row.getId());
            if (id == null) {
                legacyRows.add(row);
            } else {
                previousRowsById.putIfAbsent(id, row);
            }
        }
        var submittedIdCounts = new HashMap<String, Integer>();
        for (var row : rows) {
            var id = StringUtils.toNullableTrimmedString(row.getId());
            if (id != null) {
                submittedIdCounts.merge(id, 1, Integer::sum);
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            var dynamicPath = isDynamic(row, RULE_PATH_FIELD_ID);
            var dynamicType = isDynamic(row, RULE_TYPE_FIELD_ID);
            if (!dynamicPath && !dynamicType) {
                continue;
            }

            var id = StringUtils.toNullableTrimmedString(row.getId());
            if (id != null && submittedIdCounts.get(id) > 1) {
                throw newDynamicRuleValue(node, i + 1, dynamicPath);
            }
            var previousRow = previousRowsById.get(id);
            if (id == null) {
                // Match unchanged rows without an ID even after earlier rows were removed. Edits to those rows
                // can carry over the input modes at their original position.
                var unchanged = legacyRows.stream().filter(saved -> Objects.equals(saved.getValues(), row.getValues())).findFirst();
                if (unchanged.isPresent()) {
                    previousRow = unchanged.get();
                    legacyRows.remove(previousRow);
                } else if (i < previousRows.size() && legacyRows.remove(previousRows.get(i))) {
                    previousRow = previousRows.get(i);
                }
            }
            var newDynamicPath = dynamicPath && !isDynamic(previousRow, RULE_PATH_FIELD_ID);
            var newDynamicType = dynamicType && !isDynamic(previousRow, RULE_TYPE_FIELD_ID);
            if (newDynamicPath || newDynamicType) {
                throw newDynamicRuleValue(node, i + 1, newDynamicPath);
            }
        }
    }

    @Nonnull
    private ResponseException newDynamicRuleValue(@Nonnull ProcessNodeEntity node, int ruleNumber, boolean dynamicPath) {
        return ResponseException.badRequest(
                "Regel %d im %s verwendet %s. Verwenden Sie für neue Einstellungen feste Werte.",
                ruleNumber, describeNode(node), dynamicPath ? "einen dynamischen Datenschlüssel" : "einen dynamischen Datentyp");
    }

    @Nonnull
    private String describeNode(@Nonnull ProcessNodeEntity node) {
        return "Prozesselement %s (Datenschlüssel %s)".formatted(
                StringUtils.quote(node.resolveName(this)), StringUtils.quote(node.getDataKey()));
    }

    @Nonnull
    private static List<ReplicatingContainerLayoutElementValue> literalRuleRows(@Nullable AuthoredElementValues configuration) {
        if (configuration == null) {
            return List.of();
        }
        var rows = ReplicatingContainerLayoutElement._formatValue(configuration.getLiteral(RULES_FIELD_ID));
        return rows == null ? List.of() : rows;
    }

    private static boolean isDynamic(@Nullable ReplicatingContainerLayoutElementValue row, @Nonnull String field) {
        return row != null && row.getValues() != null && isDynamic(row.getValues().get(field));
    }

    @Nonnull
    private static Set<String> dynamicRuleFields(@Nullable AuthoredElementValues configuration) {
        if (configuration == null) {
            return Set.of();
        }
        var rules = configuration.get(RULES_FIELD_ID);
        if (isDynamic(rules)) {
            return Set.of(RULES_FIELD_ID);
        }

        var fields = new HashSet<String>();
        try {
            for (var row : literalRuleRows(configuration)) {
                if (isDynamic(row, RULE_PATH_FIELD_ID)) {
                    fields.add(RULE_PATH_FIELD_ID);
                }
                if (isDynamic(row, RULE_TYPE_FIELD_ID)) {
                    fields.add(RULE_TYPE_FIELD_ID);
                }
            }
        } catch (IllegalArgumentException | JacksonException e) {
            // Derivation reports malformed rule rows. The configuration editor can still load its layout.
            return Set.of();
        }
        return fields;
    }

    private static boolean isDynamic(@Nullable AuthoredInputValue value) {
        return value != null && !(value instanceof LiteralAuthoredInputValue);
    }

    @Nonnull
    @Override
    public Class<DataTypeValidationControlNodeConfig> getNodeConfigurationClass() {
        return DataTypeValidationControlNodeConfig.class;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull DataTypeValidationControlNodeConfig configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME_VALID,
                        PORT_LABEL_VALID,
                        "Der Vorgang wird hier fortgesetzt, wenn keine Abweichungen von den festgelegten Prüfregeln festgestellt wurden."
                ),
                new ProcessNodePort(
                        PORT_NAME_INVALID,
                        PORT_LABEL_INVALID,
                        "Der Vorgang wird hier fortgesetzt, wenn mindestens eine Abweichung von den festgelegten Prüfregeln festgestellt wurde."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_NAME_VALIDATED_RULE_COUNT,
                        "Ausgewertete Regeln",
                        "Anzahl der ausgewerteten Regeln, einschließlich Regeln mit festgestellten Abweichungen.",
                        "number"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_VALIDATED_VALUE_COUNT,
                        VALIDATED_VALUE_COUNT_LABEL,
                        "Anzahl der vorhandenen Werte, die die Regeln prüfen. Nullwerte und Werte mit abweichendem Datentyp zählen mit. Mehrere Regeln können denselben Wert mehrfach zählen.",
                        "number"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_IS_VALID,
                        "Prüfregeln erfüllt",
                        "Der Wert ist true, wenn alle Prüfregeln erfüllt sind. Bei Abweichungen ist er false.",
                        "boolean"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_ERRORS,
                        ERRORS_LABEL,
                        "Jede Abweichung enthält die Regelnummer ab 1, den konfigurierten Datenschlüssel, die konkrete Position und eine Meldung.",
                        OUTPUT_ERRORS_TYPE_DEFINITION
                )
        );
    }

    @Nullable
    @Override
    public GroupLayoutElement getTestingLayout(@Nonnull ProcessNodeDefinitionTestingLayoutContext<DataTypeValidationControlNodeConfig> context) throws ResponseException {
        var groupLayout = new GroupLayoutElement();
        groupLayout.setId("layout");

        var introduction = new RichTextContentElement().setContent("""
                Führen Sie einen Testvorgang bis zu diesem Prozesselement aus, um die gespeicherten Prüfregeln zu erproben. Im Vorgangsverlauf sehen Sie, ob die Regeln erfüllt wurden und wo Abweichungen aufgetreten sind.
                """);
        introduction.setId("test-introduction");
        groupLayout.addChild(introduction);

        if (!dynamicRuleFields(context.thisNode().getConfiguration()).isEmpty()) {
            var hint = new AlertContentElement()
                    .setAlertType(AlertType.Info)
                    .setTitle("Dynamische Prüfregeln")
                    .setText("Prosuna löst dynamische Eingaben erst bei der Ausführung auf. Automatische Beispieldaten gibt es für feste Prüfregeln.");
            hint.setId("example-data-dynamic-rules");
            groupLayout.addChild(hint);
            return groupLayout;
        }

        try {
            var rules = parseRules(context.configuration());
            if (rules.isEmpty()) {
                var hint = new AlertContentElement()
                        .setAlertType(AlertType.Info)
                        .setTitle("Prüfregeln fehlen")
                        .setText("Für Beispieldaten benötigen Sie mindestens eine gespeicherte Prüfregel.");
                hint.setId("example-data-hint");
                groupLayout.addChild(hint);
                return groupLayout;
            }

            validateFixedRequirements(rules);
            var builder = new ExamplePayloadBuilder();
            var examplePayload = builder.buildValue(rules, 0, "$");
            if (!evaluateRules(examplePayload, rules).errors().isEmpty()) {
                throw new ExampleUnavailableException("Das erzeugte Beispiel erfüllt die gespeicherten Prüfregeln nicht.");
            }
            var exampleJson = JsonMapperFactory
                    .getInstance()
                    .writerWithDefaultPrettyPrinter()
                    .writeValueAsString(examplePayload);

            var example = new RichTextContentElement().setContent("""
                    ##### Beispieldaten

                    Stellen Sie die Beispielwerte in einem vorherigen Prozesselement in den Vorgangsdaten bereit. Wenn Sie auch den Ausgang **Prüfregeln nicht erfüllt** testen möchten, lassen Sie zum Beispiel einen benötigten Wert weg.

                    ```json
                    %s
                    ```
                    """.formatted(exampleJson));
            example.setId("example-data");
            groupLayout.addChild(example);
            if (builder.usedEmptyListFallback) {
                var hint = new AlertContentElement()
                        .setAlertType(AlertType.Info)
                        .setTitle("Leere Listen im Beispiel")
                        .setText("Für einige Listen verlangen die Regeln mit [*] unterschiedliche Datentypen am selben Datenschlüssel. Die leeren Listen erfüllen diese Regeln, weil dort keine Einträge zu prüfen sind.");
                hint.setId("example-empty-lists");
                groupLayout.addChild(hint);
            }
        } catch (ProcessNodeExecutionExceptionInvalidConfiguration | ExampleUnavailableException | JacksonException e) {
            var message = e instanceof JacksonException
                    ? "Prüfen Sie die gespeicherten Prüfregeln."
                    : e.getMessage();
            var warning = new AlertContentElement()
                    .setAlertType(AlertType.Warning)
                    .setTitle("Die Beispieldaten konnten nicht erstellt werden.")
                    .setText(text(message));
            warning.setId("example-data-warning");
            groupLayout.addChild(warning);
        }

        return groupLayout;
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<DataTypeValidationControlNodeConfig> context) {
        if (context.isRuntime() || context.isDeferred(RULES_FIELD_ID)) {
            return null;
        }
        try {
            requireConfiguredRules(context.configuration());
            var rules = parseRules(context.configuration(), row ->
                    context.isDeferred(RULES_FIELD_ID, row, RULE_PATH_FIELD_ID)
                            || context.isDeferred(RULES_FIELD_ID, row, RULE_TYPE_FIELD_ID));
            validateFixedRequirements(rules);
            return null;
        } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
            return Map.of(RULES_FIELD_ID, List.of(e.getMessage()));
        }
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<DataTypeValidationControlNodeConfig> context) throws ProcessNodeExecutionException {
        var executionData = context.getCurrentProcessExecutionData();
        if (!(executionData.get("$") instanceof Map<?, ?> sourceRoot)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Für die Prüfung müssen die Vorgangsdaten unter $ als Objekt vorliegen."
            );
        }

        var configuration = context.getConfigurationOfExecutingNode();
        requireConfiguredRules(configuration);
        var rules = parseRules(configuration);
        // Dynamic V1 rules report deviations on the invalid port, including conflicting requirements at runtime.
        if (dynamicRuleFields(context.getThisNode().getConfiguration()).isEmpty()) {
            validateFixedRequirements(rules);
        }
        var result = evaluateRules(sourceRoot, rules);
        var isValid = result.errors().isEmpty();

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(isValid ? PORT_NAME_VALID : PORT_NAME_INVALID)
                .setProcessData(executionData.getProcessData())
                .setNodeData(Map.of(
                        OUTPUT_NAME_VALIDATED_RULE_COUNT, rules.size(),
                        OUTPUT_NAME_VALIDATED_VALUE_COUNT, result.checkedValueCount(),
                        OUTPUT_NAME_IS_VALID, isValid,
                        OUTPUT_NAME_ERRORS, result.errors()
                ));
    }

    private static void requireConfiguredRules(@Nonnull DataTypeValidationControlNodeConfig configuration) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (configuration.rules == null || configuration.rules.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Legen Sie mindestens eine Prüfregel an.");
        }
    }

    @Nonnull
    private static List<ValidationRule> parseRules(@Nonnull DataTypeValidationControlNodeConfig configuration) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        return parseRules(configuration, row -> false);
    }

    @Nonnull
    private static List<ValidationRule> parseRules(@Nonnull DataTypeValidationControlNodeConfig configuration,
                                                   @Nonnull IntPredicate isDeferred) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (configuration.rules == null) {
            return List.of();
        }

        var result = new ArrayList<ValidationRule>(configuration.rules.size());
        for (int i = 0; i < configuration.rules.size(); i++) {
            if (isDeferred.test(i)) {
                continue;
            }
            var rowIndex = i + 1;
            var row = configuration.rules.get(i);
            var path = row == null ? null : StringUtils.toNullableTrimmedString(row.path);
            if (path == null) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Geben Sie in Regel %d einen Datenschlüssel an.", rowIndex);
            }

            var typeKey = StringUtils.toNullableTrimmedString(row.expectedType);
            var type = typeKey == null ? ValueType.ANY : Arrays.stream(ValueType.values())
                    .filter(candidate -> candidate.key.equals(typeKey))
                    .findFirst()
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Der Datentyp %s in Regel %d wird nicht unterstützt. Wählen Sie eine der angebotenen Anforderungen.",
                            StringUtils.quote(typeKey), rowIndex));

            result.add(new ValidationRule(rowIndex, path, parsePath(path, rowIndex), type));
        }
        return result;
    }

    @Nonnull
    private static List<PathPart> parsePath(@Nonnull String path, int rowIndex) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        try {
            return ProcessDataValueUtils.parseDestinationKeySegments(path, false).stream()
                    .<PathPart>map(segment -> {
                        if ("*".equals(segment)) {
                            return new WildcardPathPart();
                        }
                        if (Character.isDigit(segment.charAt(0))) {
                            return new IndexPathPart(Integer.parseInt(segment));
                        }
                        return new ObjectPathPart(segment);
                    }).toList();
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Datenschlüssel %s in Regel %d ist ungültig. Gültige Beispiele sind person.name, personen[0].name und personen[*].name.",
                    StringUtils.quote(path), rowIndex);
        }
    }

    private static void validateFixedRequirements(@Nonnull List<ValidationRule> rules) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var requirements = new HashMap<List<PathPart>, TypeRequirement>();
        for (var rule : rules) {
            var path = "$";
            for (int depth = 0; depth <= rule.parts().size(); depth++) {
                var requiredType = rule.requiredTypeAt(depth);
                if (requiredType != ValueType.ANY) {
                    var current = new TypeRequirement(rule.rowIndex(), requiredType);
                    var previous = requirements.putIfAbsent(rule.parts().subList(0, depth), current);
                    if (previous != null && previous.type() != current.type()) {
                        throw new ProcessNodeExecutionExceptionInvalidConfiguration(conflictMessage(path, previous, current));
                    }
                }
                if (depth == rule.parts().size()) {
                    break;
                }

                // At a wildcard the list itself is required. Its entries are only checked if they exist.
                var next = rule.parts().get(depth);
                if (next instanceof WildcardPathPart) {
                    break;
                }
                path = appendPath(path, next);
            }
        }
    }

    @Nonnull
    private static String appendPath(@Nonnull String path, @Nonnull PathPart next) {
        return switch (next) {
            case ObjectPathPart object -> path + "." + object.key();
            case IndexPathPart index -> path + "[" + index.index() + "]";
            case WildcardPathPart ignored -> path + "[*]";
        };
    }

    @Nonnull
    private static String conflictMessage(@Nonnull String path, @Nonnull TypeRequirement first, @Nonnull TypeRequirement second) {
        return "Die Regeln %d und %d verlangen für %s unterschiedliche Datentypen (%s und %s).".formatted(
                first.rowIndex(), second.rowIndex(), StringUtils.quote(path),
                StringUtils.quote(first.type().label), StringUtils.quote(second.type().label)
        );
    }

    @Nonnull
    private static Evaluation evaluateRules(@Nullable Object source, @Nonnull List<ValidationRule> rules) {
        var errors = new ArrayList<Map<String, Object>>();
        int checkedValueCount = 0;
        for (var rule : rules) {
            checkedValueCount += evaluatePath(source, rule, 0, "$", errors);
        }
        return new Evaluation(checkedValueCount, errors);
    }

    private static int evaluatePath(@Nullable Object value,
                                    @Nonnull ValidationRule rule,
                                    int depth,
                                    @Nonnull String resolvedPath,
                                    @Nonnull List<Map<String, Object>> errors) {
        var actualType = ValueType.of(value);
        var requiredType = rule.requiredTypeAt(depth);
        if (requiredType != ValueType.ANY && requiredType != actualType) {
            errors.add(rule.errorAt(resolvedPath, "Erwartet wurde %s. Vorhanden ist %s.".formatted(
                    StringUtils.quote(requiredType.label),
                    StringUtils.quote(actualType == null ? "Anderer Datentyp" : actualType.label))));
            return depth == rule.parts().size() ? 1 : 0;
        }
        if (depth == rule.parts().size()) {
            return 1;
        }

        return switch (rule.parts().get(depth)) {
            case ObjectPathPart property -> {
                var object = (Map<?, ?>) value;
                var childPath = appendPath(resolvedPath, property);
                if (!object.containsKey(property.key())) {
                    errors.add(rule.errorAt(childPath, "Der Wert fehlt."));
                    yield 0;
                }
                yield evaluatePath(object.get(property.key()), rule, depth + 1, childPath, errors);
            }
            case IndexPathPart index -> {
                var array = (List<?>) value;
                var childPath = appendPath(resolvedPath, index);
                if (index.index() >= array.size()) {
                    errors.add(rule.errorAt(childPath, "Der Listeneintrag fehlt."));
                    yield 0;
                }
                yield evaluatePath(array.get(index.index()), rule, depth + 1, childPath, errors);
            }
            case WildcardPathPart ignored -> {
                var array = (List<?>) value;
                int checkedValueCount = 0;
                int i = 0;
                for (var entry : array) {
                    var childPath = resolvedPath + "[" + i + "]";
                    checkedValueCount += evaluatePath(entry, rule, depth + 1, childPath, errors);
                    i++;
                }
                yield checkedValueCount;
            }
        };
    }

    private record Evaluation(int checkedValueCount, @Nonnull List<Map<String, Object>> errors) {
    }

    private record TypeRequirement(int rowIndex, @Nonnull ValueType type) {
    }

    private record ValidationRule(int rowIndex,
                                  @Nonnull String path,
                                  @Nonnull List<PathPart> parts,
                                  @Nonnull ValueType expectedType) {
        @Nonnull
        ValueType requiredTypeAt(int depth) {
            if (depth == parts.size()) {
                return expectedType;
            }
            return parts.get(depth) instanceof ObjectPathPart ? ValueType.OBJECT : ValueType.ARRAY;
        }

        @Nonnull
        Map<String, Object> errorAt(@Nonnull String resolvedPath, @Nonnull String message) {
            return Map.of("rowIndex", rowIndex, "path", path, "resolvedPath", resolvedPath, "error", message);
        }
    }

    private enum ValueType {
        ANY("any", "Nur Vorhandensein"),
        STRING("string", "Text"),
        NUMBER("number", "Zahl"),
        BOOLEAN("boolean", "Ja/Nein"),
        OBJECT("object", "Objekt"),
        ARRAY("array", "Liste"),
        NULL("null", "Nullwert (null)");

        private final String key;
        private final String label;

        ValueType(@Nonnull String key, @Nonnull String label) {
            this.key = key;
            this.label = label;
        }

        @Nullable
        static ValueType of(@Nullable Object value) {
            return switch (value) {
                case String ignored -> STRING;
                case Number ignored -> NUMBER;
                case Boolean ignored -> BOOLEAN;
                case Map<?, ?> ignored -> OBJECT;
                case List<?> ignored -> ARRAY;
                case null -> NULL;
                default -> null;
            };
        }
    }

    private static class ExampleUnavailableException extends Exception {
        ExampleUnavailableException(@Nonnull String message) {
            super(message);
        }
    }

    private static class ExampleTypeConflictException extends ExampleUnavailableException {
        ExampleTypeConflictException(@Nonnull String message) {
            super(message);
        }
    }

    private static class ExamplePayloadBuilder {
        private static final int MAX_ARRAY_LENGTH = 1000;
        private static final int MAX_VALUES = 10_000;

        private int remainingValues = MAX_VALUES;
        private boolean usedEmptyListFallback;

        @Nullable
        Object buildValue(@Nonnull List<ValidationRule> rules, int depth, @Nonnull String path) throws ExampleUnavailableException {
            if (--remainingValues < 0) {
                throw new ExampleUnavailableException("Die gespeicherten Regeln ergeben ein zu großes JSON-Beispiel.");
            }
            if (rules.isEmpty()) {
                // A fixed index may leave earlier list positions without requirements.
                return null;
            }

            TypeRequirement requirement = null;
            var children = new LinkedHashMap<PathPart, List<ValidationRule>>();
            for (var rule : rules) {
                var type = rule.requiredTypeAt(depth);
                if (type != ValueType.ANY) {
                    var current = new TypeRequirement(rule.rowIndex(), type);
                    if (requirement != null && requirement.type() != type) {
                        throw new ExampleTypeConflictException(conflictMessage(path, requirement, current));
                    }
                    requirement = current;
                }
                if (depth < rule.parts().size()) {
                    var part = rule.parts().get(depth);
                    children.computeIfAbsent(part, ignored -> new ArrayList<>()).add(rule);
                }
            }

            var type = requirement == null ? ValueType.ANY : requirement.type();
            return switch (type) {
                case OBJECT -> buildObject(children, depth, path);
                case ARRAY -> buildArray(children, depth, path);
                case STRING -> "example";
                case NUMBER -> 123;
                case BOOLEAN -> true;
                case NULL -> null;
                case ANY -> "any-value";
            };
        }

        @Nonnull
        private Map<String, Object> buildObject(@Nonnull Map<PathPart, List<ValidationRule>> children,
                                               int depth,
                                               @Nonnull String path) throws ExampleUnavailableException {
            var object = new LinkedHashMap<String, Object>();
            for (var entry : children.entrySet()) {
                var part = (ObjectPathPart) entry.getKey();
                object.put(part.key(), buildValue(entry.getValue(), depth + 1, appendPath(path, part)));
            }
            return object;
        }

        @Nonnull
        private List<Object> buildArray(@Nonnull Map<PathPart, List<ValidationRule>> children,
                                        int depth,
                                        @Nonnull String path) throws ExampleUnavailableException {
            var wildcardRules = children.getOrDefault(new WildcardPathPart(), List.of());
            int length = 0;
            for (var part : children.keySet()) {
                if (part instanceof IndexPathPart index) {
                    if (index.index() >= MAX_ARRAY_LENGTH) {
                        throw new ExampleUnavailableException(
                                "Für das JSON-Beispiel sind höchstens %d Einträge pro Liste möglich.".formatted(MAX_ARRAY_LENGTH));
                    }
                    length = Math.max(length, index.index() + 1);
                }
            }

            if (length == 0) {
                if (wildcardRules.isEmpty()) {
                    return List.of();
                }
                try {
                    return Collections.singletonList(buildValue(wildcardRules, depth + 1, path + "[0]"));
                } catch (ExampleTypeConflictException e) {
                    // A wildcard does not require the list to have entries.
                    usedEmptyListFallback = true;
                    return List.of();
                }
            }

            var array = new ArrayList<Object>(length);
            for (int i = 0; i < length; i++) {
                var index = new IndexPathPart(i);
                // Wildcard rules apply to every generated entry, including gaps before a fixed index.
                var entryRules = new ArrayList<>(wildcardRules);
                entryRules.addAll(children.getOrDefault(index, List.of()));
                array.add(buildValue(entryRules, depth + 1, appendPath(path, index)));
            }
            return array;
        }
    }

    private sealed interface PathPart permits ObjectPathPart, IndexPathPart, WildcardPathPart {
    }

    private record ObjectPathPart(@Nonnull String key) implements PathPart {
    }

    private record IndexPathPart(int index) implements PathPart {
    }

    private record WildcardPathPart() implements PathPart {
    }

    @LayoutElementPOJOBinding(id = NODE_KEY, type = ElementType.ConfigLayout)
    public static class DataTypeValidationControlNodeConfig {
        /** Rules in authored order. Both a missing and an empty list are incomplete configurations. */
        @Nullable
        public List<DataTypeValidationRuleConfig> rules;
    }

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = RULES_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Prüfregeln"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, welche Vorgangsdaten vorhanden sein sollen und welche Datentypen Sie erwarten."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "#. Regel"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Regel hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Regel entfernen"),
            @ElementPOJOBindingProperty(key = "sortable", boolValue = true)
    })
    public static class DataTypeValidationRuleConfig {
        /** Key relative to the process data root. A missing key marks the rule as incomplete. */
        @Nullable
        @InputElementPOJOBinding(id = RULE_PATH_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Datenschlüssel"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie den Datenschlüssel für die Prüfung. Im Beispiel personen[*].name steht [*] für alle Einträge der Liste personen."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "disableWildCards", falseValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 8.0)
        })
        public String path;

        /** Required value type. Older rules without a type default to checking presence. */
        @Nullable
        @InputElementPOJOBinding(id = RULE_TYPE_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Anforderung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Bei „Nur Vorhandensein“ zählt auch ein Nullwert als vorhanden."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 4.0)
        })
        public String expectedType;
    }
}
