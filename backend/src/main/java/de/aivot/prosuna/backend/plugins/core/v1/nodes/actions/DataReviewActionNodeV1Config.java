package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

/** Configuration of {@link DataReviewActionNodeV1}. */
@LayoutElementPOJOBinding(id = DataReviewActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class DataReviewActionNodeV1Config {
    public static final String REVIEW_GOAL_FIELD_ID = "reviewGoal";
    public static final String ASSIGNMENT_CONTEXT_FIELD_ID = "assignmentContext";
    public static final String DATA_DEFINITION_FIELD_ID = "dataDefinition";
    public static final String INTERNAL_INFORMATION_FIELD_ID = "internalInformation";
    public static final String PARTICIPANT_IDENTITY_ID_FIELD_ID = "participantIdentityId";
    public static final String EDITABLE_FIELDS_FIELD_ID = "editableFields";
    public static final String STAFF_CORRECTIONS_FIELD_ID = "staffCorrections";

    public static final String EDITABLE_FIELDS_MARKED = "marked";
    public static final String EDITABLE_FIELDS_ALL = "all";

    public static final String STAFF_CORRECTIONS_ACCEPT = "accept";
    public static final String STAFF_CORRECTIONS_AGREE = "agree";

    /** Displayed to staff only. */
    @InputElementPOJOBinding(id = REVIEW_GOAL_FIELD_ID, type = ElementType.RichTextInput,
            dynamicText = true,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Prüfziel"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Beschreiben Sie, worauf die zuständige Person bei der Prüfung achten soll. Beteiligte sehen diesen Text nicht."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String reviewGoal;

    /** Responsible group for every round. Without a selection the task cannot be assigned. */
    @InputElementPOJOBinding(id = ASSIGNMENT_CONTEXT_FIELD_ID, type = ElementType.AssignmentContext, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "headline", strValue = "Verantwortlicher Personenkreis"),
            @ElementPOJOBindingProperty(key = "text", strValue = "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. "
                    + "Nach einer Korrektur geht die Aufgabe möglichst an dieselbe Person zurück."),
            @ElementPOJOBindingProperty(key = "placeholder", strValue = "Organisationseinheit, Team oder Mitarbeiter:in suchen"),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public AssignmentContextInputElementValue assignmentContext;

    /** The reviewed data. Staff and participants see the same fields. */
    @InputElementPOJOBinding(id = DATA_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Zu prüfende Daten"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Gestalten Sie die Felder, die geprüft werden sollen, oder übernehmen Sie eine vorhandene UI-Struktur. "
                    + "Mitarbeiter:innen und Beteiligte sehen dieselben Felder. Inhalte in einer Zusammenfassung werden nur angezeigt und nicht bewertet."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public GroupLayoutElement dataDefinition;

    /** Read-only context for staff. Nothing is displayed if it is missing. */
    @InputElementPOJOBinding(id = INTERNAL_INFORMATION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Interne Zusatzinformationen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Zeigen Sie Mitarbeiter:innen bei Bedarf weitere Vorgangsdaten für die Prüfung an. Die Felder sind schreibgeschützt und für Beteiligte nicht sichtbar.")
    })
    @Nullable
    public GroupLayoutElement internalInformation;

    /** The only person or organization that corrects data. It must exist in the process instance before a correction is requested. */
    @InputElementPOJOBinding(id = PARTICIPANT_IDENTITY_ID_FIELD_ID, type = ElementType.ProcessIdentityIdInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Identität für Korrekturen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Identität des Vorgangs, die angeforderte Korrekturen vornimmt. Die Nachricht wird über deren hinterlegten Zustellweg versendet."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "requiresCommunication", boolValue = true)
    })
    @Nullable
    public String participantIdentityId;

    /** {@link #EDITABLE_FIELDS_MARKED} or {@link #EDITABLE_FIELDS_ALL}. A missing value means {@link #EDITABLE_FIELDS_MARKED}. */
    @InputElementPOJOBinding(id = EDITABLE_FIELDS_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Bearbeitung durch Beteiligte"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, welche Felder Beteiligte bei einer Korrektur ändern dürfen. Felder, die in der UI-Definition gesperrt sind, bleiben immer gesperrt."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String editableFields;

    /**
     * {@link #STAFF_CORRECTIONS_ACCEPT} or {@link #STAFF_CORRECTIONS_AGREE}. With the latter, staff cannot accept their
     * own corrections until the participant agreed to them. A missing value means {@link #STAFF_CORRECTIONS_ACCEPT}.
     */
    @InputElementPOJOBinding(id = STAFF_CORRECTIONS_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Korrekturen durch Mitarbeiter:innen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, ob Mitarbeiter:innen Angaben, die sie selbst korrigiert haben, direkt akzeptieren dürfen. "
                    + "Andernfalls werden die Korrekturen den Beteiligten vorgelegt. Stimmen diese zu, sind die Angaben geeint und Prosuna protokolliert die Einigung."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String staffCorrections;

    /**
     * The message sent with every correction request. In manual mode the reviewer edits the prepared message before
     * it is sent, so the Personenkreis of the manual content is not used.
     */
    @Nullable
    public SemiAutomaticMessageConfig.LayoutConfig messageConfig;

    boolean allowsAllFields() {
        return EDITABLE_FIELDS_ALL.equals(editableFields);
    }

    boolean requiresAgreement() {
        return STAFF_CORRECTIONS_AGREE.equals(staffCorrections);
    }
}
