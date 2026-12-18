package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

/**
 * Configuration of {@link CounterActionNodeV1}.
 */
@LayoutElementPOJOBinding(id = CounterActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class CounterActionNodeV1Config {
    public static final String VARIABLE_FIELD_ID = "variable";
    public static final String INCREMENT_FIELD_ID = "increment";

    /** Process data path used to read and write the counter. When absent, the counter is carried forward in node data. */
    @InputElementPOJOBinding(id = VARIABLE_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Speicherort in den Vorgangsdaten"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Optional. Prosuna liest und speichert den Zählerstand an diesem Pfad, zum Beispiel schleife.anzahl. Ohne Angabe führt das Prozesselement seinen Zählerstand in den Elementdaten fort."),
            @ElementPOJOBindingProperty(key = "weight", doubleValue = 12.0),
            @ElementPOJOBindingProperty(key = "disableWildCards", boolValue = true),
    })
    @Nullable
    public String variable;

    /** Amount added to the previous value on each execution. When absent, the amount is one. */
    @InputElementPOJOBinding(
            id = INCREMENT_FIELD_ID,
            type = ElementType.Number,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
            allowedVariableSources = {
                    InputVariableSource.ProcessData,
                    InputVariableSource.ElementData,
                    InputVariableSource.ElementMetadata,
                    InputVariableSource.ProtectedProcessData
            },
            properties = {
                    @ElementPOJOBindingProperty(key = "label", strValue = "Änderung pro Ausführung"),
                    @ElementPOJOBindingProperty(key = "hint", strValue = "Prosuna addiert den eingegebenen oder ermittelten Wert zum bisherigen Zählerstand. Mit 1 erhöhen Sie den Stand um eins, mit −1 verringern Sie ihn um eins. Bei 0 bleibt er gleich. Ohne Angabe verwendet Prosuna 1."),
                    @ElementPOJOBindingProperty(key = "decimalPlaces", intValue = 0),
                    @ElementPOJOBindingProperty(key = "weight", doubleValue = 12.0)
            }
    )
    @Nullable
    public Number increment;
}
