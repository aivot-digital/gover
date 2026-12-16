package de.aivot.prosuna.backend.plugins.core.v1.nodes.flow;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperand;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.ConditionEvaluationResult;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_LOW_CODE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_NO_CODE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_TYPE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_TYPE_VALUE_LOW_CODE;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_TYPE_VALUE_NO_CODE;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;

@Component
public class IfFlowControlNodeV1 implements ProcessNodeDefinition<IfFlowControlNodeV1Config> {
    public static final String NODE_KEY = "if";
    private static final String CONDITION_SUBJECT = "der bedingten Verzweigung";

    private static final String PORT_NAME_TRUE = "true";
    private static final String PORT_NAME_FALSE = "false";
    private static final String PORT_LABEL_TRUE = "Bedingung erfüllt";
    private static final String PORT_LABEL_FALSE = "Bedingung nicht erfüllt";

    private static final String OUTPUT_NAME_CONDITION_EXPRESSION = "conditionExpression";
    private static final String OUTPUT_NAME_CONDITION_EVALUATED = "conditionEvaluated";
    private static final String OUTPUT_NAME_CONDITION_VALUE = "conditionValue";

    private final JavascriptEngineFactoryService javascriptEngineFactoryService;
    private final NoCodeEvaluationService noCodeEvaluationService;

    public IfFlowControlNodeV1(JavascriptEngineFactoryService javascriptEngineFactoryService,
                               NoCodeEvaluationService noCodeEvaluationService) {
        this.javascriptEngineFactoryService = javascriptEngineFactoryService;
        this.noCodeEvaluationService = noCodeEvaluationService;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<IfFlowControlNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var fulfilled = Boolean.TRUE.equals(summary.data(OUTPUT_NAME_CONDITION_VALUE));
        var portLabel = PORT_NAME_TRUE.equals(context.viaPort()) ? PORT_LABEL_TRUE : PORT_LABEL_FALSE;
        return "Für die Fortsetzung wurde der Ausgang „" + portLabel + "“ gewählt."
                + detail("Bedingung erfüllt", fulfilled ? "Ja" : "Nein")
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
        return "Bedingte Verzweigung";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Prüft eine Bedingung und setzt den Vorgang über „Bedingung erfüllt“ oder „Bedingung nicht erfüllt“ fort.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Verwenden Sie dieses Prozesselement, wenn der weitere Ablauf von einer Bedingung abhängt, zum Beispiel von einem Betrag oder einer vorherigen Entscheidung. Prosuna prüft die Bedingung automatisch und wählt einen von zwei Ausgängen. Das entspricht einer Wenn-Dann-Sonst-Entscheidung.

                # Was richten Sie ein?

                Stellen Sie unter **„Bedingungsart“** ein, wie Sie die Bedingung festlegen.

                - Mit **No-Code** stellen Sie die Bedingung aus Funktionen und Wertquellen zusammen. Bei neuen Elementen ist diese Bedingungsart vorausgewählt.
                - Mit **Low-Code (JavaScript)** hinterlegen Sie ein Skript. Der letzte Ausdruck muss den Wahrheitswert `true` oder `false` ergeben.

                Beide Arten können Vorgangsdaten, geschützte Vorgangsdaten und Elementdaten verwenden. In einem Low-Code-Skript greifen Sie mit `$` auf die Vorgangsdatenebene zu, zum Beispiel `$.betrag`. `$$` steht für die geschützte Vorgangsdatenebene und `_` für die Elementdatenebene.

                Verbinden Sie die Ausgänge „Bedingung erfüllt“ und „Bedingung nicht erfüllt“ mit den passenden nächsten Schritten.

                # Was passiert bei der Ausführung?

                Sobald der Vorgang das Element erreicht, wertet Prosuna die Bedingung aus. Je nach Ergebnis wird der Vorgang über „Bedingung erfüllt“ oder „Bedingung nicht erfüllt“ fortgesetzt. Fehlt die Bedingung oder kann Prosuna sie nicht auswerten, schlägt die Aufgabe fehl.

                # Welches Ergebnis steht danach bereit?

                In den Elementdaten werden die hinterlegte Bedingung, das ursprüngliche Ergebnis als Text und die abschließende Ja/Nein-Bewertung gespeichert. „Bedingung erfüllt“ enthält `true` für Ja oder `false` für Nein. Diese Ergebnisse können Sie in weiteren Schritten verwenden oder über eine Ausgangsdatenzuordnung in die Vorgangsdaten übernehmen.

                Die vorhandenen Vorgangsdaten werden weitergegeben. Wenn Sie Ausgangsdatenzuordnungen einrichten, schreibt Prosuna die ausgewählten Ergebnisse an die zugeordneten Datenschlüssel. Vorhandene Werte an diesen Datenschlüsseln werden ersetzt.

                Die Zusammenfassung im Vorgangsverlauf nennt den gewählten Ausgang und ob die Bedingung erfüllt war. Eine hinterlegte Kurzbeschreibung wird ebenfalls angezeigt. Beschreiben Sie dort die fachliche Bedingung, damit die Entscheidung im Verlauf verständlich bleibt.

                # Wie sieht ein Beispiel aus?

                Ein Betrag über `1000` soll zu einem zusätzlichen Prüfschritt führen. Wählen Sie „No-Code“ und die Funktion „Größer als“. Verwenden Sie den Vorgangsdatenwert `betrag` als Zahl und `1000` als Vergleichszahl. Verbinden Sie „Bedingung erfüllt“ mit dem zusätzlichen Prüfschritt und „Bedingung nicht erfüllt“ mit dem regulären nächsten Schritt.

                Bei `betrag: 1500` wird „Bedingung erfüllt“ gewählt. Bei `betrag: 800` oder genau `1000` wird „Bedingung nicht erfüllt“ gewählt.

                Dieselbe Bedingung können Sie unter „Low-Code (JavaScript)“ mit `$.betrag > 1000` festlegen.

                # Was ist zu beachten?

                Das Element hat genau zwei Ausgänge. Für weitere aufeinanderfolgende Entscheidungen können Sie mehrere Verzweigungen verbinden oder „Fallunterscheidung“ verwenden.

                Ein fehlender Bedingungsausdruck führt zu einem Fehler. Liefert ein hinterlegter No-Code-Ausdruck dagegen `null` oder leeren Text, gilt die Bedingung als nicht erfüllt. Auch die Texte `true` oder `wahr` sowie `false` oder `falsch` werden als entsprechende Wahrheitswerte erkannt. Andere Ergebnisse, etwa Zahlen oder die Texte `ja` und `nein`, sind keine gültigen Bedingungsergebnisse.

                Bei Low-Code muss das letzte Ergebnis ein tatsächlicher JavaScript-Wahrheitswert sein: `true` oder `false`, jeweils ohne Anführungszeichen. `null`, `undefined`, Texte und Zahlen führen zu einem Fehler. Ein alleinstehendes `return` auf oberster Skriptebene ist unzulässig; wenn Sie eine Funktion verwenden, rufen Sie diese im Skript auf.
                """;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(IfFlowControlNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für „Bedingte Verzweigung“ konnten nicht geladen werden.");
        }

        FlowConditionSupport.configureConditionFields(layout);

        // Select the legacy script before derivation decides which condition field is visible.
        var savedConfiguration = context.thisNode().getConfiguration();
        if (savedConfiguration != null && hasLegacyLowCodeCondition(savedConfiguration)) {
            layout.findChild(CONDITION_TYPE_FIELD_ID, SelectInputElement.class)
                    .ifPresent(selection -> selection.getValue().setNoCode(new NoCodeStaticValue(CONDITION_TYPE_VALUE_LOW_CODE)));
        }

        return layout;
    }

    @Nonnull
    @Override
    public AuthoredElementValues prefillConfigurationOnImport(@Nonnull AuthoredElementValues configuration) {
        if (!hasLegacyLowCodeCondition(configuration)) {
            return configuration;
        }
        return configuration.clone().putLiteral(CONDITION_TYPE_FIELD_ID, CONDITION_TYPE_VALUE_LOW_CODE);
    }

    private static boolean hasLegacyLowCodeCondition(@Nonnull AuthoredElementValues configuration) {
        var noCode = configuration.get(CONDITION_NO_CODE_FIELD_ID);
        return !configuration.containsKey(CONDITION_TYPE_FIELD_ID)
                && configuration.getLiteral(CONDITION_LOW_CODE_FIELD_ID) instanceof String script
                && !script.isBlank()
                && (noCode == null || noCode instanceof LiteralAuthoredInputValue literal && isEmptyNoCodeInput(literal.value()));
    }

    private static boolean isEmptyNoCodeInput(@Nullable Object value) {
        return switch (value) {
            case null -> true;
            case NoCodeInputElementItem item -> item.getNoCode() == null;
            // After JSON deserialization the literal payload is a map.
            case Map<?, ?> item -> item.isEmpty()
                    || (item.size() == 1 && item.containsKey("noCode") && item.get("noCode") == null);
            default -> false;
        };
    }

    @Nonnull
    @Override
    public Class<IfFlowControlNodeV1Config> getNodeConfigurationClass() {
        return IfFlowControlNodeV1Config.class;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull IfFlowControlNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME_TRUE,
                        PORT_LABEL_TRUE,
                        "Der Vorgang wird hier fortgesetzt, wenn die Bedingung erfüllt ist."
                ),
                new ProcessNodePort(
                        PORT_NAME_FALSE,
                        PORT_LABEL_FALSE,
                        "Der Vorgang wird hier fortgesetzt, wenn die Bedingung nicht erfüllt ist."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_NAME_CONDITION_EXPRESSION,
                        "Hinterlegte Bedingung",
                        "Die hinterlegte Bedingung als JavaScript-Skript oder als technische JSON-Darstellung des No-Code-Ausdrucks.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_CONDITION_EVALUATED,
                        "Ergebnis des Ausdrucks als Text",
                        "Das ursprüngliche Ergebnis des Bedingungsausdrucks als Text, bevor es als erfüllt oder nicht erfüllt bewertet wird.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_NAME_CONDITION_VALUE,
                        PORT_LABEL_TRUE,
                        "Gibt an, ob die Bedingung erfüllt ist: true bedeutet Ja, false bedeutet Nein.",
                        "boolean"
                )
        );
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<IfFlowControlNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var executionData = context.getCurrentProcessExecutionData();
        var lowCodeCondition = StringUtils.toNullableTrimmedString(configuration.condition);
        var noCodeCondition = configuration.conditionNoCode == null ? null : configuration.conditionNoCode.getNoCode();
        var conditionType = StringUtils.toNullableTrimmedString(configuration.conditionType);
        if (conditionType == null) {
            // Older V1 configurations can contain only a JavaScript condition.
            conditionType = lowCodeCondition != null && noCodeCondition == null
                    ? CONDITION_TYPE_VALUE_LOW_CODE
                    : CONDITION_TYPE_VALUE_NO_CODE;
        }

        var evaluationResult = switch (conditionType) {
            case CONDITION_TYPE_VALUE_LOW_CODE -> evaluateLowCodeCondition(executionData, lowCodeCondition);
            case CONDITION_TYPE_VALUE_NO_CODE -> evaluateNoCodeCondition(executionData, noCodeCondition);
            default -> throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die Bedingungsart %s wird nicht unterstützt. Wählen Sie „No-Code“ oder „Low-Code (JavaScript)“.",
                    StringUtils.quote(conditionType)
            );
        };

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_NAME_CONDITION_EXPRESSION, evaluationResult.conditionExpression());
        nodeData.put(OUTPUT_NAME_CONDITION_EVALUATED, evaluationResult.conditionEvaluated());
        nodeData.put(OUTPUT_NAME_CONDITION_VALUE, evaluationResult.conditionValue());

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(evaluationResult.conditionValue() ? PORT_NAME_TRUE : PORT_NAME_FALSE)
                .setProcessData(executionData.getProcessData())
                .setNodeData(nodeData);
    }

    @Nonnull
    private ConditionEvaluationResult evaluateLowCodeCondition(@Nonnull ProcessExecutionData executionData,
                                                              @Nullable String lowCodeCondition) throws ProcessNodeExecutionException {
        if (lowCodeCondition == null) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Legen Sie die Bedingung als Low-Code-Skript in JavaScript fest."
            );
        }

        return FlowConditionSupport.evaluateLowCode(
                javascriptEngineFactoryService,
                executionData,
                lowCodeCondition,
                CONDITION_SUBJECT
        );
    }

    @Nonnull
    private ConditionEvaluationResult evaluateNoCodeCondition(@Nonnull ProcessExecutionData executionData,
                                                             @Nullable NoCodeOperand noCodeCondition) throws ProcessNodeExecutionException {
        if (noCodeCondition == null) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Legen Sie einen No-Code-Ausdruck für die Bedingung fest."
            );
        }

        return FlowConditionSupport.evaluateNoCode(
                noCodeEvaluationService,
                executionData,
                noCodeCondition,
                CONDITION_SUBJECT
        );
    }
}
