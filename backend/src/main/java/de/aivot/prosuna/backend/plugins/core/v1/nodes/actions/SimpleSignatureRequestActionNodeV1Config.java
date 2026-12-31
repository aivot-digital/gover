package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.elements.uiPresets.RecipientIdentityConfig;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

@LayoutElementPOJOBinding(id = SimpleSignatureRequestActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class SimpleSignatureRequestActionNodeV1Config {
    public static final String ATTACHMENT_SETS_FIELD_ID = "attachmentSetDataKeys";
    public static final String RECIPIENTS_FIELD_ID = "recipients";
    public static final String SUCCESS_HINT_FIELD_ID = "successHint";

    /** Anlagensätze whose current files are presented for signing. An empty or missing selection prevents dispatch. */
    @Nullable
    @InputElementPOJOBinding(id = ATTACHMENT_SETS_FIELD_ID, type = ElementType.ProcessInstanceAttachmentSetSelect, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Anlagensätze"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Prosuna legt alle Dokumente aus den ausgewählten Anlagensätzen zur Unterzeichnung vor."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    public List<String> attachmentSetDataKeys;

    /** Existing identities and new recipients are invited in this order. A missing or empty list prevents dispatch. */
    @Nullable
    public List<Recipient> recipients;

    /** Dispatch mode, message templates and staff assignment for review. A missing group prevents dispatch. */
    @Nullable
    public SemiAutomaticMessageConfig.LayoutConfig messageConfig;

    /** Additional text for every successful signer. A missing or blank value leaves only the standard receipt. */
    @Nullable
    @InputElementPOJOBinding(id = SUCCESS_HINT_FIELD_ID, type = ElementType.RichTextInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Hinweis nach erfolgreicher Signatur"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Der Hinweis erscheint nach jeder erfassten Signatur unter der Bestätigung.")
    })
    public String successHint;

    @ReplicatingContainerLayoutElementElementPOJOBinding(id = RECIPIENTS_FIELD_ID, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Identitäten der Unterzeichnenden"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, wer unterzeichnen soll. Prosuna versendet die Anfragen einzeln in der angegebenen Reihenfolge."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "headlineTemplate", strValue = "#. Identität"),
            @ElementPOJOBindingProperty(key = "addLabel", strValue = "Identität hinzufügen"),
            @ElementPOJOBindingProperty(key = "removeLabel", strValue = "Identität entfernen"),
            @ElementPOJOBindingProperty(key = "sortable", boolValue = true)
    })
    public static class Recipient {
        public static final String IDENTITY_ID_FIELD_ID = "identityId";

        /** Existing identity or new recipient. Rows saved before this choice existed have no mode and keep their identity. */
        @Nullable
        @InputElementPOJOBinding(id = RecipientIdentityConfig.MODE_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
                @ElementPOJOBindingProperty(key = "label", strValue = "Unterzeichnende Person oder Organisation"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie eine im Vorgang vorhandene Identität oder laden Sie eine neue Person oder Organisation per E-Mail ein."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String recipientMode;

        /** Existing process identity to invite through its stored communication channel. A missing identity prevents dispatch. */
        @Nullable
        @InputElementPOJOBinding(id = IDENTITY_ID_FIELD_ID, type = ElementType.ProcessIdentityIdInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Identität der unterzeichnenden Person"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "requiresCommunication", boolValue = true),
                @ElementPOJOBindingProperty(key = "uniqueAcrossRows", boolValue = true)
        })
        public String identityId;

        /** Invitation address and required identity of a new recipient. Ignored for an existing identity. */
        @Nullable
        public RecipientIdentityConfig.NewRecipient newRecipient;
    }
}
