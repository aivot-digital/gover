package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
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
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.utils.MapUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.CounterActionNodeV1Config.VARIABLE_FIELD_ID;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;

/**
 * Updates a counter in process data or carries it forward from the last completed execution of this node.
 */
@Component
public class CounterActionNodeV1 implements ProcessNodeDefinition<CounterActionNodeV1Config> {

    public static final String NODE_KEY = "counter";

    private static final String PORT_NAME = "output";

    private static final String OUTPUT_VALUE = "value";
    private static final String OUTPUT_PREVIOUS_VALUE = "previousValue";
    private static final String OUTPUT_INCREMENT = "increment";
    private static final String OUTPUT_STORAGE_TARGET = "storageTarget";
    private static final String OUTPUT_STORAGE_MODE = "storageMode";
    private static final String VALUE_OUTPUT_STORAGE_MODE_PROCESS_DATA = "processData";
    private static final String VALUE_OUTPUT_STORAGE_MODE_NODE_DATA = "nodeData";

    private static final long DEFAULT_INCREMENT = 1L;

    private final ProcessInstanceTaskRepository processInstanceTaskRepository;

    public CounterActionNodeV1(ProcessInstanceTaskRepository processInstanceTaskRepository) {
        this.processInstanceTaskRepository = processInstanceTaskRepository;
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
        return "Zähler";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Aktualisiert einen Zählerstand innerhalb eines Vorgangs, zum Beispiel um Wiederholungen zu zählen.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Zählen Sie, wie oft ein Schritt innerhalb eines Vorgangs ausgeführt wird. Eine nachfolgende Bedingung kann den Zählerstand verwenden, um beispielsweise nach drei Wiederholungen einen anderen Prozesspfad zu wählen.

                # Was richten Sie ein?

                Legen Sie unter **„Änderung pro Ausführung“** fest, um welchen Wert sich der Zählerstand verändert. Sie können die Zahl fest eingeben oder über eine Variable, einen No-Code-Ausdruck oder ein Low-Code-Skript bestimmen. Ohne Angabe wird der Zählerstand um `1` erhöht. Negative Werte verringern den Stand. Bei `0` bleibt er gleich.

                Optional geben Sie unter **„Speicherort in den Vorgangsdaten“** einen Pfad an, zum Beispiel `schleife.anzahl`. Dann wird der bisherige Stand dort gelesen und der neue dort gespeichert. Ohne Angabe führt das Element seinen letzten erfolgreich abgeschlossenen Zählerstand im selben Vorgang fort.

                # Was passiert bei der Ausführung?

                Das Element liest den bisherigen Zählerstand und addiert die festgelegte Änderung. Fehlt ein bisheriger Stand, beginnt die Berechnung bei `0`. Anschließend wird der Vorgang über den Ausgang „Zähler aktualisiert“ fortgesetzt.

                Der Zähler löst selbst keine Wiederholung aus. Dafür verbinden Sie die erforderlichen Schritte und ergänzen eine Bedingung für den weiteren Ablauf.

                # Welches Ergebnis steht danach bereit?

                Der neue und der vorherige Zählerstand sowie die verwendete Änderung stehen in den Elementdaten bereit. Unter „Ausgangsdaten“ können Sie diese Werte über eine Datenzuordnung zusätzlich in den Vorgangsdaten bereitstellen. Haben Sie einen Speicherort angegeben, wird der neue Stand dort automatisch gespeichert.

                Die Zusammenfassung im Vorgangsverlauf zeigt die Änderung sowie den vorherigen und den neuen Zählerstand. Eine hinterlegte Kurzbeschreibung wird ebenfalls angezeigt.

                # Wie sieht ein Beispiel aus?

                Verwenden Sie die Änderung `1` und verbinden Sie den Ausgang „Zähler aktualisiert“ mit einer „Bedingten Verzweigung“. Prüfen Sie in der Bedingung, ob der Elementdatenwert „Neuer Zählerstand“ mindestens `3` beträgt. Verbinden Sie „Bedingung nicht erfüllt“ mit den Schritten, die wiederholt werden sollen, und „Bedingung erfüllt“ mit dem Schritt nach der Schleife.

                Berechnet ein No-Code-Ausdruck den bisherigen Zählerstand plus `1`, liefert er bei einem Stand von `3` den Wert `4`. Prosuna verwendet diese `4` als Änderung und speichert den neuen Zählerstand `7`.

                # Was ist zu beachten?

                Ein vorhandener Zählerstand muss eine ganze Zahl sein. Sie kann auch als Text vorliegen, zum Beispiel `"42"`. Bei einem ungültigen Stand oder einem Ergebnis außerhalb des Bereichs von `-9223372036854775808` bis `9223372036854775807` schlägt die Aufgabe fehl. Das Zahlenfeld rundet die Änderung auf ganze Zahlen.

                Beim Lesen in Low-Code-Skripten können Zählerstände außerhalb des Bereichs von `-2147483648` bis `2147483647` verfälscht werden. Verwenden Sie für Vergleiche mit größeren oder kleineren Zählerständen einen No-Code-Ausdruck.

                Der neue Zählerstand wird automatisch am gewählten Speicherort eingetragen. Wenn Sie weitere Ausgangsdaten zuordnen, wählen Sie Zielpfade außerhalb dieses Speicherorts.
                """;
    }

    @Nonnull
    @Override
    public Class<CounterActionNodeV1Config> getNodeConfigurationClass() {
        return CounterActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            return ElementPOJOMapper.createFromPOJO(CounterActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Konfiguration des Prozesselements konnte nicht geladen werden.");
        }
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull CounterActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME,
                        "Zähler aktualisiert",
                        "Der Vorgang wird nach der Berechnung des neuen Zählerstands fortgesetzt."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_VALUE,
                        "Neuer Zählerstand",
                        "Der berechnete Zählerstand nach dieser Ausführung.",
                        "number"
                ),
                new ProcessNodeOutput(
                        OUTPUT_PREVIOUS_VALUE,
                        "Vorheriger Zählerstand",
                        "Der Zählerstand vor der Änderung.",
                        "number"
                ),
                new ProcessNodeOutput(
                        OUTPUT_INCREMENT,
                        "Änderung pro Ausführung",
                        "Die bei dieser Ausführung addierte Zahl. Negative Zahlen verringern den Zählerstand.",
                        "number"
                )
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull CounterActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        var storagePath = StringUtils.toNullableTrimmedString(configuration.variable);
        if (storagePath == null) {
            return previousMetadata;
        }

        return ProcessNodeDefinitionMetadata.reuse(previousMetadata)
                .addForwardedProcessDataKey(new ProcessNodeDefinitionMetadata.ForwardedProcessDataKey(
                        storagePath,
                        "Zählerstand",
                        null,
                        processNodeEntity,
                        null, null, null, null, null,
                        false,
                        "number"
                ));
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<CounterActionNodeV1Config> context) {
        var storagePath = context.configuration().variable;
        if (!context.isAuthoring() || !ProcessDataValueUtils.isValidDestinationKey(storagePath, false, false)) {
            return null;
        }

        var conflict = findStorageMappingConflict(context.thisNode(), storagePath);
        return conflict == null ? null : Map.of(VARIABLE_FIELD_ID, List.of(conflict));
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<CounterActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var storagePath = StringUtils.toNullableTrimmedString(configuration.variable);
        var execData = context.getCurrentProcessExecutionData();

        long increment;
        try {
            increment = configuration.increment == null ? DEFAULT_INCREMENT : toExactLong(configuration.increment);
        } catch (NumberFormatException | ArithmeticException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Zähler konnte nicht aktualisiert werden. Geben Sie unter „Änderung pro Ausführung“ eine ganze Zahl im unterstützten Bereich ein."
            );
        }

        long previousValue;
        if (storagePath == null) {
            previousValue = getLastCounterValueFromPreviousInstantiation(context);
        } else {
            if (!ProcessDataValueUtils.isValidDestinationKey(storagePath, false, false)) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Geben Sie unter „Speicherort in den Vorgangsdaten“ einen gültigen Pfad ohne Platzhalter ein."
                );
            }
            // Check already published configurations before updating the counter as well.
            var conflict = findStorageMappingConflict(context.getThisNode(), storagePath);
            if (conflict != null) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(conflict);
            }
            previousValue = readCounterValue(ProcessDataValueUtils.resolveProcessDataValue(execData, storagePath), storagePath);
        }

        long nextValue;
        try {
            nextValue = Math.addExact(previousValue, increment);
        } catch (ArithmeticException e) {
            throw new ProcessNodeExecutionExceptionInvalidDataType(
                    "Der neue Zählerstand liegt außerhalb des unterstützten Zahlenbereichs. Prüfen Sie den bisherigen Zählerstand und die Änderung pro Ausführung."
            );
        }

        // The execution data can reference a previous task's snapshot. Counter writes and output mappings can both
        // update nested containers, so complete the task with its own process data.
        var resultData = new ProcessExecutionData().addProcessData(MapUtils.deepCopy(execData.getProcessData()));
        if (storagePath != null) {
            try {
                ProcessDataValueUtils.writeProcessDataValue(resultData, storagePath, nextValue);
            } catch (IllegalStateException e) {
                throw new ProcessNodeExecutionExceptionInvalidDataType(
                        "Der Zählerstand kann am Speicherort %s nicht geschrieben werden. Prüfen Sie die Struktur der Vorgangsdaten an diesem Pfad.",
                        StringUtils.quote(storagePath)
                );
            }
        }

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_VALUE, nextValue);
        nodeData.put(OUTPUT_PREVIOUS_VALUE, previousValue);
        nodeData.put(OUTPUT_INCREMENT, increment);
        nodeData.put(OUTPUT_STORAGE_TARGET, storagePath);
        nodeData.put(OUTPUT_STORAGE_MODE, storagePath == null ? VALUE_OUTPUT_STORAGE_MODE_NODE_DATA : VALUE_OUTPUT_STORAGE_MODE_PROCESS_DATA);

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_NAME)
                .setProcessData(resultData.getProcessData())
                .setNodeData(nodeData);
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<CounterActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var increment = summary.data(OUTPUT_INCREMENT);
        var amount = increment instanceof Number number ? number.doubleValue() : 0;
        var storageTarget = summary.data(OUTPUT_STORAGE_TARGET);
        var variable = storageTarget instanceof String path && StringUtils.isNotNullOrEmpty(path)
                ? path : context.thisNode().resolveName(this);
        var change = amount > 0 ? " um " + text(increment) + " erhöht"
                : amount < 0 ? " um " + text(new BigDecimal(increment.toString()).abs().stripTrailingZeros().toPlainString()) + " verringert"
                : " nicht verändert";
        return "Der Zähler „" + text(variable) + "“ wurde" + change + "."
                + detail("Vorheriger Zählerstand", summary.data(OUTPUT_PREVIOUS_VALUE))
                + detail("Neuer Zählerstand", summary.data(OUTPUT_VALUE))
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nullable
    private String findStorageMappingConflict(@Nonnull ProcessNodeEntity node, @Nonnull String storagePath) {
        var storageSegments = ProcessDataValueUtils.parseDestinationKeySegments(storagePath, false);
        for (var output : getOutputs()) {
            var targetPath = node.getOutputMappings().get(output.key());
            if (!ProcessDataValueUtils.isValidDestinationKey(targetPath, false, true)) {
                continue;
            }
            var targetSegments = ProcessDataValueUtils.parseDestinationKeySegments(targetPath, false);
            if (pathsConflict(storageSegments, targetSegments, OUTPUT_VALUE.equals(output.key()))) {
                return "Die Datenzuordnung für %s überschneidet sich mit dem Speicherort %s. Wählen Sie unter „Ausgangsdaten“ einen anderen Zielpfad."
                        .formatted(StringUtils.quote(output.label()), StringUtils.quote(storagePath));
            }
        }
        return null;
    }

    private static boolean pathsConflict(@Nonnull List<String> storageSegments, @Nonnull List<String> targetSegments, boolean mapsNewValue) {
        for (int i = 0; i < Math.min(storageSegments.size(), targetSegments.size()); i++) {
            var storageSegment = storageSegments.get(i);
            var targetSegment = targetSegments.get(i);
            boolean storageIsIndex = Character.isDigit(storageSegment.charAt(0));
            if (storageSegment.equals(targetSegment) || (storageIsIndex && "*".equals(targetSegment))) {
                continue;
            }
            // At a shared parent, array entries and object properties require incompatible containers.
            var targetIsIndex = Character.isDigit(targetSegment.charAt(0)) || "*".equals(targetSegment);
            return storageIsIndex != targetIsIndex;
        }
        // A mapping can safely write the new value to the same leaf, even when it also matches other list entries.
        return storageSegments.size() != targetSegments.size() || !mapsNewValue;
    }

    private static long readCounterValue(@Nullable Object value, @Nullable String storagePath) throws ProcessNodeExecutionExceptionInvalidDataType {
        if (value == null) {
            return 0L;
        }
        try {
            return toExactLong(value);
        } catch (NumberFormatException | ArithmeticException e) {
            if (storagePath == null) {
                throw new ProcessNodeExecutionExceptionInvalidDataType(
                        "Der Zählerstand der letzten abgeschlossenen Aufgabe ist keine ganze Zahl im unterstützten Bereich. Prüfen Sie die Elementdaten im Vorgangsverlauf."
                );
            }
            throw new ProcessNodeExecutionExceptionInvalidDataType(
                    "Am Speicherort %s muss eine ganze Zahl im unterstützten Bereich stehen. Prüfen Sie den Zählerstand in den Vorgangsdaten.",
                    StringUtils.quote(storagePath)
            );
        }
    }

    private static long toExactLong(@Nonnull Object value) {
        return switch (value) {
            case Long number -> number;
            case Integer number -> number.longValue();
            // A floating-point number's shortest text representation can differ from its exact integer value.
            case Double number -> new BigDecimal(number).longValueExact();
            case Float number -> new BigDecimal(number.doubleValue()).longValueExact();
            case BigDecimal number -> number.longValueExact();
            case Number number -> new BigDecimal(number.toString()).longValueExact();
            case String number -> new BigDecimal(number.trim()).longValueExact();
            default -> throw new NumberFormatException();
        };
    }

    private long getLastCounterValueFromPreviousInstantiation(@Nonnull ProcessNodeExecutionInitContext<CounterActionNodeV1Config> context) throws ProcessNodeExecutionExceptionInvalidDataType {
        // The current task is already running. A failed or restarted attempt must not reset the counter.
        var previousValue = processInstanceTaskRepository
                .findFirstByProcessInstanceIdAndProcessNodeIdAndStatusOrderByStartedDescIdDesc(
                        context.getThisProcessInstance().getId(),
                        context.getThisNode().getId(),
                        ProcessTaskStatus.Completed
                )
                .map(ProcessInstanceTaskEntity::getNodeData)
                .map(nodeData -> nodeData.get(OUTPUT_VALUE))
                .orElse(null);
        return readCounterValue(previousValue, null);
    }
}
