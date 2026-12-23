package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.ai.AiPlugin;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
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

/** Produce a text draft for review or reuse by later tasks. */
@Component
public class AiCompletionActionNodeV1 implements ProcessNodeDefinition<AiCompletionActionNodeV1Config> {
    public static final String NODE_KEY = "ai_completion";
    private static final String SUCCESS_PORT = "success";
    static final String OUTPUT_COMPLETION = "completion";

    private final AiChatService chat;

    public AiCompletionActionNodeV1(AiChatService chat) {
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
        return "Text mit KI erstellen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Erstellt einen Text, etwa eine Zusammenfassung, eine Übersetzung oder einen Antwortentwurf.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Die KI erstellt oder überarbeitet einen Text nach Ihren Vorgaben. Sie kann zum Beispiel ein Anliegen zusammenfassen, eine Nachricht übersetzen oder eine Antwort entwerfen. Den Entwurf können Sie vor dem Versand in einem eigenen Prozessschritt prüfen.

                # Was richten Sie ein?

                Für die Texterstellung benötigen Sie ein Chatmodell. Wenn Sie Fotos oder Dokumentseiten als Bilder übermitteln, muss das Modell auch Bildeingaben unterstützen.

                %s

                # Was passiert bei der Ausführung?

                Prosuna sendet die Aufgabe mit den gewählten Daten und Anlagen an den KI-Dienst. Bei einer vollständigen Textantwort läuft der Vorgang über **„Text erstellt“** weiter. Bei einer leeren, abgebrochenen oder gefilterten Antwort schlägt die Aufgabe fehl.

                # Welches Ergebnis steht danach bereit?

                Im Vorgangsverlauf sehen Sie einen Auszug. Den vollständigen Text können Sie in weiteren Prozessschritten über die Elementdaten (`completion`) verwenden. Um ihn in die Vorgangsdaten zu übernehmen, geben Sie unter **„Ausgangsdaten“** für **„Erstellter Text“** einen Zielpfad an.

                %s

                # Wie sieht ein Beispiel aus?

                In einem Formular schildert eine Person ihr Anliegen. Sie möchten die Nachricht für die interne Bearbeitung zusammenfassen.

                1. Geben Sie unter **„Aufgabe“** den Text „Fassen Sie das Anliegen in drei Sätzen zusammen. Nennen Sie den Anlass und die gewünschte Lösung.“ ein.
                2. Wählen Sie unter **„Kontextdaten“** die Option **„Ausgewählte Daten“**. Geben Sie als **„Bezeichnung“** „Anliegen“ ein und wählen Sie als **„Wert“** die Variable `$.anliegen`.

                Hat das Prozesselement den Datenschlüssel `entwurf`, steht die Zusammenfassung unter `_.entwurf.completion` bereit.

                # Was ist zu beachten?

                Prüfen Sie den Text vor der Weitergabe. Die KI kann wichtige Angaben auslassen oder unbelegte Aussagen hinzufügen.

                %s

                %s
                """.formatted(AiRequestLayout.REQUEST_HELP, AiRequestLayout.REQUEST_DATA_HELP,
                AiRequestLayout.ATTACHMENT_HELP, AiRequestLayout.LIMITS_HELP);
    }

    @Nonnull
    @Override
    public Class<AiCompletionActionNodeV1Config> getNodeConfigurationClass() {
        return AiCompletionActionNodeV1Config.class;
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
    public List<ProcessNodePort> getPorts(@Nonnull AiCompletionActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(SUCCESS_PORT, "Text erstellt",
                "Der vollständige Text steht für die nächsten Prozessschritte bereit."));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return AiChatResponse.outputs(new ProcessNodeOutput(OUTPUT_COMPLETION, "Erstellter Text", "Die Textantwort des KI-Dienstes.", "string"));
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<AiCompletionActionNodeV1Config> context) {
        var errors = chat.validate(context, context.configuration().request);
        return errors.isEmpty() ? null : errors;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<AiCompletionActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var config = context.getConfigurationOfExecutingNode();
        var reply = chat.request(context, config.request, null);
        var data = reply.nodeData();
        data.put(OUTPUT_COMPLETION, reply.response().content());
        return ProcessNodeExecutionResultTaskCompleted.of(SUCCESS_PORT)
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData())
                .setNodeData(data);
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<AiCompletionActionNodeV1Config> context) {
        return AiChatResponse.summary(context, "Der KI-Text", OUTPUT_COMPLETION);
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(AiRequestConfig.API_KEY_SECRET_FIELD_ID);
        return configuration;
    }
}
