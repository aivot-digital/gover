package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.AssignmentContextPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.AssignmentPurpose;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.uiPresets.RecipientIdentityConfig;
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

    /** The reviewed data. Staff and participants see the same fields. */
    @InputElementPOJOBinding(id = DATA_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Zu prüfende Daten"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie die zu prüfenden Daten fest. Sowohl Mitarbeiter:innen als auch Beteiligte sehen diese Daten."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public GroupLayoutElement dataDefinition;

    /** Context that only staff see and, unless the UI definition prevents it, edit. Nothing is displayed if it is missing. */
    @InputElementPOJOBinding(id = INTERNAL_INFORMATION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Interne Zusatzinformationen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie Daten für die Prüfung fest, welche ausschließlich durch Mitarbeiter:innen einsehbar sind. Beteiligte können diese Daten nicht einsehen.")
    })
    @Nullable
    public GroupLayoutElement internalInformation;

    /** A missing mode in older process definitions means an existing identity. */
    @InputElementPOJOBinding(id = RecipientIdentityConfig.MODE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Person oder Organisation für Korrekturen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie eine im Vorgang vorhandene Identität oder laden Sie mit der ersten Korrekturanforderung eine neue Person oder Organisation per E-Mail ein."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String recipientMode;

    /**
     * The only person or organization that corrects data in the mode for an existing identity. It must exist in the
     * process instance before a correction is requested.
     */
    @InputElementPOJOBinding(id = PARTICIPANT_IDENTITY_ID_FIELD_ID, type = ElementType.ProcessIdentityIdInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Identität für Korrekturen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Identität des Vorgangs aus, an die die Korrekturaufforderung versendet werden soll. Prosuna verwendet deren hinterlegten Zustellweg."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "requiresCommunication", boolValue = true)
    })
    @Nullable
    public String participantIdentityId;

    /** The only person or organization that corrects data in the mode for a new one. */
    @Nullable
    public RecipientIdentityConfig.NewRecipient newRecipient;

    /**
     * {@link #STAFF_CORRECTIONS_ACCEPT} or {@link #STAFF_CORRECTIONS_AGREE}. With the latter, staff cannot accept their
     * own corrections until the participant agreed to them. A missing value means {@link #STAFF_CORRECTIONS_ACCEPT}.
     */
    @InputElementPOJOBinding(id = STAFF_CORRECTIONS_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Zustimmung der Beteiligten"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, ob Mitarbeiter:innen selbst korrigierte Angaben direkt akzeptieren dürfen oder zuvor die Zustimmung der Beteiligten einholen müssen. "
                    + "Prosuna protokolliert die Einigung."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String staffCorrections;

    /** {@link #EDITABLE_FIELDS_MARKED} or {@link #EDITABLE_FIELDS_ALL}. A missing value means {@link #EDITABLE_FIELDS_MARKED}. */
    @InputElementPOJOBinding(id = EDITABLE_FIELDS_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Bearbeitbare Felder"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, welche Felder Beteiligte bei einer angeforderten Korrektur ändern dürfen. In der UI-Definition gesperrte Felder bleiben gesperrt."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String editableFields;

    /**
     * The message sent with every correction request. In manual mode the reviewer edits the prepared message before
     * it is sent, so the Personenkreis of the manual content is not used.
     */
    @Nullable
    public SemiAutomaticMessageConfig.LayoutConfig messageConfig;

    /** Responsible group for every round. Without a selection the task cannot be assigned. */
    @AssignmentContextPOJOBinding(id = ASSIGNMENT_CONTEXT_FIELD_ID, purpose = AssignmentPurpose.Approval)
    @Nullable
    public AssignmentContextInputElementValue assignmentContext;

    boolean allowsAllFields() {
        return EDITABLE_FIELDS_ALL.equals(editableFields);
    }

    boolean requiresAgreement() {
        return STAFF_CORRECTIONS_AGREE.equals(staffCorrections);
    }
}
