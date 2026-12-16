package de.aivot.prosuna.backend.plugins.core.v1.nodes.flow;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerRowIdPOJOBinding;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElementItem;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_LOW_CODE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_NO_CODE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_TYPE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.SwitchFlowControlNodeV1.DEFAULT_PORT_LABEL;

@LayoutElementPOJOBinding(id = SwitchFlowControlNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class SwitchFlowControlNodeV1Config {
    public static final String CASES_FIELD_ID = "cases";
    public static final String CASE_LABEL_FIELD_ID = "caseLabel";
    public static final String DEFAULT_PORT_LABEL_FIELD_ID = "defaultPortLabel";
    static final int MAX_PORT_LABEL_LENGTH = 64;

    /** The cases in their configured order. A missing list is treated as empty by the port resolver. */
    @Nullable
    public List<SwitchCaseConfig> cases;

    /** The optional label for the default port. */
    @Nullable
    @InputElementPOJOBinding(id = DEFAULT_PORT_LABEL_FIELD_ID, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Bezeichnung des Standardausgangs"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Dieser Ausgang wird gewählt, wenn keine Fallbedingung erfüllt ist. Ohne eigene Bezeichnung heißt er „Standard“."),
            @ElementPOJOBindingProperty(key = "placeholder", strValue = DEFAULT_PORT_LABEL),
            @ElementPOJOBindingProperty(key = "maxCharacters", intValue = MAX_PORT_LABEL_LENGTH)
    })
    public String defaultPortLabel;

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = CASES_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Fälle"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Ordnen Sie die Fälle in der gewünschten Prüfreihenfolge an. Prosuna wählt den Ausgang des ersten zutreffenden Falls."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "Fall #"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Fall hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Fall entfernen"),
            @ElementPOJOBindingProperty(key = "sortable", boolValue = true)
    })
    public static class SwitchCaseConfig {
        /** The stable row ID used to derive the port key. It may be missing in an incomplete draft. */
        @Nullable
        @ReplicatingContainerRowIdPOJOBinding
        public String id;

        /** The authored port label. An incomplete draft displays the case number instead. */
        @Nullable
        @InputElementPOJOBinding(id = CASE_LABEL_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Bezeichnung des Ausgangs"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Die Bezeichnung erscheint am Ausgang und im Ergebnis der Fallunterscheidung. Verwenden Sie eine eindeutige Bezeichnung, die sich von den anderen Fällen und dem Standardausgang unterscheidet."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "maxCharacters", intValue = MAX_PORT_LABEL_LENGTH)
        })
        public String caseLabel;

        /** The condition type. A missing selection defaults to No-Code. */
        @Nullable
        @InputElementPOJOBinding(id = CONDITION_TYPE_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
                @ElementPOJOBindingProperty(key = "label", strValue = "Bedingungsart"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie, ob Sie die Bedingung als No-Code-Ausdruck oder als Low-Code-Skript in JavaScript festlegen."),
                @ElementPOJOBindingProperty(key = "toggleButtons", boolValue = true),
                @ElementPOJOBindingProperty(key = "displayInline", boolValue = true),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String conditionType;

        /** The JavaScript condition. Null is allowed when No-Code is selected. */
        @Nullable
        @InputElementPOJOBinding(id = CONDITION_LOW_CODE_FIELD_ID, type = ElementType.CodeInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Bedingung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Das Ergebnis des letzten JavaScript-Ausdrucks muss true (erfüllt) oder false (nicht erfüllt) sein, zum Beispiel $.betrag > 1000."),
                @ElementPOJOBindingProperty(key = "editorHeight", intValue = 140),
                @ElementPOJOBindingProperty(key = "wordWrap", boolValue = true),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String condition;

        /** The No-Code condition. Null is allowed when Low-Code is selected. */
        @Nullable
        @InputElementPOJOBinding(id = CONDITION_NO_CODE_FIELD_ID, type = ElementType.NoCodeInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Bedingung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Stellen Sie eine Bedingung zusammen, die „Wahr“ (erfüllt) oder „Falsch“ (nicht erfüllt) ergibt."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public NoCodeInputElementItem conditionNoCode;
    }
}
