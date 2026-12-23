package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.ai.AiPlugin;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.InputVariableSuggestion;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Constrain generated data to the authored fields without granting the model control of process data paths. */
@Component
public class AiProcessDataTransformationActionNodeV1 implements ProcessNodeDefinition<AiProcessDataTransformationActionNodeV1Config> {
    public static final String NODE_KEY = "ai_process_data_transformation";
    private static final String SUCCESS_PORT = "success";
    private static final String OUTPUT_RESULT = "result";
    private static final String OUTPUT_TOP_LEVEL_KEYS = "topLevelKeys";

    private final AiChatService chat;

    public AiProcessDataTransformationActionNodeV1(AiChatService chat) {
        this.chat = chat;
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
        return AiPlugin.PLUGIN_KEY;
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

    @Override
    public boolean runsOutsideTransaction() {
        return true;
    }

    @Nonnull
    @Override
    public String getName() {
        return "Strukturierte Daten mit KI erzeugen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Ermittelt einzelne Angaben aus Daten und Anlagen und stellt sie in vorgegebenen Ergebnisfeldern bereit.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Lassen Sie die KI einzelne Angaben ermitteln und in vorgegebene Ergebnisfelder eintragen. So können Sie zum Beispiel die Rechnungsnummer als Text übernehmen und den Rechnungsbetrag als Zahl mit einer Wertgrenze vergleichen.

                # Was richten Sie ein?

                Wählen Sie ein Chatmodell, das strukturierte Ausgaben nach einem JSON-Schema (`json_schema`) unterstützt. Wenn Sie Fotos oder Dokumentseiten als Bilder übermitteln, muss das Modell auch Bildeingaben unterstützen.

                %s

                Legen Sie unter **„Ergebnisfelder“** fest, welche Angaben Sie benötigen.

                - Vergeben Sie für jedes Feld einen eindeutigen **„Datenschlüssel“**. Punkte gruppieren Angaben wie `rechnung.nummer` und `rechnung.betrag`. Verwenden Sie `rechnung` dann nur als Gruppe.
                - Wählen Sie als **„Datentyp“** Text, Zahl, Ja/Nein, Datum oder Auswahl. Bei einer Auswahl tragen Sie unter **„Zulässige Werte“** jede Option einzeln ein.
                - Präzisieren Sie die gesuchte Angabe bei Bedarf unter **„Beschreibung“**, etwa um Brutto- und Nettobetrag zu unterscheiden.

                # Was passiert bei der Ausführung?

                Der KI-Dienst erhält die Aufgabe, die gewählten Daten und Anlagen sowie die Ergebnisfelder mit ihren Beschreibungen und Datentypen. Prosuna prüft die Antwort. Fehlen Felder, kommen unerwartete hinzu oder stimmt ein Datentyp nicht, schlägt die Aufgabe fehl.

                **Ein Feld darf leer sein.** Für unbekannte Angaben ist der Wert `null` zulässig. Selbst wenn alle Felder leer sind, läuft der Vorgang über **„Angaben ermittelt“** weiter.

                # Welches Ergebnis steht danach bereit?

                Im Vorgangsverlauf sehen Sie, wie viele Felder ausgefüllt sind. Jedes Ergebnisfeld steht in den Elementdaten unter `result` als Variable bereit. Um das gesamte Ergebnis in die Vorgangsdaten zu übernehmen, geben Sie unter **„Ausgangsdaten“** für **„Ermittelte Angaben“** einen Zielpfad an.

                %s

                # Wie sieht ein Beispiel aus?

                Sie möchten eine eingescannte Rechnung über 119,00 Euro vom 12. Mai 2026 auswerten.

                1. Wählen Sie den Anlagensatz und **„Text und Bilder“**. Geben Sie unter **„Aufgabe“** den Text „Lesen Sie Betrag und Datum ausschließlich aus der Rechnung ab. Lassen Sie unleserliche Angaben leer.“ ein.
                2. Legen Sie `rechnung.betrag` als Zahl mit der Beschreibung „Gesamtbetrag in Euro einschließlich Umsatzsteuer“ und `rechnung.datum` als Datum an.

                Hat das Prozesselement den Datenschlüssel `auswertung`, können Sie das Ergebnis so prüfen.

                - Unter `_.auswertung.result.rechnung.betrag` sollte die Zahl `119` stehen.
                - Unter `_.auswertung.result.rechnung.datum` sollte das Datum `2026-05-12` stehen (JJJJ-MM-TT).

                # Was ist zu beachten?

                Prüfen Sie vor der Weiterverarbeitung, ob die benötigten Werte vorliegen und fachlich stimmen. Bei allgemeinen Wissensfragen kann die KI ihr Modellwissen nutzen. Für belegbare Angaben beschränken Sie die **„Aufgabe“** ausdrücklich auf die übermittelten Quellen.

                %s

                %s
                """.formatted(AiRequestLayout.REQUEST_HELP, AiRequestLayout.REQUEST_DATA_HELP,
                AiRequestLayout.ATTACHMENT_HELP, AiRequestLayout.LIMITS_HELP);
    }

    @Nonnull
    @Override
    public Class<AiProcessDataTransformationActionNodeV1Config> getNodeConfigurationClass() {
        return AiProcessDataTransformationActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        return chat.configurationLayout(getNodeConfigurationClass(), context);
    }

    @Nonnull
    @Override
    public AuthoredElementValues getInitialConfiguration() {
        return AiRequestLayout.defaults();
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull AiProcessDataTransformationActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(SUCCESS_PORT, "Angaben ermittelt",
                "Die Antwort entspricht den festgelegten Ergebnisfeldern. Einzelne oder alle Werte können leer sein."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return AiChatResponse.outputs(
                new ProcessNodeOutput(OUTPUT_RESULT, "Ermittelte Angaben", "Die festgelegten Felder und Gruppen. Für unbekannte Angaben steht im jeweiligen Feld der Wert null.", "Record<string, unknown>"),
                new ProcessNodeOutput(OUTPUT_TOP_LEVEL_KEYS, "Datenschlüssel", "Die Datenschlüssel der obersten Ebene. Für rechnung.betrag und rechnung.datum enthält die Liste nur den Gruppennamen rechnung.", "Array<string>"));
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity node,
                                                     @Nonnull AiProcessDataTransformationActionNodeV1Config config,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (config.fields == null || config.fields.isEmpty()) return previousMetadata;
        var metadata = ProcessNodeDefinitionMetadata.reuse(previousMetadata);
        for (var field : config.fields) {
            if (field == null || !AiResultSchema.validKey(field.key)) continue;
            metadata.addInputVariable(new InputVariableSuggestion(InputVariableSource.ElementData,
                    OUTPUT_RESULT + "." + field.key, node.getDataKey(), field.key, field.description, node,
                    false, AiResultSchema.variableType(field.type)));
        }
        return metadata;
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<AiProcessDataTransformationActionNodeV1Config> context) {
        var errors = chat.validate(context, context.configuration().request);
        try {
            AiResultSchema.from(context.configuration().fields);
        } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
            errors.put(AiProcessDataTransformationActionNodeV1Config.FIELDS_FIELD_ID, List.of(e.getMessage()));
        }
        return errors.isEmpty() ? null : errors;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AiProcessDataTransformationActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var config = context.getConfigurationOfExecutingNode();
        var schema = AiResultSchema.from(config.fields);
        var reply = chat.request(context, config.request, schema);
        var data = reply.nodeData();
        var result = schema.parse(JsonMapperFactory.getInstance(), reply.response().content());
        data.put(OUTPUT_RESULT, result);
        data.put(OUTPUT_TOP_LEVEL_KEYS, List.copyOf(result.keySet()));
        return ProcessNodeExecutionResultTaskCompleted.of(SUCCESS_PORT)
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData())
                .setNodeData(data);
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<AiProcessDataTransformationActionNodeV1Config> context) {
        return AiChatResponse.summary(context, "Das strukturierte KI-Ergebnis", OUTPUT_RESULT);
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(AiRequestConfig.API_KEY_SECRET_FIELD_ID);
        return configuration;
    }
}
