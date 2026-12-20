package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nonnull;

@LayoutElementPOJOBinding(id = DataChangeActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class DataChangeActionNodeV1Config {
    public static final String DATA_DEFINITION_FIELD_ID = "data_definition";
    public static final String ASSIGNMENT_CONTEXT_FIELD_ID = "assignment_context";

    /** Required staff layout that defines the process data fields available for editing. */
    @InputElementPOJOBinding(id = DATA_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Ansicht für die Datenbearbeitung"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Gestalten Sie mit einer UI-Definition die Felder und Hinweise für die Bearbeitung. Über den Datenschlüssel eines Feldes legen Sie fest, welche Vorgangsdaten angezeigt und beim Abschluss übernommen werden."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nonnull
    public GroupLayoutElement dataDefinition;

    /** Required group and assignment preferences for selecting an eligible staff member. */
    @InputElementPOJOBinding(id = ASSIGNMENT_CONTEXT_FIELD_ID, type = ElementType.AssignmentContext, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "text", strValue = "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nonnull
    public AssignmentContextInputElementValue assignmentContext;
}
