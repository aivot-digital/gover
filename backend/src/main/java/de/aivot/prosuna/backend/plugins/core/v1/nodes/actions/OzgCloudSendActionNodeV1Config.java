package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import java.util.List;

/** Configuration of {@link OzgCloudSendActionNodeV1}. */
@LayoutElementPOJOBinding(id = OzgCloudSendActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class OzgCloudSendActionNodeV1Config {
    public static final String ENDPOINT_FIELD_ID = "endpoint";
    public static final String RESPONSIBLE_UNIT_ID_FIELD_ID = "responsibleUnitId";
    public static final String DATA_DEFINITION_FIELD_ID = "dataDefinition";
    public static final String IDENTITY_ID_FIELD_ID = "identityId";
    public static final String ATTACHMENT_SET_DATA_KEYS_FIELD_ID = "attachmentSetDataKeys";

    /** Receiving system. It is literal-only so that process data cannot redirect the transfer. */
    @InputElementPOJOBinding(id = ENDPOINT_FIELD_ID, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Adresse der OZG-Cloud (URL)"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die vollständige Adresse an, unter der die OZG-Cloud Daten entgegennimmt, zum Beispiel https://ozg-cloud.example.org/antrag."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String endpoint;

    /** „OrganisationsEinheitID“ of the receiving unit in OZG-Cloud. A blank runtime value fails the task. */
    @InputElementPOJOBinding(id = RESPONSIBLE_UNIT_ID_FIELD_ID, type = ElementType.Text,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Zuständige Stelle"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die „OrganisationsEinheitID“ der zuständigen Stelle an, wie sie in der OZG-Cloud hinterlegt ist."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String responsibleUnitId;

    /** Structure of the transmitted data. The fields read their values from the process data. */
    @InputElementPOJOBinding(id = DATA_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Zu übertragende Daten"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie mit einer UI-Definition fest, welche Angaben in welcher Gliederung übertragen werden, oder übernehmen Sie eine vorhandene UI-Struktur. "
                    + "Der Datenschlüssel eines Feldes bestimmt, welcher Wert aus den Vorgangsdaten gesendet wird."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public GroupLayoutElement dataDefinition;

    /** Identity whose service account is transmitted. Without it, the data is sent without a mailbox. */
    @InputElementPOJOBinding(id = IDENTITY_ID_FIELD_ID, type = ElementType.ProcessIdentityIdInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Identität für das Postfach"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Optional. Wählen Sie die Identität aus, deren Postfach die OZG-Cloud für Rückmeldungen erhält. "
                    + "Übertragen werden Postfächer der BayernID und des Servicekontos Schleswig-Holstein.")
    })
    @Nullable
    public String identityId;

    /** Attachment sets sent in addition to the files in upload fields of {@link #dataDefinition}. */
    @InputElementPOJOBinding(id = ATTACHMENT_SET_DATA_KEYS_FIELD_ID, type = ElementType.ProcessInstanceAttachmentSetSelect, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Weitere Anlagensätze"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Optional. Wählen Sie Anlagensätze aus, deren Anlagen zusätzlich übertragen werden. Dateien aus Anlagen-Feldern der UI-Definition werden immer übertragen.")
    })
    @Nullable
    public List<String> attachmentSetDataKeys;
}
