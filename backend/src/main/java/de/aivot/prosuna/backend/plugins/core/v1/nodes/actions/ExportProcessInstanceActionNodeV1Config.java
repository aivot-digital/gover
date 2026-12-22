package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

@LayoutElementPOJOBinding(id = ExportProcessInstanceActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class ExportProcessInstanceActionNodeV1Config {
    public static final String SCOPE_FIELD_ID = "scope";
    public static final String FIRST_FIELD_ID = "firstDataKey";
    public static final String FILE_NAME_FIELD_ID = "fileName";

    /** Literal export format. New elements default to a PDF. */
    @InputElementPOJOBinding(id = SCOPE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Exportumfang"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Das Verlaufspaket enthält das PDF und die Daten der Aufgaben. Das Vorgangspaket enthält zusätzlich die Anlagen. Alle Personen mit Lesezugriff auf den Vorgang können die erzeugte Anlage herunterladen."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public String scope;

    /** Stable across process versions. Without a starting element the PDF covers the history from the beginning. */
    @Nullable
    @InputElementPOJOBinding(id = FIRST_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Beginn des Verlaufs"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Ohne Auswahl beginnt das PDF mit der ersten Aufgabe. Bei Wiederholungen beginnt der Ausschnitt mit der letzten Ausführung des gewählten Prozesselements.")
    })
    public String firstDataKey;

    /** Optional base name. A blank value uses the case number. */
    @Nullable
    @InputElementPOJOBinding(id = FILE_NAME_FIELD_ID, type = ElementType.Text, dynamicText = true,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
            allowedVariableSources = {InputVariableSource.ProcessData, InputVariableSource.ElementData,
                    InputVariableSource.ElementMetadata, InputVariableSource.ProtectedProcessData}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Dateiname"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Ohne Angabe verwendet Prosuna die Vorgangskennung im Dateinamen. Die Endung .pdf oder .zip wird automatisch ergänzt.")
    })
    public String fileName;
}
