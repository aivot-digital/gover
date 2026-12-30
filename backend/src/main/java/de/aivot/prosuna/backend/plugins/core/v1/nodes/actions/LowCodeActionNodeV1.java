package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.services.ProcessDataService;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;

/**
 * Runs in the transaction of the process instance although scripts can wait for HTTP responses: a script replaces all
 * process data and may change attachment sets and data objects or send POST requests. None of this is allowed with
 * {@link ProcessNodeDefinition#runsOutsideTransaction}, so scripts of published processes would fail.
 */
@Component
public class LowCodeActionNodeV1 implements ProcessNodeDefinition<LowCodeActionNodeV1.LowCodeActionNodeConfig> {
    public static final String NODE_KEY = "js";

    private static final String PORT_NAME = "output";

    private static final String OUTPUT_STDOUT = "stdout";
    private static final String OUTPUT_STDERR = "stderr";

    private static final String CODE_FIELD_KEY = "js_code";
    private static final String DEFAULT_CODE = """
            // Bestehende Vorgangsdaten übernehmen und ergänzen oder überschreiben.
            ({
                ...$,
            });
            """;
    private final JavascriptEngineFactoryService javascriptEngineFactoryService;

    public LowCodeActionNodeV1(JavascriptEngineFactoryService javascriptEngineFactoryService) {
        this.javascriptEngineFactoryService = javascriptEngineFactoryService;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<LowCodeActionNodeV1.LowCodeActionNodeConfig> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        return "Die Low-Code-Verarbeitung wurde abgeschlossen."
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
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
        return "Low-Code ausführen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Verarbeitet die Vorgangsdaten mit einem eigenen Low-Code-Skript in JavaScript.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Verwenden Sie dieses Prozesselement, um Vorgangsdaten automatisch mit einem eigenen Low-Code-Skript in JavaScript zu verarbeiten. Es eignet sich für besondere Regeln oder Verarbeitungsschritte, die sich mit den vorhandenen Prozesselementen und No-Code-Ausdrücken nicht ausreichend abbilden lassen. Für die Einrichtung benötigen Sie JavaScript-Kenntnisse.

                # Was richten Sie ein?

                Hinterlegen Sie Ihr Skript im Feld „Low-Code-Skript (JavaScript)“. Es kann Daten aus drei Ebenen lesen:

                - `$` ist der Zugriff auf die Vorgangsdatenebene, zum Beispiel `$.person.name`.
                - `$$` ist der Zugriff auf die geschützte Vorgangsdatenebene, zum Beispiel `$$.caseNumber` für die Vorgangskennung.
                - `_` ist der Zugriff auf die Elementdatenebene, zum Beispiel `_.pruefung.ergebnis` für das Ergebnis eines vorherigen Elements mit dem Datenschlüssel `pruefung`.

                Wenn Sie einen neuen Vorgangsdatenstand übernehmen möchten, verwenden Sie ein Objekt als Ergebnis des letzten Ausdrucks. Der vorbelegte Code verwendet `...$`, um die bisherigen Vorgangsdaten in dieses Objekt zu übernehmen. Ergänzen oder überschreiben Sie darin die gewünschten Werte.

                # Was passiert bei der Ausführung?

                Prosuna führt das Skript automatisch auf dem Server aus. Das Ergebnisobjekt ersetzt die bisherigen Vorgangsdaten vollständig. Alle Werte, die weitere Schritte benötigen, müssen deshalb darin enthalten sein. Nicht enthaltene Felder werden aus den Vorgangsdaten entfernt.

                Ergibt der letzte Ausdruck `null` oder `undefined`, bleiben die bisherigen Vorgangsdaten bestehen. Änderungen nur an der JavaScript-Variablen `$` reichen für die Übernahme nicht aus; maßgeblich ist das Ergebnis des letzten Ausdrucks.

                Übernommen wird nur ein gewöhnliches Objekt, wie es zum Beispiel `({ ...$ })` oder `JSON.parse(…)` ergibt. Bei jedem anderen Ergebnis, etwa einer Zahl, einem Text, einer Liste, einem Datum oder dem Ergebnis einer `async`-Funktion, schlägt die Aufgabe fehl und die Vorgangsdaten bleiben unverändert. Das gilt auch für eine Zuweisung als letzte Anweisung: `$.person.name = "Erika"` ergibt den Text `Erika`.

                Nach erfolgreicher Verarbeitung wird der Vorgang über den Ausgang „Low-Code-Verarbeitung abgeschlossen“ fortgesetzt. Tritt ein Fehler bei der Verarbeitung auf, schlägt die Aufgabe fehl.

                # Welches Ergebnis steht danach bereit?

                Nachfolgende Schritte arbeiten mit dem übernommenen Vorgangsdatenstand. Im Vorgangsverlauf steht, dass die Low-Code-Verarbeitung abgeschlossen wurde, ergänzt um die Kurzbeschreibung des Elements. Hinterlegen Sie dort eine verständliche Erklärung der fachlichen Verarbeitung. Die Änderungen an den Vorgangsdaten können Sie mit dem vorherigen Datenstand vergleichen.

                Bei erfolgreicher Verarbeitung werden außerdem die Skriptausgaben als Elementdaten gespeichert: „Skriptausgabe (stdout)“ enthält die Standardausgabe, beispielsweise aus `console.log`, und „Diagnoseausgabe (stderr)“ die Fehlerausgabe, beispielsweise aus `console.error`. Eine Diagnoseausgabe allein bedeutet nicht, dass die Verarbeitung fehlgeschlagen ist. Diese Ausgaben dienen der technischen Untersuchung.

                # Wie sieht ein Beispiel aus?

                Die Vorgangsdaten enthalten `anzahl: 3` und `einzelpreis: 10`. Dieses Skript ergänzt den Gesamtbetrag und übernimmt die übrigen Angaben:

                ```js
                ({
                    ...$,
                    gesamtbetrag: $.anzahl * $.einzelpreis
                });
                ```

                Danach enthalten die Vorgangsdaten zusätzlich `gesamtbetrag: 30`. Für eine solche einfache Berechnung eignet sich auch „No-Code ausführen“; das Beispiel zeigt, wie Sie bisherige Angaben in einem Skript erhalten und ergänzen.

                # Was ist zu beachten?

                Mit `...$` übernehmen Sie die oberste Ebene der bisherigen Vorgangsdaten. Wenn Sie ein darin enthaltenes Objekt ersetzen, übernehmen Sie auch dessen bisherige Angaben ausdrücklich, sofern diese erhalten bleiben sollen. Ein leeres Ergebnisobjekt `({})` entfernt alle bisherigen Vorgangsdaten.

                Das Skript wird unmittelbar ausgeführt. Ein alleinstehendes `return` auf der obersten Skriptebene ist deshalb nicht zulässig. Wenn Sie das Ergebnisobjekt unmittelbar wie im Beispiel im Skript notieren, umschließen Sie es mit runden Klammern. Nach diesem Ausdruck darf keine weitere Anweisung folgen, die das Skriptergebnis verändert; ein nachfolgendes `console.log` ergibt beispielsweise `undefined`.

                Für die JavaScript-Ausführung stehen die Prosuna-Funktionen der Laufzeitumgebung bereit. Browser-Funktionen und externe JavaScript-Pakete sind nicht allgemein verfügbar. Prüfen Sie Ihr Skript mit passenden Beispieldaten in einem Testvorgang.

                Bis das Skript beendet ist, müssen andere Änderungen am Vorgang warten. Führen Sie Anfragen an andere Systeme, deren Antwort länger dauern kann, deshalb vor dem Skript mit dem Prozesselement „HTTP-Schnittstelle aufrufen“ aus.
                """;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(LowCodeActionNodeConfig.class);

            var processDataNotice = new AlertContentElement();
            processDataNotice.setId("process-data-replacement-notice");
            processDataNotice.setText("Das Ergebnisobjekt ersetzt die bisherigen Vorgangsdaten vollständig. Geben Sie alle Werte zurück, die weitere Schritte benötigen. Nicht enthaltene Felder werden aus den Vorgangsdaten entfernt.");
            processDataNotice.setAlertType(AlertType.Info);
            layout.insertChildAfter(processDataNotice, CODE_FIELD_KEY);

            return layout;
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für „Low-Code ausführen“ konnten nicht geladen werden.");
        }
    }

    @Nonnull
    @Override
    public AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues()
                .putLiteral(CODE_FIELD_KEY, DEFAULT_CODE);
    }

    @Nonnull
    @Override
    public Class<LowCodeActionNodeConfig> getNodeConfigurationClass() {
        return LowCodeActionNodeConfig.class;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull LowCodeActionNodeConfig configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME,
                        "Low-Code-Verarbeitung abgeschlossen",
                        "Der Vorgang wird hier fortgesetzt, nachdem die Verarbeitung mit dem Low-Code-Skript erfolgreich abgeschlossen wurde."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_STDOUT,
                        "Skriptausgabe (stdout)",
                        "Die Standardausgabe des Skripts, beispielsweise aus console.log. Gibt das Skript nichts aus, ist der Text leer.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_STDERR,
                        "Diagnoseausgabe (stderr)",
                        "Die Fehlerausgabe des Skripts, beispielsweise aus console.error. Eine Ausgabe hier bedeutet nicht, dass die Verarbeitung fehlgeschlagen ist.",
                        "string"
                )
        );
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<LowCodeActionNodeConfig> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var execData = context.getCurrentProcessExecutionData();

        var code = configuration.code == null ? "" : configuration.code;

        var jsCode = new JavascriptCode()
                .setCode(code);

        // The script result is only readable while the engine is open, so it is converted inside and checked afterwards.
        final Map<String, Object> scriptProcessData;
        final String rejectedResult;
        final String stdOutput;
        final String errOutput;

        try (var engine = javascriptEngineFactoryService.getEngine()) {
            ProcessDataService
                    .fillJsEngineWithData(execData, engine);

            try {
                var result = engine
                        .evaluateCode(jsCode);

                scriptProcessData = result.isPlainObject() ? result.asMap() : null;
                rejectedResult = scriptProcessData == null && !result.isNull() ? result.describeType() : null;
                stdOutput = result.getStdOutput();
                errOutput = result.getErrOutput();
            } catch (Exception e) {
                throw new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die Verarbeitung mit dem Low-Code-Skript konnte nicht abgeschlossen werden."
                );
            }
        } catch (ProcessNodeExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die Umgebung für die Low-Code-Ausführung konnte nicht verwendet werden."
            );
        }

        // Converted to a map, a number, text or list would silently replace all process data with an empty or index-keyed map.
        if (rejectedResult != null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Das Low-Code-Skript muss ein Objekt mit den neuen Vorgangsdaten ergeben, zum Beispiel ({ ...$ }), oder null, um die bisherigen Vorgangsdaten beizubehalten. Erhaltenes Ergebnis: %s. Endet das Skript mit einer Zuweisung, ist der zugewiesene Wert das Ergebnis. Die Vorgangsdaten bleiben unverändert.",
                    rejectedResult
            );
        }

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_STDOUT, stdOutput);
        nodeData.put(OUTPUT_STDERR, errOutput);

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_NAME)
                // null and undefined keep the current process data.
                .setProcessData(scriptProcessData != null ? scriptProcessData : execData.getProcessData())
                .setNodeData(nodeData);
    }

    @LayoutElementPOJOBinding(id = NODE_KEY, type = ElementType.ConfigLayout)
    public static class LowCodeActionNodeConfig {
        public static final String CODE = CODE_FIELD_KEY;

        @InputElementPOJOBinding(id = CODE, type = ElementType.CodeInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Low-Code-Skript (JavaScript)"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Das Ergebnis des letzten Ausdrucks bestimmt den neuen Vorgangsdatenstand. Mit „...$“ im Ergebnisobjekt übernehmen Sie die bisherigen Vorgangsdaten und können sie ergänzen oder überschreiben."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String code;
    }
}
