package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerRowIdPOJOBinding;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElementItem;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

@LayoutElementPOJOBinding(id = NoCodeActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class NoCodeActionNodeV1Config {
    public static final String VARIABLES_FIELD_ID = "variables";
    public static final String VARIABLE_NAME_FIELD_ID = "name";
    public static final String RESULT_NAME_FIELD_ID = "resultName";
    public static final String VARIABLE_TARGET_TYPE_FIELD_ID = "targetType";
    public static final String VARIABLE_EXPRESSION_FIELD_ID = "expression";

    /** The calculations in evaluation order. A missing list has no calculations. */
    @Nullable
    public List<Calculation> variables;

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = VARIABLES_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Berechnungen"),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "#. Berechnung"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Berechnung hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Berechnung entfernen"),
            @ElementPOJOBindingProperty(key = "sortable", boolValue = true)
    })
    public static class Calculation {
        /** Stable ID of the row. Rows stored without an ID can still use their original target path. */
        @ReplicatingContainerRowIdPOJOBinding
        @Nullable
        public String rowId;

        /** Key under which this value is exposed in the element data. May be omitted when a target path is set. */
        @InputElementPOJOBinding(id = RESULT_NAME_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Ergebnisname"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Schlüssel in den Elementdaten. Ohne Zielpfad erforderlich."),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 8.0)
        })
        @Nullable
        public String resultName;

        /** Format for the calculated value. A missing format leaves the value unchanged. */
        @InputElementPOJOBinding(id = VARIABLE_TARGET_TYPE_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Ergebnisformat"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 4.0)
        })
        @Nullable
        public String targetType;

        /** Operand to evaluate for this calculation. A missing operand is a configuration error. */
        @InputElementPOJOBinding(id = VARIABLE_EXPRESSION_FIELD_ID, type = ElementType.NoCodeInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "No-Code-Ausdruck"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie im Editor eine Funktion oder Wertquelle."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 12.0)
        })
        @Nullable
        public NoCodeInputElementItem expression;

        /** Optional process data destination. Retains the field ID used by existing V1 configurations. */
        @InputElementPOJOBinding(id = VARIABLE_NAME_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Zielpfad in den Vorgangsdaten"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Stellt das Ergebnis optional auch in den Vorgangsdaten bereit."),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 12.0),
                @ElementPOJOBindingProperty(key = "disableWildCards", boolValue = true)
        })
        @Nullable
        public String name;
    }
}
