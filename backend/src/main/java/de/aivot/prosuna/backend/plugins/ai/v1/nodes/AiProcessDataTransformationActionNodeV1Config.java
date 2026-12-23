package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

@LayoutElementPOJOBinding(id = AiProcessDataTransformationActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class AiProcessDataTransformationActionNodeV1Config {
    public static final String FIELDS_FIELD_ID = "resultFields";

    /** Common request settings, always populated by the configuration mapper. */
    public AiRequestConfig request = new AiRequestConfig();

    /** Required before execution. Older root-replacement configurations must be edited first. */
    @Nullable
    public List<ResultField> fields;

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = FIELDS_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Ergebnisfelder"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie die erwarteten Angaben fest. Kann die KI eine Angabe nicht ermitteln, bleibt ihr Wert leer."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "#. Ergebnisfeld"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Ergebnisfeld hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Ergebnisfeld entfernen"),
            @ElementPOJOBindingProperty(key = "sortable", boolValue = true)
    })
    public static class ResultField {
        public static final String KEY_FIELD_ID = "resultKey";
        public static final String TYPE_FIELD_ID = "resultType";
        public static final String DESCRIPTION_FIELD_ID = "resultDescription";
        public static final String OPTIONS_FIELD_ID = "resultOptions";

        /** Object path relative to result, never a process data path. */
        @InputElementPOJOBinding(id = KEY_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Datenschlüssel"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Gruppieren Sie Angaben bei Bedarf mit Punkten, zum Beispiel rechnung.betrag."),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String key;

        /** Required literal type for both the model schema and local validation. */
        @InputElementPOJOBinding(id = TYPE_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Datentyp"),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String type;

        /** Optional guidance sent alongside the property name. */
        @InputElementPOJOBinding(id = DESCRIPTION_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Beschreibung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Beschreiben Sie die gesuchte Angabe möglichst genau, zum Beispiel „Gesamtbetrag der Rechnung in Euro einschließlich Umsatzsteuer“.")
        })
        @Nullable
        public String description;

        /** Required for selection fields and ignored for every other type. */
        @InputElementPOJOBinding(id = OPTIONS_FIELD_ID, type = ElementType.ChipInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Zulässige Werte"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie jeden möglichen Wert einzeln ein."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        @Nullable
        public List<String> options;
    }
}
