package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

/** Configuration of {@link ApprovalActionNodeV1}. */
@LayoutElementPOJOBinding(id = ApprovalActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class ApprovalActionNodeV1Config {

    public static final String CRITERIA_FIELD_ID = "criteria";
    public static final String CONTENT_MODE_FIELD_ID = "contentMode";
    public static final String DATA_CONTENT_FIELD_ID = "dataContent";
    public static final String CUSTOM_CONTENT_FIELD_ID = "customContent";
    public static final String ASSIGNMENT_CONTEXT_FIELD_ID = "assignmentContext";
    public static final String PREVIOUS_NODES_FIELD_ID = "previousNodes";

    /** Required criteria displayed when the task opens. */
    @InputElementPOJOBinding(id = CRITERIA_FIELD_ID, type = ElementType.RichTextInput,
            dynamicText = true,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Freigabekriterien"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Beschreiben Sie, was die zuständige Person für die Freigabe prüfen soll. Sie können dazu eine Checkliste verwenden."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String criteria;

    /** Specifies the review content. New nodes start with the history excerpt. Older configurations may omit the mode for the data view. */
    @InputElementPOJOBinding(id = CONTENT_MODE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Was soll zur Prüfung angezeigt werden?"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie, welche Informationen die zuständige Person zusätzlich zu den Freigabekriterien in der Aufgabe sieht."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String contentMode;

    /** UI definition used in data mode. Its fields can write to process data. Absent in other modes. */
    @InputElementPOJOBinding(id = DATA_CONTENT_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Ansicht für die Prüfung"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Gestalten Sie mit einer UI-Definition die Felder und Hinweise für die Prüfung. Angaben aus Feldern mit Datenschlüssel werden bei Freigabe und Ablehnung in die Vorgangsdaten übernommen."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public GroupLayoutElement dataContent;

    /** Text displayed in custom mode. Absent in other modes. */
    @InputElementPOJOBinding(id = CUSTOM_CONTENT_FIELD_ID, type = ElementType.RichTextInput,
            dynamicText = true,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Text für die Prüfung"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Beschreiben Sie die Inhalte, über die entschieden werden soll, zum Beispiel eine Prüfung in einem Fachsystem."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String customContent;

    /** Data keys of earlier elements to review. An empty selection skips flow control when finding the latest summary. */
    @InputElementPOJOBinding(id = PREVIOUS_NODES_FIELD_ID, type = ElementType.MultiCheckbox, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "combobox"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Zu prüfende Prozesselemente"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Ohne Auswahl zeigt die Aufgabe die jüngste verfügbare Zusammenfassung auf dem durchlaufenen Prozesspfad. "
                    + "Dabei überspringt Prosuna Elemente der Ablaufsteuerung. "
                    + "Wenn Sie Prozesselemente auswählen, erscheinen deren Zusammenfassungen in der Reihenfolge, in der die Schritte ausgeführt wurden.")
    })
    @Nullable
    public List<String> previousNodes;

    /** Responsible group used for task assignment and reassignment. Without a selection the task cannot be assigned. */
    @InputElementPOJOBinding(id = ASSIGNMENT_CONTEXT_FIELD_ID, type = ElementType.AssignmentContext, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "headline", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "text", strValue = "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. "
                    + "Die zuständige Person braucht am Vorgang die Berechtigungen „Vorgang anzeigen“ und „Aufgaben bearbeiten“."),
            @ElementPOJOBindingProperty(key = "placeholder", strValue = "Organisationseinheit, Team oder Mitarbeiter:in suchen"),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public AssignmentContextInputElementValue assignmentContext;
}
