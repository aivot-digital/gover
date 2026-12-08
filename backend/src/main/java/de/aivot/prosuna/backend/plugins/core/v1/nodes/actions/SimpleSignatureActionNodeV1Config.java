package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

@LayoutElementPOJOBinding(id = SimpleSignatureActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class SimpleSignatureActionNodeV1Config {
    public static final String ATTACHMENT_SETS_FIELD_ID = "attachmentSetDataKeys";
    public static final String ASSIGNMENT_CONTEXT_FIELD_ID = "assignmentContext";

    /** Anlagensätze whose current files are presented for signing. An empty or missing selection prevents assignment. */
    @Nullable
    @InputElementPOJOBinding(id = ATTACHMENT_SETS_FIELD_ID, type = ElementType.ProcessInstanceAttachmentSetSelect, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Anlagensätze"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Prosuna legt alle Dokumente aus den ausgewählten Anlagensätzen zur Unterzeichnung vor."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public List<String> attachmentSetDataKeys;

    /** Eligible staff for the task assignment. A missing assignment context prevents execution. */
    @Nullable
    @InputElementPOJOBinding(id = ASSIGNMENT_CONTEXT_FIELD_ID, type = ElementType.AssignmentContext, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "text", strValue = "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen für die Aufgabe aus."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public Object assignmentContext;
}
