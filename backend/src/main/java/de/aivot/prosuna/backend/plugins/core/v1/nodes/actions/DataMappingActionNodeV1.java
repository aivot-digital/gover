package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeNotOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeIfOperator;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.utils.MapUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataMappingActionNodeV1Config.*;
import static de.aivot.prosuna.backend.process.models.ProcessDataValueUtils.formatDestinationKeySegments;
import static de.aivot.prosuna.backend.process.models.ProcessDataValueUtils.parseDestinationKeySegments;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;

/** Restructures process data atomically and reports each rule without storing copies of its inputs. */
@Component
public class DataMappingActionNodeV1 implements ProcessNodeDefinition<DataMappingActionNodeV1Config> {
    public static final String NODE_KEY = "data_mapping";

    private static final String PORT_OUTPUT = "output";
    private static final String OUTPUT_RULE_COUNT = "mappedRuleCount";
    private static final String OUTPUT_RULE_RESULTS = "ruleResults";
    private static final String OVERLAPPING_PATHS = "Quelle und Ziel dürfen nicht ineinander liegen oder auf andere Quelltreffer derselben Regel zeigen.";
    private static final String SHIFTED_TARGET_INDEX = "Beim Entfernen der Quelle würde sich eine Listenposition am Ziel verschieben. Wählen Sie ein anderes Ziel.";

    private final InputVariableResolver inputVariableResolver;

    public DataMappingActionNodeV1(@Nonnull InputVariableResolver inputVariableResolver) {
        this.inputVariableResolver = inputVariableResolver;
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
        return "Vorgangsdaten umstrukturieren";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Kopiert, verschiebt oder löscht Werte, Objekte und Listen nach Regeln.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Ordnen Sie vorhandene Vorgangsdaten automatisch für die weitere Bearbeitung neu an. Zum Beispiel können Sie Angaben für einen Export zusammenstellen oder Werte aus dem aktuellen Datenstand des Vorgangs entfernen.

                # Was richten Sie ein?

                Fügen Sie unter **„Regeln für die Vorgangsdaten“** mindestens eine Regel hinzu. Wählen Sie unter **„Aktion“** zwischen **„Kopieren“**, **„Verschieben“** und **„Löschen“**. Geben Sie die **„Quelle“** und bei Kopier- oder Verschieberegeln das **„Ziel“** an. Beim Verschieben wird der Wert am Ziel gespeichert und anschließend an der Quelle entfernt.

                Mit `[0]` wählen Sie einen einzelnen Listeneintrag aus. Mit `[*]` durchlaufen Sie die vorhandenen Listenpositionen. Quelle und Ziel brauchen beim Kopieren und Verschieben gleich viele Platzhalter. Prosuna übernimmt die Indizes der Treffer in den Zielpfad.

                # Was passiert bei der Ausführung?

                Prosuna führt die Regeln in der angezeigten Reihenfolge aus. Jede weitere Regel verwendet den Datenstand der vorherigen Regel. Kopieren und Verschieben ersetzen vorhandene Zielwerte. Ein vorhandener `null`-Wert wird übertragen. Fehlt der Quellpfad, überspringt Prosuna den Eintrag und erhält den Zielwert.

                Der Vorgang erhält den geänderten Datenstand, sobald alle Regeln erfolgreich verarbeitet wurden. Anschließend wird er am Ausgang **„Vorgangsdaten umstrukturiert“** fortgesetzt.

                # Welches Ergebnis steht danach bereit?

                Folgeschritte verwenden die aktualisierten Vorgangsdaten. Die Ausgänge **„Anzahl verarbeiteter Regeln“** und **„Regelergebnisse“** liefern die Regelanzahl sowie je Regel Aktion, Pfade, Status und Trefferzahl. Die Regelergebnisse weisen aus, wie viele Werte geschrieben oder entfernt wurden. Im Vorgangsverlauf sehen Sie eine Zusammenfassung der Regeln.

                # Wie sieht ein Beispiel aus?

                Kopieren Sie `personen[*].name` nach `export[*].name`, um die vorhandenen Namen für einen Export bereitzustellen. Fehlt ein Name, bleibt ein bereits vorhandener Wert an derselben Zielposition erhalten. Sie können die Kopie unter `export` unabhängig von der Quelle weiterbearbeiten.

                # Was ist zu beachten?

                Kopieren oder Verschieben auf denselben Pfad lässt den Datenstand unberührt. Liegt einer der beiden Pfade innerhalb des anderen, schlägt die Regel fehl. Beim Löschen eines Listeneintrags rücken die folgenden Einträge nach. Verschieberegeln schlagen fehl, wenn sich dadurch ein Zielindex derselben Regel verschieben würde. Mit **„Leere übergeordnete Objekte und Listen entfernen“** können Sie Strukturen entfernen, die beim Löschen oder Verschieben leer werden.
                """;
    }

    @Nonnull
    @Override
    public Class<DataMappingActionNodeV1Config> getNodeConfigurationClass() {
        return DataMappingActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(DataMappingActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für „Vorgangsdaten umstrukturieren“ konnten nicht geladen werden.");
        }

        layout.findChild(OPERATION_FIELD_ID, SelectInputElement.class).ifPresent(field -> {
            field.setOptions(Arrays.stream(Operation.values())
                    .map(operation -> SelectInputElementOption.of(operation.key, operation.label))
                    .toList());
            // Older rules only used deleteOnly when cleanupSource was enabled. A saved operation overrides this default.
            var ifOperator = new NoCodeIfOperator().getIdentifier();
            var operationDefault = new ElementValueFunctions().setNoCode(NoCodeExpression.of(ifOperator,
                    NoCodeReference.of(CLEANUP_SOURCE_FIELD_ID),
                    NoCodeExpression.of(ifOperator, NoCodeReference.of(DELETE_ONLY_FIELD_ID),
                            NoCodeStaticValue.of(Operation.Delete.key), NoCodeStaticValue.of(Operation.Move.key)),
                    NoCodeStaticValue.of(Operation.Copy.key)));
            operationDefault.recalculateReferencedIds();
            field.setValue(operationDefault);
        });
        layout.findChild(TARGET_FIELD_ID, ProcessDataKeyInputElement.class).ifPresent(field -> field.setVisibility(
                ElementVisibilityFunctions.of(NoCodeExpression.of(NoCodeNotOperator.OPERATOR_ID,
                        NoCodeExpression.of(NoCodeEqualsOperator.OPERATOR_ID,
                                NoCodeReference.of(OPERATION_FIELD_ID), NoCodeStaticValue.of(Operation.Delete.key))))
                        .recalculateReferencedIds()
        ));
        return layout;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull DataMappingActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(PORT_OUTPUT, "Vorgangsdaten umstrukturiert",
                "Der Vorgang wird fortgesetzt, nachdem alle Regeln verarbeitet wurden."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(OUTPUT_RULE_COUNT, "Anzahl verarbeiteter Regeln",
                        "Anzahl der geprüften Regeln einschließlich übersprungener Regeln.", "number"),
                new ProcessNodeOutput(OUTPUT_RULE_RESULTS, "Regelergebnisse",
                        "Aktion, Pfade und Status je Regel sowie die Anzahl der gefundenen und der geschriebenen oder gelöschten Werte.",
                        "Array<{ ruleNumber: number; operation: 'copy' | 'move' | 'delete'; source: string; target: string | null; "
                                + "status: 'applied' | 'skipped'; matchedCount: number; affectedCount: number; }>")
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity node,
                                                     @Nonnull DataMappingActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (configuration.rules == null) {
            return previousMetadata;
        }
        var targets = new LinkedHashSet<String>();
        for (var configuredRule : configuration.rules) {
            try {
                var rule = parseRule(configuredRule);
                if (rule.operation() != Operation.Delete && !rule.source().equals(rule.target())) {
                    targets.add(formatDestinationKeySegments(rule.target()));
                }
            } catch (IllegalArgumentException ignored) {
                // Incomplete rules have no reliable target during authoring.
            }
        }
        if (targets.isEmpty()) {
            return previousMetadata;
        }
        var metadata = ProcessNodeDefinitionMetadata.reuse(previousMetadata);
        targets.forEach(target -> metadata.addForwardedProcessDataKey(target, target, null, node));
        return metadata;
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<DataMappingActionNodeV1Config> context) {
        var rules = context.configuration().rules;
        if (rules == null) {
            return null;
        }

        var container = context.derivedRuntimeElementData().getElementStates().get(RULES_FIELD_ID);
        var rowStates = container == null ? null : container.getSubStates();
        var problems = new ArrayList<String>();
        for (int i = 0; i < rules.size(); i++) {
            if (rowStates != null && i < rowStates.size()
                    && rowStates.get(i).getStates().values().stream().anyMatch(state -> state.getError() != null)) {
                continue;
            }
            try {
                parseRule(rules.get(i));
            } catch (IllegalArgumentException e) {
                problems.add(ruleProblem(i + 1, e.getMessage()));
            }
        }
        return problems.isEmpty() ? null : Map.of(RULES_FIELD_ID, problems);
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<DataMappingActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        if (configuration.rules == null || configuration.rules.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Fügen Sie mindestens eine Regel für die Vorgangsdaten hinzu.");
        }

        var workingData = new ProcessExecutionData().addProcessData(MapUtils.deepCopy(context.getCurrentProcessExecutionData().getProcessData()));
        var ruleResults = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < configuration.rules.size(); i++) {
            try {
                var rule = parseRule(configuration.rules.get(i));
                ruleResults.add(executeRule(workingData, rule, i + 1, Boolean.TRUE.equals(configuration.cleanupEmptyContainers)));
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, ruleProblem(i + 1, e.getMessage()));
            }
        }

        return ProcessNodeExecutionResultTaskCompleted.of(PORT_OUTPUT)
                .setProcessData(workingData.getProcessData())
                .setNodeData(Map.of(OUTPUT_RULE_COUNT, ruleResults.size(), OUTPUT_RULE_RESULTS, ruleResults));
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<DataMappingActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var count = summary.data(OUTPUT_RULE_COUNT);
        var markdown = new StringBuilder(count instanceof Number number && number.intValue() == 1
                ? "Es wurde eine Regel zur Umstrukturierung der Vorgangsdaten verarbeitet."
                : "Es wurden " + text(count) + " Regeln zur Umstrukturierung der Vorgangsdaten verarbeitet.");
        for (var entry : ExecutionSummaryMarkdown.list(summary.data(OUTPUT_RULE_RESULTS))) {
            var result = ExecutionSummaryMarkdown.map(entry);
            if (!(result.get("ruleNumber") instanceof Number ruleNumber) || !(result.get("source") instanceof String source)) {
                continue;
            }
            var operation = Arrays.stream(Operation.values()).filter(candidate -> candidate.key.equals(result.get("operation")))
                    .map(candidate -> candidate.label).findFirst().orElse("Regel");
            var path = result.get("target") instanceof String target ? source + " → " + target : source;
            var affected = result.get("affectedCount");
            var outcome = "skipped".equals(result.get("status")) ? "Übersprungen"
                    : affected instanceof Number number && number.intValue() == 1 ? "1 Wert verarbeitet"
                    : affected + " Werte verarbeitet";
            markdown.append(detail("Regel %s · %s".formatted(ruleNumber, operation), path + " · " + outcome));
        }
        return markdown + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    private Map<String, Object> executeRule(@Nonnull ProcessExecutionData data, @Nonnull Rule rule,
                                             int ruleNumber, boolean cleanupEmptyContainers) {
        var sourceKey = formatDestinationKeySegments(rule.source());
        var targetKey = formatDestinationKeySegments(rule.target());
        var sources = new HashSet<List<String>>();
        var changes = new ArrayList<Change>();
        for (var match : ProcessDataValueUtils.resolveMatchingProcessDataValues(data, sourceKey)) {
            if (match.value() == null && !inputVariableResolver.resolve(
                    new InputVariableReference(InputVariableSource.ProcessData, match.destinationKey(), null), data).found()) {
                continue;
            }
            var source = parseDestinationKeySegments(match.destinationKey(), false);
            sources.add(source);
            if (rule.operation() == Operation.Delete) {
                changes.add(new Change(source, List.of(), null));
                continue;
            }
            var target = match.wildcardIndices().isEmpty() ? rule.target() : parseDestinationKeySegments(
                    ProcessDataValueUtils.materializeDestinationKey(targetKey, match.wildcardIndices()), false);
            if (!source.equals(target)) {
                changes.add(new Change(source, target, MapUtils.deepCopyValue(match.value())));
            }
        }

        if (rule.operation() != Operation.Delete) {
            var sourceAncestors = new HashSet<List<String>>();
            sources.forEach(source -> ancestors(source).forEach(sourceAncestors::add));
            for (var change : changes) {
                var target = change.target();
                if (sources.contains(target) || sourceAncestors.contains(target) || ancestors(target).anyMatch(sources::contains)) {
                    throw new IllegalArgumentException(OVERLAPPING_PATHS);
                }
            }
            for (var change : changes) {
                ProcessDataValueUtils.writeProcessDataValue(data, formatDestinationKeySegments(change.target()), change.value());
            }
        }

        if (rule.operation() != Operation.Copy) {
            var targetIndices = new HashMap<List<String>, Integer>();
            if (rule.operation() == Operation.Move) {
                changes.forEach(change -> listIndices(change.target()).forEach(index ->
                        targetIndices.merge(change.target().subList(0, index), Integer.parseInt(change.target().get(index)), Math::max)));
            }
            // Wildcard bindings are returned in ascending order. Remove in reverse so list positions stay valid.
            for (var change : changes.reversed()) {
                removeSource(data, change.source(), targetIndices, cleanupEmptyContainers);
            }
        }

        var result = new LinkedHashMap<String, Object>();
        result.put("ruleNumber", ruleNumber);
        result.put("operation", rule.operation().key);
        result.put("source", sourceKey);
        result.put("target", rule.operation() == Operation.Delete ? null : targetKey);
        result.put("status", changes.isEmpty() ? "skipped" : "applied");
        result.put("matchedCount", sources.size());
        result.put("affectedCount", changes.size());
        return result;
    }

    private static void removeSource(@Nonnull ProcessExecutionData data,
                                     @Nonnull List<String> source,
                                     @Nonnull Map<List<String>, Integer> targetIndices,
                                     boolean cleanupEmptyContainers) {
        var checkedLists = new ArrayList<ListSize>();
        if (!targetIndices.isEmpty()) {
            listIndices(source).forEach(index -> {
                var parent = source.subList(0, index);
                if (targetIndices.getOrDefault(parent, -1) > Integer.parseInt(source.get(index))
                        && ProcessDataValueUtils.resolveProcessDataValue(data, formatDestinationKeySegments(parent)) instanceof List<?> list) {
                    checkedLists.add(new ListSize(list, list.size()));
                }
            });
        }

        ProcessDataValueUtils.removeProcessDataValue(data, formatDestinationKeySegments(source), cleanupEmptyContainers);
        // Lists in the working data are mutable copies. Pruning can also shrink an outer list.
        if (checkedLists.stream().anyMatch(checked -> checked.list().size() < checked.size())) {
            throw new IllegalArgumentException(SHIFTED_TARGET_INDEX);
        }
    }

    @Nonnull
    private static Rule parseRule(@Nullable MappingRule configuration) {
        if (configuration == null) {
            throw new IllegalArgumentException("Prüfen Sie die Einstellungen der Regel.");
        }
        var operation = Operation.fromConfiguration(configuration);
        var source = parseDestinationKeySegments(configuration.source, false);
        if (source.isEmpty()) {
            throw new IllegalArgumentException("Geben Sie eine Quelle an.");
        }
        if (operation == Operation.Delete) {
            return new Rule(operation, source, List.of());
        }

        var target = parseDestinationKeySegments(configuration.target, false);
        if (target.isEmpty()) {
            throw new IllegalArgumentException("Geben Sie ein Ziel an.");
        }
        if (source.stream().filter("*"::equals).count() != target.stream().filter("*"::equals).count()) {
            throw new IllegalArgumentException("Verwenden Sie in Quelle und Ziel gleich viele Listenplatzhalter [*].");
        }
        if (ancestors(source).anyMatch(target::equals) || ancestors(target).anyMatch(source::equals)) {
            throw new IllegalArgumentException(OVERLAPPING_PATHS);
        }
        if (operation == Operation.Move && removesEarlierListEntry(source, target)) {
            throw new IllegalArgumentException(SHIFTED_TARGET_INDEX);
        }
        return new Rule(operation, source, target);
    }

    private static boolean removesEarlierListEntry(@Nonnull List<String> source, @Nonnull List<String> target) {
        var indexPosition = source.size() - 1;
        if (target.size() <= indexPosition || !source.subList(0, indexPosition).equals(target.subList(0, indexPosition))) {
            return false;
        }
        var sourceIndex = source.getLast();
        var targetIndex = target.get(indexPosition);
        return isListIndex(sourceIndex) && isListIndex(targetIndex)
                && Integer.parseInt(sourceIndex) < Integer.parseInt(targetIndex);
    }

    @Nonnull
    private static Stream<List<String>> ancestors(@Nonnull List<String> path) {
        return IntStream.range(1, path.size()).mapToObj(index -> path.subList(0, index));
    }

    @Nonnull
    private static IntStream listIndices(@Nonnull List<String> path) {
        return IntStream.range(0, path.size()).filter(index -> isListIndex(path.get(index)));
    }

    private static boolean isListIndex(@Nonnull String segment) {
        return Character.isDigit(segment.charAt(0));
    }

    @Nonnull
    private static String ruleProblem(int ruleNumber, @Nonnull String message) {
        return "Regel %d. %s".formatted(ruleNumber, message);
    }

    private enum Operation {
        Copy("copy", "Kopieren"),
        Move("move", "Verschieben"),
        Delete("delete", "Löschen");

        private final String key;
        private final String label;

        Operation(@Nonnull String key, @Nonnull String label) {
            this.key = key;
            this.label = label;
        }

        @Nonnull
        private static Operation fromConfiguration(@Nonnull MappingRule rule) {
            if (rule.operation == null) {
                if (!Boolean.TRUE.equals(rule.cleanupSource)) {
                    return Copy;
                }
                return Boolean.TRUE.equals(rule.deleteOnly) ? Delete : Move;
            }
            return Arrays.stream(values()).filter(operation -> operation.key.equals(rule.operation)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Wählen Sie Kopieren, Verschieben oder Löschen."));
        }
    }

    private record Rule(@Nonnull Operation operation, @Nonnull List<String> source, @Nonnull List<String> target) {
    }

    private record Change(@Nonnull List<String> source, @Nonnull List<String> target, @Nullable Object value) {
    }

    private record ListSize(@Nonnull List<?> list, int size) {
    }
}
