package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.math.BigDecimal;
import java.util.List;

/** Shared request fields. Grouping the fields preserves their original top-level configuration keys. */
@LayoutElementPOJOBinding(id = AiRequestConfig.GROUP_ID, type = ElementType.GroupLayout)
public class AiRequestConfig {
    public static final String GROUP_ID = "aiRequest";
    public static final String ENDPOINT_URL_FIELD_ID = "endpointUrl";
    public static final String API_KEY_SECRET_FIELD_ID = "apiKeySecret";
    public static final String SUGGEST_MODELS_FIELD_ID = "suggestModels";
    public static final String MODEL_FIELD_ID = "model";
    public static final String PROMPT_FIELD_ID = "prompt";
    public static final String SYSTEM_PROMPT_FIELD_ID = "systemPrompt";
    public static final String CONTEXT_MODE_FIELD_ID = "contextMode";
    public static final String CONTEXT_FIELDS_FIELD_ID = "contextFields";
    public static final String ATTACHMENTS_FIELD_ID = "attachmentSetDataKeys";
    public static final String ATTACHMENT_MODE_FIELD_ID = "attachmentMode";
    public static final String MAX_TOKENS_FIELD_ID = "maxTokens";
    public static final String REASONING_EFFORT_FIELD_ID = "reasoningEffort";
    public static final String TEMPERATURE_FIELD_ID = "temperature";
    public static final String TOP_P_FIELD_ID = "topP";

    static final String NONE = "none";
    static final String SELECTED = "selected";
    static final String ALL = "all";
    static final String TEXT = "text";
    static final String IMAGES = "images";
    static final String BOTH = "both";
    static final String DEFAULT_ATTACHMENT_MODE = BOTH;
    static final String AUTOMATIC = "auto";
    static final String MODEL_DEFAULT = "default";

    record ReasoningLevel(@Nonnull String value, @Nonnull String label, @Nonnull String subLabel) {}

    static final List<ReasoningLevel> REASONING_LEVELS = List.of(
            new ReasoningLevel(AUTOMATIC, "Automatisch (empfohlen)", "Niedrigste bekannte Stufe, sonst Modellstandard."),
            new ReasoningLevel(MODEL_DEFAULT, "Modellstandard", "Der KI-Dienst verwendet seine Voreinstellung."),
            new ReasoningLevel("none", "Aus", "Das Modell antwortet ohne interne Denkschritte."),
            new ReasoningLevel("minimal", "Minimal", "Sehr wenige Denkschritte für einfache Aufgaben."),
            new ReasoningLevel("low", "Niedrig", "Wenige Denkschritte, etwa zum Zuordnen von Angaben."),
            new ReasoningLevel("medium", "Mittel", "Für Aufgaben mit mehreren Schritten."),
            new ReasoningLevel("high", "Hoch", "Für die Analyse komplexer Zusammenhänge."),
            new ReasoningLevel("xhigh", "Sehr hoch", "Für aufwendige Vergleiche mit vielen Bedingungen."),
            new ReasoningLevel("max", "Maximal", "Die höchste Stufe kann viel Zeit und viele Tokens kosten.")
    );

    /** Required fixed recipient of the bearer token. */
    @InputElementPOJOBinding(id = ENDPOINT_URL_FIELD_ID, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "API-Basis-URL"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die HTTPS-Basis-URL an, zum Beispiel https://inference.hetzner.com/v1. Prosuna ergänzt /chat/completions automatisch."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String endpointUrl;

    /** Required secret reference for execution and opted-in model suggestions in the editor. */
    @InputElementPOJOBinding(id = API_KEY_SECRET_FIELD_ID, type = ElementType.SecretSelectInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "API-Schlüssel"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie das gespeicherte Geheimnis für den angegebenen KI-Dienst aus."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String apiKeySecret;

    /** Explicit opt-in for the editor only. A model list is never needed during execution. */
    @InputElementPOJOBinding(id = SUGGEST_MODELS_FIELD_ID, type = ElementType.Checkbox, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Modellkennungen vorschlagen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Speichern Sie die API-Basis-URL und den API-Schlüssel. Beim erneuten Öffnen fragt Prosuna die Modellliste mit diesem Schlüssel ab. Sie können die Kennung jederzeit selbst eingeben.")
    })
    @Nullable
    public Boolean suggestModels;

    /** Required model identifier, possibly deferred until execution. */
    @InputElementPOJOBinding(id = MODEL_FIELD_ID, type = ElementType.Text,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
            allowedVariableSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Modellkennung"),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String model;

    /** Required task, rendered as plain text before execution. */
    @InputElementPOJOBinding(id = PROMPT_FIELD_ID, type = ElementType.RichTextInput,
            dynamicText = true, dynamicTextFormat = TemplateOutputFormat.PlainText,
            dynamicTextVariableSuggestionSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData},
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
            allowedVariableSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Aufgabe"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Beschreiben Sie, was die KI tun soll. Mit Variablen können Sie Angaben aus dem Vorgang einfügen."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String prompt;

    /** Optional fixed instructions, separate from runtime data. */
    @InputElementPOJOBinding(id = SYSTEM_PROMPT_FIELD_ID, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Zusätzliche Vorgaben"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie zum Beispiel die Sprache oder den Schreibstil fest. Ihre Vorgaben ergänzen den System-Prompt von Prosuna."),
            @ElementPOJOBindingProperty(key = "isMultiline", boolValue = true)
    })
    @Nullable
    public String systemPrompt;

    /** Additional context must be explicitly selected. */
    @InputElementPOJOBinding(id = CONTEXT_MODE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Kontextdaten"),
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Die KI erhält die in der Aufgabe eingefügten Werte und die ausgewählten Anlagen unabhängig von dieser Auswahl."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String contextMode;

    /** Only used in selected mode, which requires at least one entry. */
    @Nullable
    public List<ContextField> contextFields;

    /** Absent or empty means no attachments. */
    @InputElementPOJOBinding(id = ATTACHMENTS_FIELD_ID, type = ElementType.ProcessInstanceAttachmentSetSelect, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Anlagensätze"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Prosuna verarbeitet alle Anlagen der ausgewählten Anlagensätze. Möglich sind PDF, Office-Dokumente, PNG, JPG, JPEG sowie CSV, TXT und Markdown (MD) in UTF-8. Die genauen Formate finden Sie in den Elementinformationen.")
    })
    @Nullable
    public List<String> attachmentSetDataKeys;

    /** Required when attachment sets are selected. */
    @InputElementPOJOBinding(id = ATTACHMENT_MODE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Verarbeitung der Anlagen"),
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Passt eine Datei nicht zur Auswahl, sendet Prosuna keine Anfrage an die KI. Wählen Sie für „Nur Bilder“ und „Text und Bilder“ ein Modell, das Bildeingaben unterstützt. Bilder können den Token-Verbrauch und die Wartezeit erhöhen."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String attachmentMode;

    /** Optional override of the node default, bounded by the installation ceiling. */
    @InputElementPOJOBinding(id = MAX_TOKENS_FIELD_ID, type = ElementType.Number, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Antwortlimit"),
            @ElementPOJOBindingProperty(key = "suffix", strValue = "Tokens"),
            @ElementPOJOBindingProperty(key = "decimalPlaces", intValue = 0)
    })
    @Nullable
    public BigDecimal maxTokens;

    /** Leave the choice to the provider only when the model default is selected or no automatic level is known. */
    @InputElementPOJOBinding(id = REASONING_EFFORT_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Denkaufwand"),
            @ElementPOJOBindingProperty(key = "presentation", strValue = "combobox"),
            @ElementPOJOBindingProperty(key = "placeholder", strValue = "Automatisch (empfohlen)")
    })
    @Nullable
    public String reasoningEffort;

    boolean usesAutomaticReasoning() {
        return reasoningEffort == null || reasoningEffort.isBlank() || AUTOMATIC.equals(reasoningEffort);
    }

    @Nullable
    String explicitReasoningEffort() {
        return usesAutomaticReasoning() || MODEL_DEFAULT.equals(reasoningEffort) ? null : reasoningEffort;
    }

    /** Optional sampling temperature, otherwise the model chooses. */
    @InputElementPOJOBinding(id = TEMPERATURE_FIELD_ID, type = ElementType.Number, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Temperatur"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "0 bis 2. Höhere Werte führen zu mehr Abwechslung. Lassen Sie Top-P dann leer."),
            @ElementPOJOBindingProperty(key = "decimalPlaces", intValue = 3),
            @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0)
    })
    @Nullable
    public BigDecimal temperature;

    /** Optional alternative to temperature, otherwise the model chooses. */
    @InputElementPOJOBinding(id = TOP_P_FIELD_ID, type = ElementType.Number, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Top-P"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Größer als 0 und höchstens 1. Kleinere Werte schränken die Wortwahl ein. Lassen Sie die Temperatur dann leer."),
            @ElementPOJOBindingProperty(key = "decimalPlaces", intValue = 3),
            @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0)
    })
    @Nullable
    public BigDecimal topP;

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = CONTEXT_FIELDS_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Ausgewählte Daten"),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "#. Angabe"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Angabe hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Angabe entfernen")
    })
    public static class ContextField {
        public static final String NAME_FIELD_ID = "contextName";
        public static final String VALUE_FIELD_ID = "contextValue";

        /** Required unique key for this value in the submitted context. */
        @InputElementPOJOBinding(id = NAME_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Bezeichnung"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 4.0)
        })
        public String name;

        /** A value or expression is required when authoring. A resolved null is sent as empty text. */
        @InputElementPOJOBinding(id = VALUE_FIELD_ID, type = ElementType.Text,
                defaultInputMode = InputMode.Variable,
                dynamicText = true, dynamicTextFormat = TemplateOutputFormat.PlainText,
                dynamicTextVariableSuggestionSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData},
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
                allowedVariableSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Wert"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie eine Variable oder wechseln Sie die Eingabeart. Ergibt sich bei der Ausführung kein Wert, erhält die KI die Bezeichnung mit einem leeren Text."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "allowEmptyResolvedValue", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 8.0)
        })
        @Nullable
        public String value;
    }
}
