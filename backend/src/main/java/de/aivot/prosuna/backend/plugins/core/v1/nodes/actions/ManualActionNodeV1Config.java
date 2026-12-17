package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

@LayoutElementPOJOBinding(id = ManualActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class ManualActionNodeV1Config {
    public static final String TASK_DESCRIPTION_FIELD_ID = "task_description";
    public static final String UI_DEFINITION_FIELD_ID = "ui_definition";
    public static final String ASSIGNMENT_CONTEXT_FIELD_ID = "assignment_context";

    /** Instructions shown in the staff task view. A missing runtime value makes the configuration invalid. */
    @InputElementPOJOBinding(id = TASK_DESCRIPTION_FIELD_ID, type = ElementType.RichTextInput,
            dynamicText = true,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Aufgabenbeschreibung"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Beschreiben Sie den Arbeitsschritt, dessen Erledigung mit dem Abschluss dieser Aufgabe bestätigt werden soll."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String taskDescription;

    /** Configurable content and inputs for the staff task view. If null, the view has only the built-in content and remark field. */
    @InputElementPOJOBinding(id = UI_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Angaben zur Aufgabe"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie optional fest, welche Angaben bei der Bearbeitung angezeigt oder erfasst werden sollen. Eingabeelemente mit Datenschlüssel werden mit Vorgangsdaten vorbelegt; ihre Werte werden beim Abschluss in die Vorgangsdaten übernommen."),
            @ElementPOJOBindingProperty(key = "required", boolValue = false)
    })
    @Nullable
    public GroupLayoutElement uiDefinition;

    /** Eligible group and preferences for task assignment. A missing runtime value makes the configuration invalid. */
    @InputElementPOJOBinding(id = ASSIGNMENT_CONTEXT_FIELD_ID, type = ElementType.AssignmentContext, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "text", strValue = "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public Object assignmentContext;
}
