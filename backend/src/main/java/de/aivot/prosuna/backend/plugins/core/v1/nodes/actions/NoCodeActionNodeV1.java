package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperand;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import de.aivot.prosuna.backend.utils.IsoTimestampUtils;
import de.aivot.prosuna.backend.utils.MapUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.NoCodeActionNodeV1Config.*;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.list;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.map;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;

@Component
public class NoCodeActionNodeV1 implements ProcessNodeDefinition<NoCodeActionNodeV1Config> {
    public static final String NODE_KEY = "no-code";

    private static final String PORT_NAME = "output";

    private static final Pattern RESULT_NAME_PATTERN = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]{0,63}");
    private static final String CALCULATION_REFERENCE_PREFIX = "calculation:";
    private static final String OUTPUT_NAME_RESULTS = "results";

    private static final String OUTPUT_NAME_VARIABLES = "variables";
    private static final String OUTPUT_NAME_VARIABLE_COUNT = "variableCount";
    private static final int MAX_SUMMARY_VALUE_LENGTH = 2_000;
    private static final String OUTPUT_VARIABLES_TYPE_DEFINITION =
            "Array<{ rowIndex: number; configuredPath: string; resolvedPath: string; wildcardIndices: Array<number>; resultName?: string; " +
                    "targetType: \"any\" | \"string\" | \"number\" | \"boolean\" | \"date\" | \"time\" | \"datetime\"; value: unknown; }>";

    private static final String TARGET_TYPE_ANY = "any";
    private static final String TARGET_TYPE_STRING = "string";
    private static final String TARGET_TYPE_NUMBER = "number";
    private static final String TARGET_TYPE_BOOLEAN = "boolean";
    private static final String TARGET_TYPE_DATE = "date";
    private static final String TARGET_TYPE_TIME = "time";
    private static final String TARGET_TYPE_DATETIME = "datetime";
    private static final DateTimeFormatter LOCAL_TIME_SECONDS_FORMATTER =
            DateTimeFormatter.ofPattern("HH:mm:ss");

    private final NoCodeEvaluationService noCodeEvaluationService;
    private final JsonMapper jsonMapper;

    public NoCodeActionNodeV1(NoCodeEvaluationService noCodeEvaluationService, JsonMapper jsonMapper) {
        this.noCodeEvaluationService = noCodeEvaluationService;
        this.jsonMapper = jsonMapper;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<NoCodeActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var markdown = new StringBuilder("Die No-Code-Verarbeitung wurde abgeschlossen.");
        markdown.append(detail("Gespeicherte Ergebnisse", summary.data(OUTPUT_NAME_VARIABLE_COUNT)));
        for (var entry : list(summary.data(OUTPUT_NAME_VARIABLES))) {
            var result = map(entry);
            var title = "Berechnung " + Objects.toString(result.get("rowIndex"), "");
            var resultName = result.get("resultName");
            if (resultName != null) {
                title += " · " + resultName;
            }
            var targetType = result.get("targetType") instanceof String type ? type : TARGET_TYPE_ANY;
            var value = formatResultValue(result.get("value"), targetType);
            markdown.append(section(title, value + "\n\nSpeicherort " + text(result.get("resolvedPath"))));
        }
        return markdown.append(detail("Kurzbeschreibung", context.thisNode().getDescription())).toString();
    }

    @Nonnull
    private String formatResultValue(@Nullable Object value, @Nonnull String targetType) {
        var typeLabel = switch (value) {
            case null -> "Nullwert";
            default -> TARGET_TYPE_ANY.equals(targetType) ? valueTypeLabel(value) : formatLabel(targetType);
        };
        var label = "Ergebnis (" + text(typeLabel) + ")";
        try {
            var structured = value instanceof Map<?, ?> || value instanceof Collection<?> || (value != null && value.getClass().isArray());
            var json = switch (value) {
                case BigDecimal decimal -> formatSummaryDecimal(decimal);
                case null, default -> structured
                        ? jsonMapper.writerWithDefaultPrettyPrinter().with(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN).writeValueAsString(value)
                        : jsonMapper.writeValueAsString(value);
            };
            if (json == null || json.length() > MAX_SUMMARY_VALUE_LENGTH) {
                return label + " · Vollständiger Wert in den Elementdaten.";
            }
            if (structured) {
                return label + "\n\n~~~json\n" + json + "\n~~~";
            }
            return label + " " + text(json);
        } catch (RuntimeException exception) {
            // The execution summary must still identify the calculation if its value cannot be rendered as JSON.
            return label + " kann hier nicht angezeigt werden.";
        }
    }

    /** Returns null when expanding the exponent would exceed the summary preview. */
    @Nullable
    private static String formatSummaryDecimal(@Nonnull BigDecimal decimal) {
        var normalized = decimal.stripTrailingZeros();
        var scale = (long) normalized.scale();
        var precision = normalized.precision();
        var length = scale <= 0 ? precision - scale : Math.max(precision + 1L, scale + 2);
        length += normalized.signum() < 0 ? 1 : 0;
        return length <= MAX_SUMMARY_VALUE_LENGTH ? normalized.toPlainString() : null;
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
        return ProcessNodeType.Action;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "No-Code ausführen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Wertet No-Code-Ausdrücke der Reihe nach aus und stellt ihre Ergebnisse für weitere Berechnungen und Prozessschritte bereit.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Berechnen oder übernehmen Sie Werte automatisch, zum Beispiel einen Gesamtbetrag oder eine zusammengesetzte Bezeichnung. Stellen Sie dafür einen oder mehrere No-Code-Ausdrücke zusammen.

                # Was richten Sie ein?

                Richten Sie für jede Berechnung einen **„No-Code-Ausdruck“** ein. Mit **„Ergebnisname“** legen Sie den Schlüssel des Werts in den Elementdaten fest. Ohne Zielpfad ist der Ergebnisname erforderlich. Mit **„Ergebnisformat“** können Sie den Wert bei Bedarf umwandeln.

                Über **„Berechnungsergebnis verwenden“** können Sie im Ausdruck ein benanntes Ergebnis aus einer Zeile weiter oben auswählen. Geben Sie unter **„Zielpfad in den Vorgangsdaten“** einen Pfad an, wenn der Wert zusätzlich in den Vorgangsdaten bereitstehen soll.

                # Was passiert bei der Ausführung?

                Prosuna wertet die Ausdrücke von oben nach unten aus. Jede Zeile kann bereits berechnete Ergebnisse verwenden. Ein vorhandener Wert an einem konfigurierten Zielpfad wird ersetzt. Wird derselbe Pfad mehrfach beschrieben, bleibt nach Abschluss der zuletzt eingetragene Wert bestehen.

                Sobald alle Berechnungen erfolgreich sind, speichert Prosuna die Ergebnisse und setzt den Vorgang über **„Berechnung abgeschlossen“** fort. Schlägt eine Berechnung fehl, wird die Aufgabe als fehlgeschlagen geführt und übergibt keine Teilergebnisse.

                # Welches Ergebnis steht danach bereit?

                Weitere Prozessschritte können benannte Ergebnisse über die Elementdaten auswählen. Die Ergebnisse von Zeilen mit Zielpfad stehen zusätzlich in den Vorgangsdaten. Im Verlauf finden Sie die ausgeführten Berechnungen und ihre Werte.

                # Wie sieht ein Beispiel aus?

                Berechnen Sie mit **„Multiplizieren“** den Nettobetrag für drei Stück zu je 20 Euro und nennen Sie das Ergebnis `nettobetrag`. Wählen Sie in der nächsten Zeile über **„Berechnungsergebnis verwenden“** den Nettobetrag aus und rechnen Sie mit **„Addieren“** fünf Euro Versandkosten hinzu. Nennen Sie das Ergebnis `gesamtbetrag`. Mit dem Zielpfad `rechnung.gesamtbetrag` stehen die 65 Euro zusätzlich in den Vorgangsdaten.

                # Was ist zu beachten?

                Ergebnisnamen müssen innerhalb dieses Prozesselements eindeutig sein. Ein Name beginnt mit einem Buchstaben und enthält bis zu 64 Buchstaben von A bis Z, Ziffern und Unterstriche. Verweise müssen auf eine Zeile weiter oben zeigen. Bei Zielpfaden mit Listen verwenden Sie konkrete Indizes wie `positionen[0].betrag`.

                Ein Nullwert bleibt bei jedem Ergebnisformat ein Nullwert. Für die Umwandlung von Text in Zahlen verwenden Sie einen Dezimalpunkt. Zeitstempel werden anhand der Zeitzone der Anwendung verarbeitet. Wählen Sie **„Unverändert“**, um die Struktur von Objekten und Listen zu erhalten.
                """;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(NoCodeActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für die No-Code-Berechnung konnten nicht geladen werden.");
        }

        layout
                .findChild(VARIABLE_TARGET_TYPE_FIELD_ID, SelectInputElement.class)
                .ifPresent(variableTargetTypeInput -> {
                    variableTargetTypeInput.setValue(new ElementValueFunctions()
                            .setType(ValueFunctionType.NoCode)
                            .setNoCode(new NoCodeStaticValue(TARGET_TYPE_ANY)));
                    variableTargetTypeInput.setOptions(List.of(
                            SelectInputElementOption.of(TARGET_TYPE_ANY, formatLabel(TARGET_TYPE_ANY)),
                            SelectInputElementOption.of(TARGET_TYPE_STRING, formatLabel(TARGET_TYPE_STRING)),
                            SelectInputElementOption.of(TARGET_TYPE_NUMBER, formatLabel(TARGET_TYPE_NUMBER)),
                            SelectInputElementOption.of(TARGET_TYPE_BOOLEAN, formatLabel(TARGET_TYPE_BOOLEAN)),
                            SelectInputElementOption.of(TARGET_TYPE_DATE, formatLabel(TARGET_TYPE_DATE)),
                            SelectInputElementOption.of(TARGET_TYPE_TIME, formatLabel(TARGET_TYPE_TIME)),
                            SelectInputElementOption.of(TARGET_TYPE_DATETIME, formatLabel(TARGET_TYPE_DATETIME))
                    ));
                });

        layout
                .findChild(VARIABLE_EXPRESSION_FIELD_ID, NoCodeInputElement.class)
                .ifPresent(variableExpressionInput -> variableExpressionInput.setReturnType(NoCodeInputElement.NoCodeInputReturnType.RUNTIME));

        return layout;
    }

    @Nonnull
    @Override
    public Class<NoCodeActionNodeV1Config> getNodeConfigurationClass() {
        return NoCodeActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull NoCodeActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME,
                        "Berechnung abgeschlossen",
                        "Der Vorgang wird hier fortgesetzt, nachdem die No-Code-Verarbeitung erfolgreich abgeschlossen und die Ergebnisse übernommen wurden."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_NAME_VARIABLES,
                        "Berechnete Ergebnisse",
                        "Ergebnisdaten in Berechnungsreihenfolge mit Speicherort, Ergebnisformat und Wert. Enthält bei benannten Ergebnissen den Ergebnisnamen.",
                        OUTPUT_VARIABLES_TYPE_DEFINITION
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_VARIABLE_COUNT,
                        "Anzahl gespeicherter Ergebnisse",
                        "Anzahl der gespeicherten Ergebnisse. Mehrfach beschriebene Speicherorte zählen mehrfach.",
                        "number"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_RESULTS,
                        "Benannte Ergebnisse",
                        "Enthält die Werte unter ihren konfigurierten Ergebnisnamen.",
                        "Record<string, unknown>"
                )
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull NoCodeActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (configuration.variables == null || configuration.variables.isEmpty()) {
            return previousMetadata;
        }

        var metadata = ProcessNodeDefinitionMetadata.reuse(previousMetadata);

        for (int i = 0; i < configuration.variables.size(); i++) {
            var row = configuration.variables.get(i);
            if (row == null) {
                continue;
            }

            var resultName = StringUtils.toNullableTrimmedString(row.resultName);
            if (resultName != null && RESULT_NAME_PATTERN.matcher(resultName).matches()) {
                metadata.addInputVariable(new InputVariableSuggestion(
                        InputVariableSource.ElementData,
                        OUTPUT_NAME_RESULTS + "." + resultName,
                        processNodeEntity.getDataKey(),
                        resultName,
                        null,
                        processNodeEntity,
                        false,
                        resultTypeDefinition(row.targetType)
                ));
            }

            if (StringUtils.isNotNullOrEmpty(row.name)) {
                try {
                    var path = normalizeDestinationKey(row.name, i + 1, resultName == null);
                    metadata.addForwardedProcessDataKey(path, path, null, processNodeEntity);
                } catch (ProcessNodeExecutionExceptionInvalidConfiguration ignored) {
                    // Incomplete drafts must not offer a path that would fail at runtime.
                }
            }
        }

        return metadata;
    }

    @Nonnull
    private static String resultTypeDefinition(@Nullable String targetType) {
        if (targetType == null) {
            return "unknown";
        }
        return switch (targetType) {
            case TARGET_TYPE_NUMBER -> "number | null";
            case TARGET_TYPE_BOOLEAN -> "boolean | null";
            case TARGET_TYPE_STRING, TARGET_TYPE_DATE, TARGET_TYPE_TIME, TARGET_TYPE_DATETIME -> "string | null";
            default -> "unknown";
        };
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<NoCodeActionNodeV1Config> context) {
        try {
            parseVariableDefinitions(context.configuration(), true);
            return null;
        } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
            return Map.of(VARIABLES_FIELD_ID, List.of(e.getMessage()));
        }
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<NoCodeActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var sourceRoot = context.getCurrentProcessExecutionData().get("$");
        if (!(sourceRoot instanceof Map<?, ?>)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die Vorgangsdaten haben ein ungültiges Format. Für die No-Code-Berechnung wird am Wurzelpfad ($) ein Objekt erwartet."
            );
        }

        var workingExecutionData = ProcessExecutionData.of(MapUtils.deepCopy(context.getCurrentProcessExecutionData()));
        var variableDefinitions = parseVariableDefinitions(context.getConfigurationOfExecutingNode(), false);
        var results = new LinkedHashMap<String, Object>();
        var previousResults = new LinkedHashMap<String, Object>();
        var variableValues = new ArrayList<Map<String, Object>>();

        for (int i = 0; i < variableDefinitions.size(); i++) {
            var definition = variableDefinitions.get(i);
            var rowIndex = i + 1;

            var targetPath = definition.targetPath();
            var rowEvaluationData = ProcessExecutionData.of(MapUtils.deepCopy(workingExecutionData));
            var wildcardBindings = targetPath == null ? List.of(List.<Integer>of()) : resolveTargetWildcardBindings(rowEvaluationData, targetPath);

            for (var wildcardBinding : wildcardBindings) {
                var evaluatedValue = evaluateVariableValue(
                        definition,
                        rowIndex,
                        rowEvaluationData,
                        previousResults,
                        wildcardBinding
                );
                var castedValue = castToTargetType(
                        evaluatedValue,
                        definition.targetType(),
                        rowIndex
                );
                var snapshot = snapshotValue(castedValue);
                var configuredPath = targetPath;
                if (definition.resultName() != null) {
                    results.put(definition.resultName(), snapshot);
                    previousResults.put(CALCULATION_REFERENCE_PREFIX + definition.rowId(), snapshot);
                    if (configuredPath == null) {
                        configuredPath = "_." + context.getThisNode().getDataKey()
                                + "." + OUTPUT_NAME_RESULTS + "." + definition.resultName();
                    }
                }
                var resolvedPath = wildcardBinding.isEmpty()
                        ? configuredPath
                        : ProcessDataValueUtils.materializeDestinationKey(targetPath, wildcardBinding);

                if (targetPath != null) {
                    writeProcessDataValue(workingExecutionData, targetPath, MapUtils.deepCopyValue(castedValue), wildcardBinding, rowIndex);
                }
                variableValues.add(createVariableValueEntry(
                        rowIndex,
                        definition,
                        configuredPath,
                        resolvedPath,
                        wildcardBinding,
                        snapshot
                ));
            }
        }

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_NAME)
                .setProcessData(workingExecutionData.getProcessData())
                .setNodeData(Map.of(
                        OUTPUT_NAME_VARIABLES, List.copyOf(variableValues),
                        OUTPUT_NAME_VARIABLE_COUNT, variableValues.size(),
                        OUTPUT_NAME_RESULTS, Collections.unmodifiableMap(results)
                ));
    }

    @Nonnull
    private static List<VariableDefinition> parseVariableDefinitions(@Nonnull NoCodeActionNodeV1Config configuration,
                                                                     boolean allowIncompleteExpressions) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (configuration.variables == null) {
            return List.of();
        }

        var result = new ArrayList<VariableDefinition>(configuration.variables.size());
        var resultNames = new HashSet<String>();
        var availableReferences = new HashSet<String>();

        for (var row : configuration.variables) {
            var rowIndex = result.size() + 1;
            var targetPath = row == null ? null : StringUtils.toNullableTrimmedString(row.name);
            var resultName = row == null ? null : StringUtils.toNullableTrimmedString(row.resultName);
            var rowId = row == null ? null : StringUtils.toNullableTrimmedString(row.rowId);
            if (resultName == null && targetPath == null) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Berechnung %d: Geben Sie einen Ergebnisnamen oder einen Zielpfad an.",
                        rowIndex
                );
            }
            if (targetPath != null) {
                targetPath = normalizeDestinationKey(targetPath, rowIndex, resultName == null);
            }

            if (resultName != null) {
                if (!RESULT_NAME_PATTERN.matcher(resultName).matches()) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Berechnung %d: Der Ergebnisname muss mit einem Buchstaben von A bis Z beginnen und darf höchstens 64 Buchstaben, Ziffern oder Unterstriche enthalten.",
                            rowIndex
                    );
                }
                if (!resultNames.add(resultName)) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Berechnung %d: Der Ergebnisname %s wird bereits verwendet.",
                            rowIndex, StringUtils.quote(resultName)
                    );
                }
                if (rowId == null || availableReferences.contains(CALCULATION_REFERENCE_PREFIX + rowId)) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Berechnung %d: Die Zeile konnte nicht eindeutig zugeordnet werden. Legen Sie die Berechnung erneut an.",
                            rowIndex
                    );
                }
            }

            var targetType = StringUtils.toNullableTrimmedString(row.targetType);
            if (targetType == null) {
                targetType = TARGET_TYPE_ANY;
            }
            validateTargetType(targetType, rowIndex);

            var expression = row.expression == null ? null : row.expression.getNoCode();
            if (expression == null && !allowIncompleteExpressions) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Berechnung %d: Legen Sie einen No-Code-Ausdruck fest.",
                        rowIndex
                );
            }

            var referencedIds = switch (expression) {
                case NoCodeReference reference -> Collections.singleton(reference.getElementId());
                case NoCodeExpression nested -> nested.getReferencedIds();
                case null, default -> Set.<String>of();
            };
            var referencedResultIds = referencedIds.stream()
                    .filter(id -> id != null && id.startsWith(CALCULATION_REFERENCE_PREFIX))
                    .toList();
            if (!availableReferences.containsAll(referencedResultIds)) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Berechnung %d: Ein verwendetes Ergebnis ist hier nicht verfügbar. Wählen Sie eine Berechnung weiter oben aus.",
                        rowIndex
                );
            }
            if (resultName != null) {
                availableReferences.add(CALCULATION_REFERENCE_PREFIX + rowId);
            }
            result.add(new VariableDefinition(targetPath, rowId, resultName, targetType, expression, referencedResultIds));
        }

        return result;
    }

    @Nonnull
    private static DerivedRuntimeElementData createEvaluationContext(@Nonnull VariableDefinition definition,
                                                                     @Nonnull Map<String, Object> previousResults) {
        var effectiveValues = new EffectiveElementValues();
        for (var id : definition.referencedResultIds()) {
            effectiveValues.put(id, MapUtils.deepCopyValue(previousResults.get(id)));
        }
        effectiveValues.put(VARIABLE_NAME_FIELD_ID, definition.targetPath());
        effectiveValues.put(VARIABLE_TARGET_TYPE_FIELD_ID, definition.targetType());
        effectiveValues.put(VARIABLE_EXPRESSION_FIELD_ID, new NoCodeInputElementItem(definition.noCode()));
        return new DerivedRuntimeElementData().setEffectiveValues(effectiveValues);
    }

    @Nonnull
    private List<List<Integer>> resolveTargetWildcardBindings(@Nonnull ProcessExecutionData processDataContext,
                                                              @Nonnull String targetPath) {
        if (!ProcessDataValueUtils.hasWildcardSegment(targetPath)) {
            return List.of(List.of());
        }

        return ProcessDataValueUtils.resolveMatchingProcessDataValues(processDataContext, targetPath)
                .stream()
                .map(ProcessDataValueUtils.ResolvedProcessDataValue::wildcardIndices)
                .toList();
    }

    @Nullable
    private Object evaluateVariableValue(@Nonnull VariableDefinition definition,
                                         int rowIndex,
                                         @Nonnull ProcessExecutionData processDataContext,
                                         @Nonnull Map<String, Object> previousResults,
                                         @Nonnull List<Integer> wildcardBinding) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        try {
            return noCodeEvaluationService
                    .evaluate(
                            Objects.requireNonNull(definition.noCode()).copy(MapUtils::deepCopyValue),
                            createEvaluationContext(definition, previousResults),
                            processDataContext,
                            wildcardBinding
                    )
                    .getValue();
        } catch (RuntimeException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Berechnung %d: Der No-Code-Ausdruck konnte nicht ausgewertet werden: %s",
                    rowIndex,
                    e.getMessage()
            );
        }
    }

    @Nonnull
    private static Map<String, Object> createVariableValueEntry(int rowIndex,
                                                                @Nonnull VariableDefinition definition,
                                                                @Nonnull String configuredPath,
                                                                @Nonnull String resolvedPath,
                                                                @Nonnull List<Integer> wildcardIndices,
                                                                @Nullable Object value) {
        var entry = new LinkedHashMap<String, Object>();
        entry.put("rowIndex", rowIndex);
        if (definition.resultName() != null) {
            entry.put("resultName", definition.resultName());
        }
        entry.put("configuredPath", configuredPath);
        entry.put("resolvedPath", resolvedPath);
        entry.put("wildcardIndices", List.copyOf(wildcardIndices));
        entry.put("targetType", definition.targetType());
        entry.put("value", value);
        return Collections.unmodifiableMap(entry);
    }

    @Nullable
    private static Object snapshotValue(@Nullable Object value) {
        // A later output mapping may write below a mapped result. The path writer copies read-only containers
        // before changing them, which keeps the element data and the recorded result intact.
        if (value instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<>();
            map.forEach((key, child) -> copy.put(key, snapshotValue(child)));
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) {
            return list.stream().map(NoCodeActionNodeV1::snapshotValue).toList();
        }
        return MapUtils.deepCopyValue(value);
    }

    @Nonnull
    private static String normalizeDestinationKey(@Nonnull String rawPath,
                                                  int rowIndex,
                                                  boolean allowWildcards) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var normalizedPath = rawPath.trim();

        if (normalizedPath.startsWith("$.")) {
            normalizedPath = normalizedPath.substring(2).trim();
        } else if (normalizedPath.startsWith("$")) {
            throw invalidPathException(
                    rawPath,
                    rowIndex,
                    "Der Speicherort muss in den Vorgangsdaten liegen. Ein führendes $. ist zulässig, andere $-Präfixe nicht."
            );
        }

        if (normalizedPath.isEmpty() || "_".equals(normalizedPath) || normalizedPath.startsWith("_.")) {
            throw invalidPathException(
                    rawPath,
                    rowIndex,
                    "Geben Sie einen Speicherort innerhalb der Vorgangsdaten an."
            );
        }

        List<String> segments;
        try {
            segments = ProcessDataValueUtils.parseDestinationKeySegments(normalizedPath, false);
        } catch (IllegalArgumentException e) {
            throw invalidPathException(
                    rawPath,
                    rowIndex,
                    "Verwenden Sie einen Datenpfad wie person.name oder positionen[0].betrag."
            );
        }
        if (!allowWildcards && segments.contains("*")) {
            throw invalidPathException(rawPath, rowIndex, "Verwenden Sie einen konkreten Listenindex wie [0].");
        }
        return ProcessDataValueUtils.formatDestinationKeySegments(segments);
    }

    @Nonnull
    private static ProcessNodeExecutionExceptionInvalidConfiguration invalidPathException(@Nullable String path,
                                                                                          int rowIndex,
                                                                                          @Nonnull String detail) {
        return new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Der Zielpfad in den Vorgangsdaten für Berechnung %d ist ungültig. %s Angegebener Pfad: %s",
                rowIndex,
                detail,
                StringUtils.quote(path)
        );
    }

    private static void writeProcessDataValue(@Nonnull ProcessExecutionData processExecutionData,
                                              @Nonnull String destinationKey,
                                              @Nullable Object value,
                                              @Nonnull List<Integer> wildcardIndices,
                                              int rowIndex) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        try {
            if (wildcardIndices.isEmpty()) {
                ProcessDataValueUtils.writeProcessDataValue(processExecutionData, destinationKey, value);
            } else {
                ProcessDataValueUtils.writeProcessDataValue(processExecutionData, destinationKey, value, wildcardIndices);
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Berechnung %d: Das Ergebnis konnte nicht am Speicherort übernommen werden: %s",
                    rowIndex,
                    e.getMessage()
            );
        }
    }

    private static void validateTargetType(@Nonnull String targetType,
                                           int rowIndex) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (
                TARGET_TYPE_ANY.equals(targetType) ||
                        TARGET_TYPE_STRING.equals(targetType) ||
                        TARGET_TYPE_NUMBER.equals(targetType) ||
                        TARGET_TYPE_BOOLEAN.equals(targetType) ||
                        TARGET_TYPE_DATE.equals(targetType) ||
                        TARGET_TYPE_TIME.equals(targetType) ||
                        TARGET_TYPE_DATETIME.equals(targetType)
        ) {
            return;
        }

        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Berechnung %d: Das Ergebnisformat %s wird nicht unterstützt. Wählen Sie ein angebotenes Format.",
                rowIndex,
                StringUtils.quote(targetType)
        );
    }

    private static Object castToTargetType(Object value,
                                           @Nonnull String targetType,
                                           int rowIndex) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (value == null || TARGET_TYPE_ANY.equals(targetType)) {
            return value;
        }

        try {
            return switch (targetType) {
                case TARGET_TYPE_STRING -> castToString(value);
                case TARGET_TYPE_NUMBER -> castToNumber(value);
                case TARGET_TYPE_BOOLEAN -> castToBoolean(value);
                case TARGET_TYPE_DATE -> castToDate(value);
                case TARGET_TYPE_TIME -> castToTime(value);
                case TARGET_TYPE_DATETIME -> castToDateTime(value);
                default -> value;
            };
        } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Berechnung %d: Das Ergebnis konnte nicht in das Format %s umgewandelt werden. %s",
                    rowIndex,
                    StringUtils.quote(formatLabel(targetType)),
                    e.getMessage()
            );
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Berechnung %d: Das Ergebnis konnte nicht in das Format %s umgewandelt werden.",
                    rowIndex,
                    StringUtils.quote(formatLabel(targetType))
            );
        }
    }

    @Nonnull
    private static Number castToNumber(Object value) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (value instanceof Number n) {
            return n;
        }

        if (value instanceof Boolean b) {
            return b ? 1 : 0;
        }

        if (value instanceof String s) {
            var trimmed = s.trim();
            if (trimmed.isEmpty()) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Ein leerer Text kann nicht in eine Zahl umgewandelt werden."
                );
            }
            return new BigDecimal(trimmed);
        }

        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Ein Wert vom Typ %s kann nicht in das Format %s umgewandelt werden.",
                StringUtils.quote(valueTypeLabel(value)),
                StringUtils.quote(formatLabel(TARGET_TYPE_NUMBER))
        );
    }

    private static Boolean castToBoolean(Object value) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (value instanceof Boolean b) {
            return b;
        }

        if (value instanceof BigDecimal decimal) {
            return decimal.signum() != 0;
        }
        if (value instanceof BigInteger integer) {
            return integer.signum() != 0;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0.0d;
        }

        if (value instanceof String s) {
            var normalized = s.trim().toLowerCase(Locale.ROOT);
            return switch (normalized) {
                case "true", "1", "ja", "yes", "on" -> true;
                case "false", "0", "nein", "no", "off", "" -> false;
                default -> throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Der Text %s kann nicht in einen Ja/Nein-Wert umgewandelt werden.",
                        StringUtils.quote(s)
                );
            };
        }

        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Ein Wert vom Typ %s kann nicht in das Format %s umgewandelt werden.",
                StringUtils.quote(valueTypeLabel(value)),
                StringUtils.quote(formatLabel(TARGET_TYPE_BOOLEAN))
        );
    }

    @Nonnull
    private static String castToString(
            Object value
    ) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (value instanceof Instant instant) {
            return IsoTimestampUtils.toOffsetString(instant);
        }
        if (value instanceof OffsetDateTime dateTime) {
            return IsoTimestampUtils.toOffsetString(dateTime.toInstant());
        }
        if (value instanceof ZonedDateTime dateTime) {
            return IsoTimestampUtils.toOffsetString(dateTime.toInstant());
        }
        if (value instanceof LocalDateTime dateTime) {
            return IsoTimestampUtils.toOffsetString(resolveLocalDateTime(dateTime));
        }
        if (value instanceof LocalTime time) {
            return formatLocalTime(time);
        }
        return String.valueOf(value);
    }

    @Nonnull
    private static String castToTime(Object value) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (value instanceof LocalTime time) {
            return formatLocalTime(time);
        }
        if (value instanceof LocalDateTime dateTime) {
            return formatLocalTime(dateTime.toLocalTime());
        }
        if (value instanceof Instant instant) {
            return formatLocalTime(
                    instant.atZone(ApplicationTimeZone.getZoneId()).toLocalTime()
            );
        }
        if (value instanceof OffsetDateTime dateTime) {
            return formatLocalTime(
                    dateTime.toInstant()
                            .atZone(ApplicationTimeZone.getZoneId())
                            .toLocalTime()
            );
        }
        if (value instanceof ZonedDateTime dateTime) {
            return formatLocalTime(
                    dateTime.toInstant()
                            .atZone(ApplicationTimeZone.getZoneId())
                            .toLocalTime()
            );
        }
        if (value instanceof String stringValue) {
            var trimmed = stringValue.trim();
            if (trimmed.matches("^\\d{2}:\\d{2}(?::\\d{2})?$")) {
                try {
                    return formatLocalTime(LocalTime.parse(trimmed));
                } catch (Exception ignored) {
                    // Fall through to the configuration error below.
                }
            }
        }

        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Ein Wert vom Typ %s kann nicht in das Format %s umgewandelt werden.",
                StringUtils.quote(valueTypeLabel(value)),
                StringUtils.quote(formatLabel(TARGET_TYPE_TIME))
        );
    }

    @Nonnull
    private static String formatLocalTime(@Nonnull LocalTime value) {
        // LocalTime.toString() omits zero seconds. Process data uses the canonical
        // HH:mm:ss form regardless of the precision of the originating input control.
        return value.withNano(0).format(LOCAL_TIME_SECONDS_FORMATTER);
    }

    @Nonnull
    private static String castToDate(Object value) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        if (value instanceof YearMonth yearMonth) {
            return yearMonth.toString();
        }
        if (value instanceof Year year) {
            return year.toString();
        }
        if (value instanceof Instant instant) {
            return instant.atZone(ApplicationTimeZone.getZoneId()).toLocalDate().toString();
        }
        if (value instanceof OffsetDateTime dateTime) {
            return dateTime.toInstant().atZone(ApplicationTimeZone.getZoneId()).toLocalDate().toString();
        }
        if (value instanceof ZonedDateTime dateTime) {
            return dateTime.toInstant().atZone(ApplicationTimeZone.getZoneId()).toLocalDate().toString();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate().toString();
        }
        if (value instanceof String s) {
            var trimmed = s.trim();
            if (trimmed.isEmpty()) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Ein leerer Text kann nicht in ein Datum umgewandelt werden."
                );
            }

            try {
                return LocalDate.parse(trimmed).toString();
            } catch (Exception ignored) {
                try {
                    return YearMonth.parse(trimmed).toString();
                } catch (Exception ignoredMonth) {
                    try {
                        return Year.parse(trimmed).toString();
                    } catch (Exception ignoredYear) {
                        try {
                            return IsoTimestampUtils
                                    .parseIsoInstant(trimmed)
                                    .atZone(ApplicationTimeZone.getZoneId())
                                    .toLocalDate()
                                    .toString();
                        } catch (Exception ignoredInstant) {
                            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                                    "Der Text %s kann nicht in ein Datum umgewandelt werden.",
                                    StringUtils.quote(s)
                            );
                        }
                    }
                }
            }
        }

        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Ein Wert vom Typ %s kann nicht in das Format %s umgewandelt werden.",
                StringUtils.quote(valueTypeLabel(value)),
                StringUtils.quote(formatLabel(TARGET_TYPE_DATE))
        );
    }

    @Nonnull
    private static String castToDateTime(Object value) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (value instanceof Instant instant) {
            return IsoTimestampUtils.toOffsetString(instant);
        }
        if (value instanceof OffsetDateTime dateTime) {
            return IsoTimestampUtils.toOffsetString(dateTime.toInstant());
        }
        if (value instanceof ZonedDateTime dateTime) {
            return IsoTimestampUtils.toOffsetString(dateTime.toInstant());
        }
        if (value instanceof LocalDateTime dateTime) {
            return IsoTimestampUtils.toOffsetString(resolveLocalDateTime(dateTime));
        }
        if (value instanceof LocalDate date) {
            return IsoTimestampUtils.toOffsetString(resolveLocalDateTime(date.atStartOfDay()));
        }
        if (value instanceof String s) {
            var trimmed = s.trim();
            if (trimmed.isEmpty()) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Ein leerer Text kann nicht in Datum und Uhrzeit umgewandelt werden."
                );
            }

            try {
                return IsoTimestampUtils.toOffsetString(IsoTimestampUtils.parseIsoInstant(trimmed));
            } catch (Exception ignored) {
                try {
                    return IsoTimestampUtils.toOffsetString(
                            resolveLocalDateTime(LocalDate.parse(trimmed).atStartOfDay())
                    );
                } catch (Exception ignored2) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Der Text %s kann nicht in Datum und Uhrzeit umgewandelt werden.",
                            StringUtils.quote(s)
                    );
                }
            }
        }

        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Ein Wert vom Typ %s kann nicht in das Format %s umgewandelt werden.",
                StringUtils.quote(valueTypeLabel(value)),
                StringUtils.quote(formatLabel(TARGET_TYPE_DATETIME))
        );
    }

    @Nonnull
    private static Instant resolveLocalDateTime(
            @Nonnull LocalDateTime value
    ) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var zoneId = ApplicationTimeZone.getZoneId();
        var validOffsets = zoneId.getRules().getValidOffsets(value);
        // LocalDateTime.atZone would silently move a nonexistent DST-gap value
        // forward. Action output must reject it rather than change user-entered fields.
        if (validOffsets.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die lokale Zeit %s existiert in der Zeitzone der Anwendung (%s) nicht.",
                    StringUtils.quote(value.toString()),
                    StringUtils.quote(zoneId.getId())
            );
        }

        // ZoneRules lists the earlier offset first during a DST overlap.
        return value.atOffset(validOffsets.getFirst()).toInstant();
    }

    @Nonnull
    private static String formatLabel(@Nonnull String format) {
        return switch (format) {
            case TARGET_TYPE_ANY -> "Unverändert";
            case TARGET_TYPE_STRING -> "Text";
            case TARGET_TYPE_NUMBER -> "Zahl";
            case TARGET_TYPE_BOOLEAN -> "Ja/Nein";
            case TARGET_TYPE_DATE -> "Datum";
            case TARGET_TYPE_TIME -> "Uhrzeit";
            case TARGET_TYPE_DATETIME -> "Datum und Uhrzeit";
            default -> format;
        };
    }

    @Nonnull
    private static String valueTypeLabel(@Nonnull Object value) {
        if (value instanceof String) {
            return formatLabel(TARGET_TYPE_STRING);
        }
        if (value instanceof Number) {
            return formatLabel(TARGET_TYPE_NUMBER);
        }
        if (value instanceof Boolean) {
            return formatLabel(TARGET_TYPE_BOOLEAN);
        }
        if (value instanceof Map<?, ?>) {
            return "Objekt";
        }
        if (value instanceof List<?>) {
            return "Liste";
        }
        if (value instanceof LocalDate || value instanceof YearMonth || value instanceof Year) {
            return formatLabel(TARGET_TYPE_DATE);
        }
        if (value instanceof LocalTime) {
            return formatLabel(TARGET_TYPE_TIME);
        }
        if (value instanceof Instant || value instanceof OffsetDateTime
                || value instanceof ZonedDateTime || value instanceof LocalDateTime) {
            return formatLabel(TARGET_TYPE_DATETIME);
        }
        return value.getClass().getSimpleName();
    }

    private record VariableDefinition(
            @Nullable String targetPath,
            @Nullable String rowId,
            @Nullable String resultName,
            @Nonnull String targetType,
            @Nullable NoCodeOperand noCode,
            @Nonnull List<String> referencedResultIds
    ) {
    }

}
