package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionTestingLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.user;

/** Staff confirm the start before the first task exists. Restarts reuse that submission and its original actor. */
@Component
public class ManualTriggerNodeV1 implements ProcessNodeDefinition<ManualTriggerConfigV1> {
    public static final String NODE_KEY = "manual_trigger";
    private static final String PORT_OUTPUT = "output";
    static final String DATA = "data";
    static final String UNMAPPED = "unmapped";
    static final String STARTED_BY = "startedByUserId";
    static final String STARTED_BY_NAME = "startedByName";
    private static final String STARTED = "started";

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
        return ProcessNodeType.Trigger;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Manueller Start";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Ermöglicht Mitarbeiter:innen, einen Vorgang in der Vorgangsliste zu starten und dabei erste Angaben zu erfassen.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Mitarbeiter:innen können einen Vorgang direkt in der Bearbeitungsoberfläche starten, etwa nach einem Anruf oder einem Posteingang.

                # Was richten Sie ein?

                Geben Sie dem Auslöser einen Namen, der den Anlass für den Start beschreibt. Sie können ein passendes Symbol wählen, etwa einen Telefonhörer für Anrufe. Prosuna zeigt den Prozessnamen und die Versionsnummer in der Auswahl und im Startdialog automatisch an. Unter **„Angaben zum Start“** können Sie eine UI-Definition für die ersten Angaben einrichten.

                # Was passiert bei der Ausführung?

                Mitarbeiter:innen wählen in der Vorgangsliste **„Vorgang starten“** und dann den Auslöser. Sie erfassen die vorgesehenen Angaben und bestätigen den Start. Ohne UI-Definition genügt die Bestätigung. Der Vorgang wird über den Ausgang **„Vorgang gestartet“** fortgesetzt.

                # Welches Ergebnis steht danach bereit?

                Die Elementdaten enthalten die erfassten Werte, die Kennung und den Namen der startenden Person sowie den Zeitpunkt. Werte aus Feldern mit Datenschlüssel stehen zusätzlich in den Vorgangsdaten bereit. Der Vorgangsverlauf zeigt, wer den Vorgang wann gestartet hat.

                # Wie sieht ein Beispiel aus?

                Eine Mitarbeiterin wählt „Telefonische Beschwerde erfassen“ und gibt den Anlass und eine Rückrufnummer an. Die nächste Aufgabe zeigt diese Angaben für die Bearbeitung an.

                # Was ist zu beachten?

                Für den Start über die Vorgangsliste muss die Prozessversion veröffentlicht sein. Mitarbeiter:innen benötigen dafür die Berechtigung „Vorgang starten“. Wer den Vorgang startet, wird dadurch nicht automatisch zuständig. Zum Öffnen des Vorgangs ist die Berechtigung „Vorgang anzeigen“ erforderlich.
                """;
    }

    @Nonnull
    @Override
    public Class<ManualTriggerConfigV1> getNodeConfigurationClass() {
        return ManualTriggerConfigV1.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(ManualTriggerConfigV1.class);
            layout.findChild(ManualTriggerConfigV1.UI_DEFINITION_FIELD_ID, UiDefinitionInputElement.class)
                    .ifPresent(input -> {
                        input.setElementType(ElementType.GroupLayout);
                        input.setDisplayContext(ElementDisplayContext.StaffFacing);
                    });
            return layout;
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerErrorWithDetails(e, "Die Einstellungen für den manuellen Start konnten nicht geladen werden.", null);
        }
    }

    @Nonnull
    @Override
    public GroupLayoutElement getTestingLayout(@Nonnull ProcessNodeDefinitionTestingLayoutContext<ManualTriggerConfigV1> context) {
        var layout = new GroupLayoutElement();
        layout.setId("manual_start_test");
        var instructions = new RichTextContentElement();
        instructions.setId("instructions");
        instructions.setContent("Starten Sie einen Testvorgang mit der gespeicherten Konfiguration. Prüfen Sie anschließend im Verlauf, welche Angaben übernommen wurden.");
        layout.addChild(instructions);
        return layout;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull ManualTriggerConfigV1 configuration) {
        return List.of(new ProcessNodePort(PORT_OUTPUT, "Vorgang gestartet", "Die startende Person hat den Start bestätigt. Der Vorgang wird hier fortgesetzt."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(DATA, "Angaben mit Datenschlüssel", "Die beim Start in die Vorgangsdaten übernommenen Werte.", "Record<string, unknown>"),
                new ProcessNodeOutput(UNMAPPED, "Werte nach Element-ID", "Die beim Start berücksichtigten Werte aller Eingabefelder, auch ohne Datenschlüssel.", "Record<string, unknown>"),
                new ProcessNodeOutput(STARTED_BY, "Gestartet von", "Die Kontokennung der Person, die den Vorgang gestartet hat.", "string"),
                new ProcessNodeOutput(STARTED_BY_NAME, "Name der startenden Person", "Der zum Zeitpunkt des Starts hinterlegte Name, sofern vorhanden.", "string | null"),
                new ProcessNodeOutput(STARTED, "Gestartet am", "Der Zeitpunkt des manuellen Starts im ISO-Format.", "string")
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity node, @Nonnull ManualTriggerConfigV1 configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        return ProcessNodeDefinitionMetadata.reuse(previousMetadata).withLayout(configuration.uiDefinition, node, ManualTriggerConfigV1.UI_DEFINITION_FIELD_ID);
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<ManualTriggerConfigV1> context)
            throws ProcessNodeExecutionExceptionInvalidDataType {
        var instance = context.getThisProcessInstance();
        var payload = instance.getInitialPayload();
        if (!(payload.get(DATA) instanceof Map<?, ?> data) || !(payload.get(UNMAPPED) instanceof Map<?, ?> values)
                || !(payload.get(STARTED_BY) instanceof String userId) || userId.isBlank()
                || (payload.get(STARTED_BY_NAME) != null && !(payload.get(STARTED_BY_NAME) instanceof String))) {
            throw new ProcessNodeExecutionExceptionInvalidDataType("Die gespeicherten Angaben zum manuellen Start sind ungültig. Prüfen Sie die Eingangsdaten des Vorgangs.");
        }

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(DATA, data);
        nodeData.put(UNMAPPED, values);
        nodeData.put(STARTED_BY, userId);
        nodeData.put(STARTED_BY_NAME, payload.get(STARTED_BY_NAME));
        nodeData.put(STARTED, instance.getStarted().toString());
        return ProcessNodeExecutionResultTaskCompleted.of(PORT_OUTPUT)
                .setProcessData(JsonMapperFactory.Utils.convertToMapPreservingNulls(data))
                .setNodeData(nodeData);
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<ManualTriggerConfigV1> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        return user(summary.data(STARTED_BY), summary.data(STARTED_BY_NAME)) + " hat den Vorgang"
                + summary.at(summary.data(STARTED)) + " manuell gestartet."
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }
}
