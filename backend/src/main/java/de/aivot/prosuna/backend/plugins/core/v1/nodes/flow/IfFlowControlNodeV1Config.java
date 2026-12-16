package de.aivot.prosuna.backend.plugins.core.v1.nodes.flow;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NoCodeInputElementItem;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_LOW_CODE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_NO_CODE_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.FlowConditionSupport.CONDITION_TYPE_FIELD_ID;

@LayoutElementPOJOBinding(id = IfFlowControlNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class IfFlowControlNodeV1Config {
    /** The selected condition type. Older configurations infer it from their condition. */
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
