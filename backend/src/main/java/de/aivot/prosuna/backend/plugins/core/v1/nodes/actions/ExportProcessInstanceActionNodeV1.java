package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.*;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.*;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.instanceexport.ExportScope;
import de.aivot.prosuna.backend.process.services.instanceexport.ProcessInstanceExportService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.ExportProcessInstanceActionNodeV1Config.*;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.*;

/** Materializes a point-in-time record for downstream storage or communication. */
@Component
public class ExportProcessInstanceActionNodeV1 implements ProcessNodeDefinition<ExportProcessInstanceActionNodeV1Config> {
    public static final String NODE_KEY = "export_process_instance";
    private static final String PORT = "output";
    private static final String FILE_NAME = "fileName";
    private static final String MIME_TYPE = "mimeType";
    private static final String SIZE = "sizeBytes";
    private static final String KEY = "attachmentKey";
    private static final String FILES = "files";
    private static final String SCOPE = "scope";
    private static final String TIME = "exportedAt";
    private static final String COUNT = "taskCount";

    private final ProcessInstanceExportService exports;
    private final ProcessInstanceAttachmentService attachments;
    private final ProcessInstanceAttachmentSetService sets;
    private final ProcessInstanceTaskRepository tasks;
    private final ProcessNodeRepository nodes;
    private final ProcessEdgeRepository edges;

    public ExportProcessInstanceActionNodeV1(@Nonnull ProcessInstanceExportService exports,
                                             @Nonnull ProcessInstanceAttachmentService attachments,
                                             @Nonnull ProcessInstanceAttachmentSetService sets,
                                             @Nonnull ProcessInstanceTaskRepository tasks,
                                             @Nonnull ProcessNodeRepository nodes,
                                             @Nonnull ProcessEdgeRepository edges) {
        this.exports = exports;
        this.attachments = attachments;
        this.sets = sets;
        this.tasks = tasks;
        this.nodes = nodes;
        this.edges = edges;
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
        return "Vorgangsverlauf exportieren";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Erstellt ein Verlaufsprotokoll als PDF oder ein ZIP-Paket mit den Daten des Vorgangs und legt die Datei als Anlage ab.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Dokumentieren Sie den bisherigen Verlauf eines Vorgangs, etwa nach einer Freigabe und vor der Ablage in einem Fachsystem.

                # Was richten Sie ein?

                Wählen Sie unter **„Exportumfang“** das Verlaufsprotokoll (PDF), das Verlaufspaket (ZIP) oder das Vorgangspaket (ZIP).
                Unter **„Dateiname“** können Sie einen eigenen Namen festlegen. Für das PDF können Sie unter **„Beginn des Verlaufs“** ein vorheriges Prozesselement auswählen.

                # Was passiert bei der Ausführung?

                Prosuna erstellt eine Momentaufnahme bis unmittelbar vor dieser Aufgabe. Bei einem Ausschnitt beginnt sie mit der letzten Ausführung des gewählten Elements.
                Beide ZIP-Pakete enthalten das PDF, den bisherigen Verlauf, das Ereignisprotokoll, die Elementdaten und Vorgangsdaten je Aufgabe sowie ein Anlagenverzeichnis.
                Das Vorgangspaket enthält zusätzlich die verfügbaren Anlagen ohne frühere Exportpakete. Danach geht es über „Export erstellt“ weiter.

                # Welches Ergebnis steht danach bereit?

                Die Datei steht in einem eigenen Anlagensatz bereit. Die Elementdaten enthalten die Dateiverweise, den Dateinamen, Typ, Größe, Exportumfang, Zeitpunkt und Anzahl der Aufgaben.
                Die Vorgangsdaten bleiben ohne Datenzuweisung unverändert. Im Vorgangsverlauf finden Sie einen Verweis auf die Anlage.

                # Wie sieht ein Beispiel aus?

                Wählen Sie nach zwei Freigaben das Verlaufsprotokoll und die erste Freigabe als Beginn. Legen Sie das PDF im nächsten Schritt zusammen mit dem geprüften Schreiben ab.

                # Was ist zu beachten?

                Der Export kann interne Vermerke und personenbezogene Angaben enthalten. Alle Personen mit Lesezugriff auf den Vorgang können die Anlage herunterladen.
                Prüfen Sie vor der Weitergabe, wer die Informationen erhalten darf. Fehlt das gewählte Startelement im durchlaufenen Prozesspfad, ist eine benötigte Anlage nicht lesbar oder wird die Größenbegrenzung überschritten, schlägt die Aufgabe fehl.
                """;
    }

    @Nonnull
    @Override
    public Class<ExportProcessInstanceActionNodeV1Config> getNodeConfigurationClass() {
        return ExportProcessInstanceActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    public AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues().putLiteral(SCOPE_FIELD_ID, ExportScope.Pdf.name());
    }

    @JsonIgnore
    @Nonnull
    @Override
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(ExportProcessInstanceActionNodeV1Config.class);
            layout.findChild(SCOPE_FIELD_ID, SelectInputElement.class).ifPresent(field -> field.setOptions(Arrays.stream(ExportScope.values())
                    .map(scope -> SelectInputElementOption.of(scope.name(), scope.label + (scope == ExportScope.Pdf ? " (PDF)" : " (ZIP)"))).toList()));
            layout.findChild(FIRST_FIELD_ID, SelectInputElement.class).ifPresent(field -> {
                field.setOptions(predecessors(context.thisNode()));
                field.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of(NoCodeEqualsOperator.OPERATOR_ID,
                        NoCodeReference.of(SCOPE_FIELD_ID), NoCodeStaticValue.of(ExportScope.Pdf.name()))).recalculateReferencedIds());
            });
            return layout;
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerErrorWithDetails(e, "Die Einstellungen für „Vorgangsverlauf exportieren“ konnten nicht geladen werden.", null);
        }
    }

    @Nonnull
    private List<SelectInputElementOption> predecessors(@Nonnull ProcessNodeEntity node) {
        if (node.getId() == null) return List.of();
        var incoming = new HashMap<Integer, List<Integer>>();
        for (var edge : edges.findAllByProcessIdAndProcessVersion(node.getProcessId(), node.getProcessVersion())) {
            incoming.computeIfAbsent(edge.getToNodeId(), ignored -> new ArrayList<>()).add(edge.getFromNodeId());
        }
        var seen = new HashSet<Integer>();
        var pending = new ArrayDeque<Integer>();
        pending.add(node.getId());
        while (!pending.isEmpty()) {
            var id = pending.remove();
            if (seen.add(id)) pending.addAll(incoming.getOrDefault(id, List.of()));
        }
        seen.remove(node.getId());
        return nodes.findAllByProcessIdAndProcessVersion(node.getProcessId(), node.getProcessVersion()).stream()
                .filter(n -> seen.contains(n.getId())).sorted(Comparator.comparing(ProcessNodeEntity::getDataKey))
                .map(n -> SelectInputElementOption.of(n.getDataKey(), n.getName() == null || n.getName().isBlank()
                        ? n.getDataKey() : n.getName() + " (" + n.getDataKey() + ")")).toList();
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull ExportProcessInstanceActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(PORT, "Export erstellt", "Die Exportdatei steht als Anlage bereit."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(FILE_NAME, "Dateiname", "Der Name der Exportdatei.", "string"),
                new ProcessNodeOutput(MIME_TYPE, "Dateityp", "Der MIME-Typ der Exportdatei.", "string"),
                new ProcessNodeOutput(SIZE, "Dateigröße", "Die Größe der Datei in Bytes.", "number"),
                new ProcessNodeOutput(KEY, "Anlagenschlüssel", "Der Schlüssel der erzeugten Anlage.", "string"),
                new ProcessNodeOutput(FILES, "Dateiverweise", "Der Verweis auf die Datei für weitere Aufgaben.", "Array<{ name: string; originalFileName: string; uri: string; size: number; }>"),
                new ProcessNodeOutput(SCOPE, "Exportumfang", "Die gewählte Exportvariante.", "'Pdf' | 'History' | 'Instance'"),
                new ProcessNodeOutput(TIME, "Exportzeitpunkt", "Der Zeitpunkt der Momentaufnahme.", "string"),
                new ProcessNodeOutput(COUNT, "Anzahl der Aufgaben", "Die Anzahl der enthaltenen Aufgaben.", "number")
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity node, @Nonnull ExportProcessInstanceActionNodeV1Config config,
                                                     @Nonnull ProcessNodeDefinitionMetadata previous) {
        return ProcessNodeDefinitionMetadata.reuse(previous).addForwardedAttachmentSet(node.getDataKey(), getName(), null, false, node);
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<ExportProcessInstanceActionNodeV1Config> context) {
        var config = context.configuration();
        if (Arrays.stream(ExportScope.values()).noneMatch(scope -> scope.name().equals(config.scope))) {
            return Map.of(SCOPE_FIELD_ID, List.of("Wählen Sie einen verfügbaren Exportumfang aus."));
        }
        if (context.isAuthoring() && ExportScope.Pdf.name().equals(config.scope) && config.firstDataKey != null && !config.firstDataKey.isBlank()
                && predecessors(context.thisNode()).stream().noneMatch(option -> config.firstDataKey.equals(option.getValue()))) {
            return Map.of(FIRST_FIELD_ID, List.of("Wählen Sie ein vorheriges Prozesselement aus."));
        }
        return null;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<ExportProcessInstanceActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var config = context.getConfigurationOfExecutingNode();
        var scope = Arrays.stream(ExportScope.values()).filter(s -> s.name().equals(config.scope)).findFirst()
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie einen verfügbaren Exportumfang aus."));
        try {
            var saved = existingExport(context, scope);
            if (saved == null) {
                var result = exports.forAction(context, scope, config.firstDataKey, config.fileName);
                var maxFileSize = attachments.getMaxFileSizeInBytes();
                if (maxFileSize > 0 && result.bytes().length > maxFileSize) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Die Exportdatei überschreitet die zulässige Dateigröße des Speicheranbieters. Prüfen Sie den Exportumfang und die Einstellungen des Speicheranbieters.");
                }
                var instanceId = context.getThisProcessInstance().getId();
                var taskId = context.getThisTask().getId();
                var set = sets.create(new ProcessInstanceAttachmentSetEntity().setName(result.fileName())
                        .setDataKey(context.getThisNode().getDataKey()).setProcessInstanceId(instanceId).setProcessInstanceTaskId(taskId));
                var file = attachments.create(ProcessInstanceAttachmentEntity.of(result.fileName(), 1, instanceId, taskId, result.bytes())
                        .setAttachmentSetId(set.getId()));
                saved = new Saved(file, result.bytes().length, result.exportedAt(), result.taskCount());
            }
            var file = saved.file();
            var data = new LinkedHashMap<String, Object>();
            data.put(FILE_NAME, file.getFileName());
            data.put(MIME_TYPE, scope.mimeType());
            data.put(SIZE, saved.size());
            data.put(KEY, file.getKey().toString());
            data.put(FILES, List.of(FileUploadMultipartInputService.buildAttachmentItem(file, saved.size())));
            data.put(SCOPE, scope.name());
            data.put(TIME, saved.exportedAt().toString());
            data.put(COUNT, saved.count());
            return new ProcessNodeExecutionResultTaskCompleted().setViaPort(PORT)
                    .setProcessData(context.getCurrentProcessExecutionData().getProcessData()).setNodeData(data);
        } catch (ResponseException e) {
            if (e.getStatus().is4xxClientError()) throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, e.getTitle());
            throw new ProcessNodeExecutionExceptionIO(e, "Die Exportdatei konnte nicht erstellt oder gespeichert werden. Prüfen Sie die Anlagen und den Speicheranbieter.");
        }
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<ExportProcessInstanceActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        return "Der Vorgangsverlauf wurde als „" + summary.value(FILE_NAME) + "“ exportiert."
                + detail("Anzahl der Aufgaben", summary.data(COUNT))
                + section("Anlage", document(summary.data(KEY), "Export herunterladen"))
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    private record Saved(@Nonnull ProcessInstanceAttachmentEntity file, long size, @Nonnull Instant exportedAt, int count) {}

    /** Only retries may reuse an export. A normal loop iteration always records a new snapshot. */
    @Nullable
    private Saved existingExport(@Nonnull ProcessNodeExecutionInitContext<?> context, @Nonnull ExportScope scope) throws ResponseException {
        var instanceId = context.getThisProcessInstance().getId();
        var seen = new HashSet<Long>();
        var task = context.getThisTask();
        while (task != null && seen.add(task.getId()) && instanceId.equals(task.getProcessInstanceId())
                && context.getThisNode().getId().equals(task.getProcessNodeId())) {
            var set = sets.retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(instanceId, task.getId(), context.getThisNode().getDataKey());
            if (set.isPresent()) {
                var files = attachments.findAllByAttachmentSetId(set.get().getId());
                if (!files.isEmpty()) {
                    var data = task.getNodeData();
                    for (var file : files) {
                        if (instanceId.equals(file.getProcessInstanceId()) && task.getId().equals(file.getProcessInstanceTaskId())
                                && file.getKey().toString().equals(data.get(KEY)) && scope.name().equals(data.get(SCOPE))
                                && file.getSizeInBytes() != null && data.get(COUNT) instanceof Number count) {
                            return new Saved(file, file.getSizeInBytes(), task.getStarted(), count.intValue());
                        }
                    }
                    throw ResponseException.conflict("Eine Exportdatei ist bereits vorhanden. Prüfen Sie die Anlage und die vorherige Ausführung.");
                }
            }
            task = task.getRestartForTaskId() == null ? null : tasks.findById(task.getRestartForTaskId()).orElse(null);
        }
        return null;
    }
}
