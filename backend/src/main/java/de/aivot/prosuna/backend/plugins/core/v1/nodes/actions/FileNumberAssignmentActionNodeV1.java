package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectProcessAccessConstraint;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeAndOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.ProcessNodeStaffView;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.FileNumberGeneratorService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.IdentifierTemplate;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;

/**
 * Adds a file number (Aktenzeichen) to the instance: taken from the configuration or process data, generated as UUID,
 * serial number or from an identifier template, or entered by staff in a task. The result handler adds the number on
 * completion, so a failed execution leaves the instance unchanged. Unlike case numbers, file numbers are not unique
 * and several instances may share one.
 */
@Component
public class FileNumberAssignmentActionNodeV1 implements ProcessNodeDefinition<FileNumberAssignmentActionNodeV1Config> {
    public static final String NODE_KEY = "assign_file_number";

    /** Matches the varchar(96) elements of process_instances.assigned_file_numbers. */
    public static final int MAX_FILE_NUMBER_LENGTH = 96;

    private static final String PORT_OUTPUT = "output";

    private static final String OUTPUT_FILE_NUMBER = "fileNumber";
    private static final String PROCESSED_BY_USER_ID = "processedByUserId";

    private static final String MODE_EXISTING = "existing";
    private static final String MODE_AUTOMATIC = "automatic";
    private static final String MODE_MANUAL = "manual";

    private static final String GENERATION_UUID = "uuid";
    private static final String GENERATION_SERIAL = "serial";
    private static final String GENERATION_TEMPLATE = "template";

    private static final String TASK_VIEW_TEXT = "text";
    private static final String TASK_VIEW_UI_DEFINITION = "uiDefinition";

    private static final String INVALID_MODE_MESSAGE =
            "Wählen Sie unter „Art der Vergabe“ „Bestehendes Aktenzeichen verwenden“, „Automatisch vergeben“ oder „Manuell vergeben“.";
    private static final String INVALID_GENERATION_MESSAGE =
            "Wählen Sie unter „Generierungslogik“ „UUID“, „Seriell fortlaufend“ oder „Formatvorlage“.";
    private static final String INVALID_TASK_VIEW_MESSAGE =
            "Wählen Sie unter „Aufgabenansicht“ „Textfeld“ oder „Eigene UI-Definition“.";
    private static final String INCOMPLETE_UI_DEFINITION_MESSAGE =
            "Für die eigene Aufgabenansicht fehlen die UI-Definition oder der Datenschlüssel des Aktenzeichens.";

    private static final String EVENT_ASSIGN = "assign";
    private static final String TASK_VIEW_ID = "file-number-task-view";
    private static final String TASK_FILE_NUMBER_FIELD_ID = "fileNumber";

    private static final ProcessNodeDeadlineDefinition PROCESSING_DEADLINE = new ProcessNodeDeadlineDefinition(
            "processing", "Vergabe des Aktenzeichens",
            "Zeit für die Eingabe des Aktenzeichens. Die Frist beginnt mit der Zuweisung der Mitarbeitendenaufgabe.",
            new ProcessNodePort("processing_overdue", "Fristüberschreitung: Vergabe des Aktenzeichens",
                    "Der Vorgang wird hier ohne neues Aktenzeichen fortgesetzt, wenn die Aufgabe nach Fristablauf automatisch beendet wurde."));

    private final AssignmentContextAssigneeResolverService assigneeResolverService;
    private final FileNumberGeneratorService fileNumberGeneratorService;
    private final ElementDerivationService elementDerivationService;
    private final ElementDataTransformService elementDataTransformService;
    private final AuthoredInputValueService authoredInputValueService;

    public FileNumberAssignmentActionNodeV1(AssignmentContextAssigneeResolverService assigneeResolverService,
                                            FileNumberGeneratorService fileNumberGeneratorService,
                                            ElementDerivationService elementDerivationService,
                                            ElementDataTransformService elementDataTransformService,
                                            AuthoredInputValueService authoredInputValueService) {
        this.assigneeResolverService = assigneeResolverService;
        this.fileNumberGeneratorService = fileNumberGeneratorService;
        this.elementDerivationService = elementDerivationService;
        this.elementDataTransformService = elementDataTransformService;
        this.authoredInputValueService = authoredInputValueService;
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
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic, ProcessNodeExecutionType.Manual};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Aktenzeichen vergeben";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Weist dem Vorgang ein bestehendes, automatisch erzeugtes oder manuell eingegebenes Aktenzeichen zu.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Mit diesem Prozesselement weisen Sie dem Vorgang ein Aktenzeichen zu. Über das Aktenzeichen lässt sich der Vorgang einer Akte zuordnen, zum Beispiel für die Kommunikation mit Beteiligten, die Dokumentenerstellung oder die Ablage in einem Fachsystem. Die Vorgangskennung des Vorgangs bleibt davon unabhängig bestehen.

                # Was richten Sie ein?

                Wählen Sie unter „Art der Vergabe“ eine der folgenden Möglichkeiten:

                - **Bestehendes Aktenzeichen verwenden:** Geben Sie unter „Aktenzeichen“ einen festen Wert an oder übernehmen Sie das Aktenzeichen aus den Vorgangsdaten, zum Beispiel aus der Antwort eines Fachsystems.
                - **Automatisch vergeben:** Wählen Sie unter „Generierungslogik“, wie Prosuna das Aktenzeichen erzeugt:
                  - **UUID:** eine zufällige, weltweit eindeutige Kennung mit 36 Zeichen, zum Beispiel 550e8400-e29b-41d4-a716-446655440000.
                  - **Seriell fortlaufend:** eine fortlaufende ganze Zahl (1, 2, 3 …).
                  - **Formatvorlage:** ein Aktenzeichen nach Ihrem Muster. Legen Sie unter „Formatvorlage“ fest, wie es gebildet wird. %YY steht für das zweistellige Jahr, %YYYY für das vierstellige Jahr. %M, %D, %h und %m stehen für Monat, Tag, Stunde und Minute. Verwenden Sie genau einmal %I(n) als fortlaufenden Zähler mit 4 bis 12 Stellen.
                - **Manuell vergeben:** Prosuna weist einer Person eine Mitarbeitendenaufgabe zu, in der sie das Aktenzeichen eingibt. Unter „Aufgabenansicht“ wählen Sie, wie die Aufgabe aussieht:
                  - **Textfeld:** Die Aufgabe enthält nur das Textfeld „Aktenzeichen“.
                  - **Eigene UI-Definition:** Sie gestalten die Aufgabe unter „UI-Definition der Aufgabe“ selbst, zum Beispiel mit Hinweisen oder weiteren Eingabeelementen. Geben Sie unter „Datenschlüssel des Aktenzeichens“ den Datenschlüssel des Eingabeelements an, in das das Aktenzeichen eingegeben wird.

                  Legen Sie anschließend unter „Verantwortlicher Personenkreis“ fest, wer das Aktenzeichen vergeben soll. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu.

                Für die manuelle Vergabe können Sie zusätzlich eine Frist einrichten.

                # Was passiert bei der Ausführung?

                Bei einem bestehenden oder automatisch vergebenen Aktenzeichen weist Prosuna das Aktenzeichen sofort zu und setzt den Vorgang über „Aktenzeichen zugewiesen“ fort.

                Bei „Seriell fortlaufend“ ermittelt Prosuna die höchste Zahl unter den Aktenzeichen aller Vorgänge, die nur aus Ziffern bestehen, und erhöht sie um eins. Bei einer Formatvorlage ermittelt Prosuna den höchsten bisherigen Zählerstand unter den Aktenzeichen aller Vorgänge, die vor und nach dem Zähler dieselben Bestandteile haben, und erhöht ihn um eins. Ändert sich beispielsweise das Jahr, beginnt der Zähler für das neue Jahr wieder bei 1. Ein automatisch erzeugtes Aktenzeichen vergibt Prosuna auch dann nicht erneut, wenn der Vorgang, dem es zugewiesen war, inzwischen gelöscht wurde.

                Bei der manuellen Vergabe wartet der Vorgang auf die Mitarbeitendenaufgabe. Die zugewiesene Person gibt das Aktenzeichen ein und bestätigt mit „Aktenzeichen vergeben“. Danach wird der Vorgang über „Aktenzeichen zugewiesen“ fortgesetzt.

                # Welches Ergebnis steht danach bereit?

                Das Aktenzeichen wird den Aktenzeichen des Vorgangs hinzugefügt. Ist es dem Vorgang bereits zugewiesen, bleibt es nur einmal erhalten. Bereits zugewiesene Aktenzeichen bleiben bestehen.

                Das zugewiesene Aktenzeichen steht unter „Aktenzeichen“ in den Elementdaten bereit. Über eine Ausgangsdatenzuordnung können Sie es zusätzlich in die Vorgangsdaten übernehmen. Alle Aktenzeichen des Vorgangs stehen nachfolgenden Prozesselementen außerdem unter `$$.assignedFileNumbers` zur Verfügung.

                Bei einer eigenen UI-Definition werden die Werte ihrer Eingabeelemente mit Datenschlüssel in die Vorgangsdaten übernommen, auch das Aktenzeichen selbst.

                Die Zusammenfassung im Vorgangsverlauf nennt das Aktenzeichen und wer es zugewiesen hat. Eine hinterlegte Kurzbeschreibung wird ebenfalls angezeigt.

                # Wie sieht ein Beispiel aus?

                Jeder neue Antrag soll ein Aktenzeichen nach dem Muster „AZ-2026-0001“ erhalten. Wählen Sie „Automatisch vergeben“ und „Formatvorlage“ und geben Sie als Formatvorlage `AZ-%YYYY-%I(4)` an. Der erste Vorgang im Jahr 2026 erhält „AZ-2026-0001“, der nächste „AZ-2026-0002“.

                # Was ist zu beachten?

                Ein Aktenzeichen darf höchstens 96 Zeichen lang sein. Ein Vorgang kann mehrere Aktenzeichen haben. Modellieren Sie dafür mehrere Prozesselemente „Aktenzeichen vergeben“. Ein Aktenzeichen kann auch mehreren Vorgängen zugewiesen sein, wenn sie zu derselben Akte gehören. Ein zugewiesenes Aktenzeichen kann mit diesem Prozesselement nicht wieder entfernt werden.

                Die Zähler gelten für alle Prozesse. Verwenden Sie dieselbe Formatvorlage oder „Seriell fortlaufend“ in mehreren Prozessen, teilen sich diese Prozesse einen Zähler. Bei der Ermittlung des Zählerstands werden auch Aktenzeichen aus Testvorgängen sowie übernommene und manuell eingegebene Aktenzeichen berücksichtigt, die zur Formatvorlage passen beziehungsweise nur aus Ziffern bestehen.

                Ist der Wert für ein bestehendes Aktenzeichen leer oder zu lang, schlägt die Aufgabe fehl. Ist der Zähler einer Formatvorlage ausgeschöpft, schlägt die Aufgabe ebenfalls fehl. Vergrößern Sie dann die Stellenzahl von %I(n).

                Platzieren Sie das Eingabeelement für das Aktenzeichen in einer eigenen UI-Definition außerhalb einer Feldgruppe für mehrere Einträge.

                Ist „Aufgabe bei Fristüberschreitung beenden“ aktiviert, beendet Prosuna die offene Aufgabe nach Fristablauf und wählt „Fristüberschreitung: Vergabe des Aktenzeichens“. Der Vorgang erhält dann kein neues Aktenzeichen.
                """;
    }

    @Nonnull
    @Override
    public AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues()
                .putLiteral(FileNumberAssignmentActionNodeV1Config.MODE_FIELD_ID, MODE_AUTOMATIC)
                .putLiteral(FileNumberAssignmentActionNodeV1Config.GENERATION_FIELD_ID, GENERATION_TEMPLATE)
                .putLiteral(FileNumberAssignmentActionNodeV1Config.TASK_VIEW_FIELD_ID, TASK_VIEW_TEXT);
    }

    @Nonnull
    @Override
    public Class<FileNumberAssignmentActionNodeV1Config> getNodeConfigurationClass() {
        return FileNumberAssignmentActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(FileNumberAssignmentActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für „Aktenzeichen vergeben“ konnten nicht geladen werden.");
        }

        layout.findChild(FileNumberAssignmentActionNodeV1Config.MODE_FIELD_ID, SelectInputElement.class)
                .ifPresent(field -> field.setOptions(List.of(
                        SelectInputElementOption.of(MODE_EXISTING, "Bestehendes Aktenzeichen verwenden"),
                        SelectInputElementOption.of(MODE_AUTOMATIC, "Automatisch vergeben"),
                        SelectInputElementOption.of(MODE_MANUAL, "Manuell vergeben")
                )));
        layout.findChild(FileNumberAssignmentActionNodeV1Config.GENERATION_FIELD_ID, SelectInputElement.class)
                .ifPresent(field -> field.setOptions(List.of(
                        SelectInputElementOption.of(GENERATION_UUID, "UUID"),
                        SelectInputElementOption.of(GENERATION_SERIAL, "Seriell fortlaufend"),
                        SelectInputElementOption.of(GENERATION_TEMPLATE, "Formatvorlage")
                )));
        layout.findChild(FileNumberAssignmentActionNodeV1Config.TASK_VIEW_FIELD_ID, SelectInputElement.class)
                .ifPresent(field -> field.setOptions(List.of(
                        SelectInputElementOption.of(TASK_VIEW_TEXT, "Textfeld"),
                        SelectInputElementOption.of(TASK_VIEW_UI_DEFINITION, "Eigene UI-Definition")
                )));
        layout.findChild(FileNumberAssignmentActionNodeV1Config.UI_DEFINITION_FIELD_ID, UiDefinitionInputElement.class)
                .ifPresent(field -> {
                    field.setElementType(ElementType.GroupLayout);
                    field.setDisplayContext(ElementDisplayContext.StaffFacing);
                });
        layout.findChild(FileNumberAssignmentActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID, AssignmentContextInputElement.class)
                .ifPresent(field -> {
                    field.setAllowedTypes(List.of(
                            AssignmentContextInputElement.ALLOWED_TYPE_ORG_UNIT,
                            AssignmentContextInputElement.ALLOWED_TYPE_TEAM,
                            AssignmentContextInputElement.ALLOWED_TYPE_USER
                    ));
                    field.setProcessAccessConstraint(new DomainAndUserSelectProcessAccessConstraint()
                            .setProcessId(context.processDefinition().getId())
                            .setProcessVersion(context.processDefinitionVersion().getProcessVersion())
                            .setRequiredPermissions(List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)));
                });

        var automatic = selected(FileNumberAssignmentActionNodeV1Config.MODE_FIELD_ID, MODE_AUTOMATIC);
        var manual = selected(FileNumberAssignmentActionNodeV1Config.MODE_FIELD_ID, MODE_MANUAL);
        var customTaskView = NoCodeExpression.of(NoCodeAndOperator.OPERATOR_ID, manual,
                selected(FileNumberAssignmentActionNodeV1Config.TASK_VIEW_FIELD_ID, TASK_VIEW_UI_DEFINITION));
        showOnlyWhen(layout, FileNumberAssignmentActionNodeV1Config.EXISTING_FILE_NUMBER_FIELD_ID,
                selected(FileNumberAssignmentActionNodeV1Config.MODE_FIELD_ID, MODE_EXISTING));
        showOnlyWhen(layout, FileNumberAssignmentActionNodeV1Config.GENERATION_FIELD_ID, automatic);
        showOnlyWhen(layout, FileNumberAssignmentActionNodeV1Config.TEMPLATE_FIELD_ID, NoCodeExpression.of(
                NoCodeAndOperator.OPERATOR_ID, automatic,
                selected(FileNumberAssignmentActionNodeV1Config.GENERATION_FIELD_ID, GENERATION_TEMPLATE)));
        showOnlyWhen(layout, FileNumberAssignmentActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID, manual);
        showOnlyWhen(layout, FileNumberAssignmentActionNodeV1Config.TASK_VIEW_FIELD_ID, manual);
        showOnlyWhen(layout, FileNumberAssignmentActionNodeV1Config.UI_DEFINITION_FIELD_ID, customTaskView);
        showOnlyWhen(layout, FileNumberAssignmentActionNodeV1Config.FILE_NUMBER_DATA_KEY_FIELD_ID, customTaskView);
        return layout;
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(FileNumberAssignmentActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID);
        return configuration;
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<FileNumberAssignmentActionNodeV1Config> context) {
        var config = context.configuration();
        var mode = normalize(config.mode, MODE_AUTOMATIC, MODE_EXISTING, MODE_MANUAL);
        if (mode == null) {
            return Map.of(FileNumberAssignmentActionNodeV1Config.MODE_FIELD_ID, List.of(INVALID_MODE_MESSAGE));
        }
        if (MODE_AUTOMATIC.equals(mode)) {
            var generation = normalize(config.generation, GENERATION_TEMPLATE, GENERATION_UUID, GENERATION_SERIAL);
            if (generation == null) {
                return Map.of(FileNumberAssignmentActionNodeV1Config.GENERATION_FIELD_ID, List.of(INVALID_GENERATION_MESSAGE));
            }
            if (GENERATION_TEMPLATE.equals(generation) && config.template != null) {
                try {
                    IdentifierTemplate.parse(config.template, IdentifierTemplate.Target.FILE_NUMBER);
                } catch (ResponseException e) {
                    return Map.of(FileNumberAssignmentActionNodeV1Config.TEMPLATE_FIELD_ID, List.of(e.getMessage()));
                }
            }
        }
        if (MODE_MANUAL.equals(mode)) {
            var taskView = normalize(config.taskView, TASK_VIEW_TEXT, TASK_VIEW_UI_DEFINITION);
            if (taskView == null) {
                return Map.of(FileNumberAssignmentActionNodeV1Config.TASK_VIEW_FIELD_ID, List.of(INVALID_TASK_VIEW_MESSAGE));
            }
            var dataKey = config.fileNumberDataKey;
            if (TASK_VIEW_UI_DEFINITION.equals(taskView) && config.uiDefinition != null && dataKey != null
                    && ProcessDataValueUtils.isValidDestinationKey(dataKey, false, true)) {
                var hasWildcard = dataKey.contains("*");
                if (hasWildcard || findFileNumberInput(config.uiDefinition, dataKey).isEmpty()) {
                    var inRepeatingGroup = hasWildcard || config.uiDefinition.findChild(element ->
                            element instanceof BaseInputElement<?> input && dataKey.equals(input.getDestinationKey())).isPresent();
                    var message = inRepeatingGroup
                            ? "Das Eingabeelement für das Aktenzeichen darf nicht in einer Feldgruppe für mehrere Einträge liegen."
                            : "Die UI-Definition der Aufgabe enthält kein Eingabeelement mit dem Datenschlüssel " + StringUtils.quote(dataKey) + ".";
                    return Map.of(FileNumberAssignmentActionNodeV1Config.FILE_NUMBER_DATA_KEY_FIELD_ID, List.of(message));
                }
            }
        }
        return null;
    }

    @Nonnull
    @Override
    public List<ProcessNodeDeadlineDefinition> getDeadlines(@Nonnull FileNumberAssignmentActionNodeV1Config configuration) {
        return isManual(configuration) ? List.of(PROCESSING_DEADLINE) : List.of();
    }

    @Nonnull
    @Override
    public Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull FileNumberAssignmentActionNodeV1Config configuration) {
        return isManual(configuration) ? Optional.ofNullable(configuration.assignmentContext) : Optional.empty();
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull FileNumberAssignmentActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(PORT_OUTPUT, "Aktenzeichen zugewiesen",
                "Der Vorgang wird hier fortgesetzt, nachdem ihm das Aktenzeichen zugewiesen wurde."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(new ProcessNodeOutput(OUTPUT_FILE_NUMBER, "Aktenzeichen",
                "Das Aktenzeichen, das dem Vorgang durch dieses Prozesselement zugewiesen wurde.", "string"));
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull FileNumberAssignmentActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        var uiDefinition = customTaskView(configuration);
        return uiDefinition == null
                ? previousMetadata
                : ProcessNodeDefinitionMetadata.reuse(previousMetadata).withLayout(uiDefinition, processNodeEntity, FileNumberAssignmentActionNodeV1Config.UI_DEFINITION_FIELD_ID);
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<FileNumberAssignmentActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var config = context.getConfigurationOfExecutingNode();
        var processData = context.getCurrentProcessExecutionData().getProcessData();
        var mode = normalize(config.mode, MODE_AUTOMATIC, MODE_EXISTING, MODE_MANUAL);
        if (mode == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(INVALID_MODE_MESSAGE);
        }

        return switch (mode) {
            case MODE_EXISTING -> completed(requireExistingFileNumber(config.existingFileNumber), processData, null);
            case MODE_AUTOMATIC -> completed(generateFileNumber(config), processData, null);
            default -> {
                // Fail before assigning a task that could never be completed.
                var taskView = normalize(config.taskView, TASK_VIEW_TEXT, TASK_VIEW_UI_DEFINITION);
                if (taskView == null) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(INVALID_TASK_VIEW_MESSAGE);
                }
                if (TASK_VIEW_UI_DEFINITION.equals(taskView)
                        && (config.uiDefinition == null || config.fileNumberDataKey == null)) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(INCOMPLETE_UI_DEFINITION_MESSAGE);
                }
                yield ProcessNodeExecutionResultTaskAssigned
                        .of(assigneeResolverService
                                .resolveAssignee(
                                        context.getThisNode().getProcessId(),
                                        context.getThisNode().getProcessVersion(),
                                        context.getThisProcessInstance().getId(),
                                        context.getThisNode().getId(),
                                        context.getThisTask().getId(),
                                        context.getThisTask().getPreviousProcessInstanceTaskId(),
                                        context.getThisProcessInstance().getAssignedUserId(),
                                        config.assignmentContext,
                                        List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)
                                )
                                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidAssignment(
                                        "Für die Vergabe des Aktenzeichens konnte im festgelegten Personenkreis keine geeignete Person ermittelt werden. Prüfen Sie den Personenkreis und die erforderlichen Berechtigungen."
                                )))
                        .setNewDeadlineKey(PROCESSING_DEADLINE.key())
                        .setProcessData(processData)
                        .setNodeData(Map.of())
                        .setRuntimeData(Map.of());
            }
        };
    }

    @Nonnull
    @Override
    public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<FileNumberAssignmentActionNodeV1Config> context) throws ResponseException {
        var layout = new GroupLayoutElement();
        layout.setId(TASK_VIEW_ID);
        var events = List.of(new TaskViewEvent("Aktenzeichen vergeben", EVENT_ASSIGN));

        var uiDefinition = customTaskView(context.getConfigurationOfExecutingNode());
        if (uiDefinition != null) {
            layout.setChildren(List.of(copyOf(uiDefinition)));
            return ProcessNodeStaffView.ofPrefilled(context, layout, events, prefilledValues(uiDefinition, context));
        }

        var fileNumberField = new TextInputElement();
        fileNumberField.setId(TASK_FILE_NUMBER_FIELD_ID);
        fileNumberField.setLabel("Aktenzeichen");
        fileNumberField.setHint("Geben Sie das Aktenzeichen ein, das dem Vorgang zugewiesen werden soll.");
        fileNumberField.setRequired(true);
        fileNumberField.setMaxCharacters(MAX_FILE_NUMBER_LENGTH);
        layout.setChildren(List.of(fileNumberField));
        return ProcessNodeStaffView.of(context, layout, events, new AuthoredElementValues());
    }

    @Nonnull
    private AuthoredElementValues prefilledValues(@Nonnull GroupLayoutElement uiDefinition,
                                                  @Nonnull ProcessNodeExecutionContextUIStaff<FileNumberAssignmentActionNodeV1Config> context) {
        return authoredInputValueService.toPrefilledValues(uiDefinition,
                elementDataTransformService.buildEffectiveValues(uiDefinition, context.getThisTask().getProcessData()));
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<FileNumberAssignmentActionNodeV1Config> context,
                                                                         @Nonnull AuthoredElementValues update,
                                                                         @Nonnull String event) throws ResponseException {
        if (!EVENT_ASSIGN.equals(event)) {
            throw unavailableStaffTaskEvent(event, update);
        }

        var config = context.getConfigurationOfExecutingNode();
        var uiDefinition = customTaskView(config);
        if (uiDefinition == null) {
            var fileNumber = requireEnteredFileNumber(update.getLiteral(TASK_FILE_NUMBER_FIELD_ID));
            return Optional.of(completed(fileNumber, context.getThisTask().getProcessData(), context.getCallingUser().getId()));
        }

        // Derive like the task view controller did, so visibility conditions on process data agree with its validation.
        var prefilledValues = prefilledValues(uiDefinition, context);
        var derived = elementDerivationService.derive(new ElementDerivationRequest(uiDefinition, update,
                new ElementDerivationOptions().setPrefilledValues(prefilledValues), context.getCurrentProcessExecutionData()));
        var processData = elementDataTransformService.buildUpdatedProcessData(List.of(uiDefinition), derived,
                context.getThisTask().getProcessData(), prefilledValues);
        // Read the derived field value: a hidden field must not fall back to a file number stored in the process data.
        var fileNumber = requireEnteredFileNumber(findFileNumberInput(uiDefinition, config.fileNumberDataKey)
                .map(input -> derived.getEffectiveValues().get(input.getId()))
                .orElse(null));
        return Optional.of(completed(fileNumber, processData, context.getCallingUser().getId()));
    }

    @Nullable
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<FileNumberAssignmentActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        return "Dem Vorgang wurde das Aktenzeichen " + StringUtils.quote(summary.value(OUTPUT_FILE_NUMBER))
                + " durch " + summary.actor() + " zugewiesen."
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    private static ProcessNodeExecutionResult completed(@Nonnull String fileNumber,
                                                        @Nonnull Map<String, Object> processData,
                                                        @Nullable String processedByUserId) {
        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_FILE_NUMBER, fileNumber);
        if (processedByUserId != null) {
            nodeData.put(PROCESSED_BY_USER_ID, processedByUserId);
        }
        return new ProcessNodeExecutionResultTaskCompleted(PORT_OUTPUT)
                .setAssignedFileNumber(fileNumber)
                .setProcessData(processData)
                .setNodeData(nodeData)
                .setRuntimeData(Map.of());
    }

    @Nonnull
    private static String requireExistingFileNumber(@Nullable String rawFileNumber) throws ProcessNodeExecutionException {
        var fileNumber = StringUtils.toNullableTrimmedString(rawFileNumber);
        if (fileNumber == null) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Für „Aktenzeichen“ wurde kein Wert ermittelt. Prüfen Sie die Angabe und die zugehörigen Vorgangsdaten.");
        }
        if (fileNumber.length() > MAX_FILE_NUMBER_LENGTH) {
            throw new ProcessNodeExecutionExceptionInvalidDataType(
                    "Das Aktenzeichen %s ist länger als %d Zeichen.", StringUtils.quote(fileNumber), MAX_FILE_NUMBER_LENGTH);
        }
        return fileNumber;
    }

    @Nonnull
    private static String requireEnteredFileNumber(@Nullable Object value) throws ResponseException {
        // Lists or objects would be stored as their string form; only plain text and numbers are file numbers.
        if (value != null && !(value instanceof String) && !(value instanceof Number)) {
            throw ResponseException.badRequest("Das Aktenzeichen muss als Text eingegeben werden.");
        }
        var fileNumber = StringUtils.toNullableTrimmedString(value);
        if (fileNumber == null) {
            throw ResponseException.badRequest("Geben Sie das Aktenzeichen ein.");
        }
        if (fileNumber.length() > MAX_FILE_NUMBER_LENGTH) {
            throw ResponseException.badRequest("Das Aktenzeichen darf höchstens %d Zeichen lang sein.", MAX_FILE_NUMBER_LENGTH);
        }
        return fileNumber;
    }

    @Nonnull
    private String generateFileNumber(@Nonnull FileNumberAssignmentActionNodeV1Config config) throws ProcessNodeExecutionException {
        var generation = normalize(config.generation, GENERATION_TEMPLATE, GENERATION_UUID, GENERATION_SERIAL);
        if (generation == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(INVALID_GENERATION_MESSAGE);
        }
        if (GENERATION_TEMPLATE.equals(generation) && config.template == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie unter „Formatvorlage“ an, wie das Aktenzeichen gebildet wird.");
        }
        try {
            return switch (generation) {
                case GENERATION_UUID -> UUID.randomUUID().toString();
                case GENERATION_SERIAL -> fileNumberGeneratorService.generateSerialFileNumber();
                default -> fileNumberGeneratorService.generateFileNumber(config.template);
            };
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, e.getMessage());
        }
    }

    /** Returns the author's task view, or {@code null} when staff enter the file number in the plain text field. */
    @Nullable
    private static GroupLayoutElement customTaskView(@Nonnull FileNumberAssignmentActionNodeV1Config config) {
        return isManual(config) && TASK_VIEW_UI_DEFINITION.equals(config.taskView) ? config.uiDefinition : null;
    }

    private static boolean isManual(@Nonnull FileNumberAssignmentActionNodeV1Config config) {
        return MODE_MANUAL.equals(config.mode);
    }

    /** Returns the value, the default for {@code null}, or {@code null} for an unknown value. */
    @Nullable
    private static String normalize(@Nullable String value, @Nonnull String defaultValue, @Nonnull String... otherValues) {
        if (value == null || value.equals(defaultValue)) {
            return defaultValue;
        }
        return List.of(otherValues).contains(value) ? value : null;
    }

    /** Finds the input that takes the file number, ignoring inputs in repeating groups. */
    @Nonnull
    private static Optional<BaseInputElement<?>> findFileNumberInput(@Nonnull GroupLayoutElement uiDefinition, @Nullable String dataKey) {
        var found = new AtomicReference<BaseInputElement<?>>();
        ElementStreamUtils.applyActionWithParents(uiDefinition, (parents, element) -> {
            if (found.get() == null && element instanceof BaseInputElement<?> input && input.getDestinationKey() != null
                    && input.getDestinationKey().equals(dataKey)
                    && parents.stream().noneMatch(ReplicatingContainerLayoutElement.class::isInstance)) {
                found.set(input);
            }
        });
        return Optional.ofNullable(found.get());
    }

    @Nonnull
    private static GroupLayoutElement copyOf(@Nonnull GroupLayoutElement uiDefinition) {
        // The staff view must not share element instances with the stored configuration.
        return (GroupLayoutElement) JsonMapperFactory.getInstance().convertValue(uiDefinition, BaseElement.class);
    }

    @Nonnull
    private static NoCodeExpression selected(@Nonnull String fieldId, @Nonnull String value) {
        return NoCodeExpression.of(NoCodeEqualsOperator.OPERATOR_ID, new NoCodeReference(fieldId), new NoCodeStaticValue(value));
    }

    private static void showOnlyWhen(@Nonnull ConfigLayoutElement layout, @Nonnull String fieldId, @Nonnull NoCodeExpression condition) {
        layout.findChild(fieldId).ifPresent(field -> field.setVisibility(ElementVisibilityFunctions.of(condition).recalculateReferencedIds()));
    }
}
