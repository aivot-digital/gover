package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

@LayoutElementPOJOBinding(id = CreateTextFileActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class CreateTextFileActionNodeV1Config {
    public static final String MODE_FIELD_ID = "contentMode";
    public static final String FILE_NAME_FIELD_ID = "fileName";
    public static final String TEXT_FIELD_ID = "text";
    public static final String TEXT_TEMPLATE_FIELD_ID = "textTemplate";
    public static final String TEXT_ENCODING_FIELD_ID = "textEncoding";
    public static final String JSON_SOURCE_FIELD_ID = "jsonSource";
    public static final String JSON_PATH_FIELD_ID = "jsonPath";
    public static final String JSON_LOW_CODE_FIELD_ID = "jsonLowCode";
    public static final String JSON_MINIFY_FIELD_ID = "jsonMinify";

    static final String MODE_TEXT = "text";
    static final String MODE_JSON = "json";
    static final String JSON_SOURCE_PATH = "path";
    static final String JSON_SOURCE_PROCESS_DATA = "processData";
    static final String JSON_SOURCE_LOW_CODE = "lowCode";
    private static final String TEXT_CONTENT_LABEL = "Dateiinhalt";
    private static final String TEXT_CONTENT_HINT = "Schreiben Sie eine Textvorlage oder wählen Sie einen Eingabemodus, der den fertigen Dateiinhalt als Text liefert.";

    /** Selects how bytes are generated. New elements start in text mode. A missing mode is invalid. */
    @InputElementPOJOBinding(id = MODE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Dateiinhalt erzeugen"),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String contentMode;

    /** Name of the resulting attachment. A missing name is invalid. */
    @InputElementPOJOBinding(id = FILE_NAME_FIELD_ID, type = ElementType.Text, dynamicText = true,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
            allowedVariableSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData,
                    InputVariableSource.ElementMetadata, InputVariableSource.ProtectedProcessData}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Dateiname"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie im Textmodus einen Namen mit Dateiendung ein. Im JSON-Modus ergänzt Prosuna bei Bedarf die Endung „.json“."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String fileName;

    /** Text from a configuration saved before templates became the default. Required when that field is in use. */
    @InputElementPOJOBinding(id = TEXT_FIELD_ID, type = ElementType.CodeInput,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
            allowedVariableSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData,
                    InputVariableSource.ElementMetadata, InputVariableSource.ProtectedProcessData}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = TEXT_CONTENT_LABEL),
            @ElementPOJOBindingProperty(key = "hint", strValue = TEXT_CONTENT_HINT),
            @ElementPOJOBindingProperty(key = "language", strValue = "plaintext"),
            @ElementPOJOBindingProperty(key = "templateVariables", boolValue = true),
            @ElementPOJOBindingProperty(key = "preserveWhitespace", boolValue = true),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String text;

    /** Template or already resolved text for the file content. A missing value is invalid in text mode. */
    @InputElementPOJOBinding(id = TEXT_TEMPLATE_FIELD_ID, type = ElementType.CodeInput,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
            allowedVariableSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData,
                    InputVariableSource.ElementMetadata, InputVariableSource.ProtectedProcessData}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = TEXT_CONTENT_LABEL),
            @ElementPOJOBindingProperty(key = "hint", strValue = TEXT_CONTENT_HINT),
            @ElementPOJOBindingProperty(key = "language", strValue = "plaintext"),
            @ElementPOJOBindingProperty(key = "templateVariables", boolValue = true),
            @ElementPOJOBindingProperty(key = "preserveWhitespace", boolValue = true),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String textTemplate;

    /** Encoding of the text file. Configurations without an encoding use UTF-8. */
    @InputElementPOJOBinding(id = TEXT_ENCODING_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Zeichenkodierung"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Zeichenkodierung, die das empfangende System erwartet. Standardmäßig verwendet Prosuna UTF-8."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String textEncoding;

    /** Chooses a single value or the process data root. A source is required in JSON mode. */
    @InputElementPOJOBinding(id = JSON_SOURCE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Datenquelle"),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String jsonSource;

    /** Concrete path relative to the process data root. A path is required for a single value. */
    @InputElementPOJOBinding(id = JSON_PATH_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Datenschlüssel"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie den Wert aus, den Sie als JSON speichern möchten, zum Beispiel buchungen oder buchungen[0]."),
            @ElementPOJOBindingProperty(key = "disableWildCards", boolValue = true),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String jsonPath;

    /** Script for the Low-Code source. Its result must be an object or list. A missing script is invalid for this source. */
    @InputElementPOJOBinding(id = JSON_LOW_CODE_FIELD_ID, type = ElementType.CodeInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Low-Code-Skript (JavaScript)"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Verwenden Sie Variablen direkt im Ausdruck, zum Beispiel $.brief.nachricht. Setzen Sie ein Objekt als letzten Ausdruck in runde Klammern, etwa ({ betreff: $.brief.nachricht }). Eine Liste ist ebenfalls möglich."),
            @ElementPOJOBindingProperty(key = "language", strValue = "javascript"),
            @ElementPOJOBindingProperty(key = "scriptVariables", boolValue = true),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String jsonLowCode;

    /** Uses compact JSON when enabled. Otherwise the file is indented. */
    @InputElementPOJOBinding(id = JSON_MINIFY_FIELD_ID, type = ElementType.Checkbox, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "JSON minimieren"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Speichert JSON ohne zusätzliche Leerzeichen und Zeilenumbrüche.")
    })
    @Nullable
    public Boolean jsonMinify;
}
