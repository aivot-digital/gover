package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

/** Configuration of {@link OzgCloudSendActionNodeV1}. */
@LayoutElementPOJOBinding(id = OzgCloudSendActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class OzgCloudSendActionNodeV1Config {
    public static final String ENDPOINT_FIELD_ID = "endpoint";
    public static final String RESPONSIBLE_UNIT_ID_FIELD_ID = "responsibleUnitId";
    public static final String DATA_DEFINITION_FIELD_ID = "dataDefinition";
    public static final String ATTACHMENT_SET_DATA_KEYS_FIELD_ID = "attachmentSetDataKeys";
    public static final String IDENTITY_ID_FIELD_ID = "identityId";
    public static final String TRANSMIT_APPLICANT_FIELD_ID = "transmitApplicant";
    public static final String APPLICANT_GROUP_ID = "applicant";
    public static final String APPLICANT_TYPE_FIELD_ID = "applicantType";
    public static final String APPLICANT_TYPE_OPTION_PERSON = "person";
    public static final String APPLICANT_TYPE_OPTION_ORGANIZATION = "organization";
    public static final String APPLICANT_PERSON_GROUP_ID = "applicantPerson";
    public static final String APPLICANT_ORGANIZATION_GROUP_ID = "applicantOrganization";

    /** Receiving system. A missing or incomplete runtime address fails the task before anything is sent. */
    @InputElementPOJOBinding(id = ENDPOINT_FIELD_ID, type = ElementType.Text,
            allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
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
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, welche Daten an die OZG-Cloud übertragen werden. Eingabeelemente mit Datenschlüssel erhalten den entsprechenden Wert aus den Vorgangsdaten. "
                    + "Aus der UI-Definition wird zusätzlich ein PDF generiert, welches mit übertragen wird."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public GroupLayoutElement dataDefinition;

    /** Attachment sets sent in addition to the files in upload fields of {@link #dataDefinition}. */
    @InputElementPOJOBinding(id = ATTACHMENT_SET_DATA_KEYS_FIELD_ID, type = ElementType.ProcessInstanceAttachmentSetSelect, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Weitere Anlagensätze"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie Anlagensätze aus, welche zusätzlich zu den zu übertragenden Daten an die OZG-Cloud gesendet werden.")
    })
    @Nullable
    public List<String> attachmentSetDataKeys;

    /** Identity whose service account is transmitted. Without it, the data is sent without a mailbox. */
    @InputElementPOJOBinding(id = IDENTITY_ID_FIELD_ID, type = ElementType.ProcessIdentityIdInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Identität für das Postfach"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Identität aus, deren Postfach an die OZG-Cloud übertragen wird. "
                    + "Es werden ausschließlich Postfächer der BundID, BayernID und des Servicekontos Schleswig-Holstein übertragen.")
    })
    @Nullable
    public String identityId;

    /** Shows {@link #applicant}. Without it, OZG-Cloud receives no applicant. */
    @InputElementPOJOBinding(id = TRANSMIT_APPLICANT_FIELD_ID, type = ElementType.Checkbox, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Antragstellende Person oder Organisation strukturiert übertragen"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Die OZG-Cloud zeigt die zugeordneten Angaben dann als Daten der antragstellenden Person oder Organisation an. Leere Angaben werden ausgelassen."),
            @ElementPOJOBindingProperty(key = "variant", strValue = "switch")
    })
    @Nullable
    public Boolean transmitApplicant;

    @Nonnull
    public Applicant applicant = new Applicant();

    /** The type decides which of the two groups is shown and transmitted. Their fields are usually variables. */
    @LayoutElementPOJOBinding(id = APPLICANT_GROUP_ID, type = ElementType.GroupLayout)
    public static class Applicant {
        @InputElementPOJOBinding(id = APPLICANT_TYPE_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
                @ElementPOJOBindingProperty(key = "label", strValue = "Antragstellung durch"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Die Auswahl bestimmt, welche Angaben Sie zuordnen können und wie die OZG-Cloud sie anzeigt."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        @Nullable
        public String type;

        @Nonnull
        public PrivatePerson person = new PrivatePerson();

        @Nonnull
        public Organization organization = new Organization();
    }

    /** Private person as applicant. Every field is optional. */
    @LayoutElementPOJOBinding(id = APPLICANT_PERSON_GROUP_ID, type = ElementType.GroupLayout)
    public static class PrivatePerson {
        @InputElementPOJOBinding(id = "applicantPersonSalutation", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Anrede")
        })
        @Nullable
        public String salutation;

        @InputElementPOJOBinding(id = "applicantPersonFirstName", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Vorname")
        })
        @Nullable
        public String firstName;

        @InputElementPOJOBinding(id = "applicantPersonLastName", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Nachname")
        })
        @Nullable
        public String lastName;

        @InputElementPOJOBinding(id = "applicantPersonBirthName", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Geburtsname")
        })
        @Nullable
        public String birthName;

        @InputElementPOJOBinding(id = "applicantPersonBirthDate", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Geburtsdatum")
        })
        @Nullable
        public String birthDate;

        @InputElementPOJOBinding(id = "applicantPersonBirthPlace", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Geburtsort")
        })
        @Nullable
        public String birthPlace;

        @InputElementPOJOBinding(id = "applicantPersonEmail", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "E-Mail-Adresse")
        })
        @Nullable
        public String email;

        @InputElementPOJOBinding(id = "applicantPersonPhone", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Telefonnummer")
        })
        @Nullable
        public String phone;

        @InputElementPOJOBinding(id = "applicantPersonStreet", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Straße")
        })
        @Nullable
        public String street;

        @InputElementPOJOBinding(id = "applicantPersonHouseNumber", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Hausnummer")
        })
        @Nullable
        public String houseNumber;

        @InputElementPOJOBinding(id = "applicantPersonPostalCode", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Postleitzahl")
        })
        @Nullable
        public String postalCode;

        @InputElementPOJOBinding(id = "applicantPersonCity", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Ort")
        })
        @Nullable
        public String city;
    }

    /** Organization as applicant with its address and a contact person. A blank runtime name fails the task. */
    @LayoutElementPOJOBinding(id = APPLICANT_ORGANIZATION_GROUP_ID, type = ElementType.GroupLayout)
    public static class Organization {
        @InputElementPOJOBinding(id = "applicantOrganizationName", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Name der Organisation"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        @Nullable
        public String name;

        @InputElementPOJOBinding(id = "applicantOrganizationStreet", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Straße")
        })
        @Nullable
        public String street;

        @InputElementPOJOBinding(id = "applicantOrganizationHouseNumber", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Hausnummer")
        })
        @Nullable
        public String houseNumber;

        @InputElementPOJOBinding(id = "applicantOrganizationPostalCode", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Postleitzahl")
        })
        @Nullable
        public String postalCode;

        @InputElementPOJOBinding(id = "applicantOrganizationCity", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Ort")
        })
        @Nullable
        public String city;

        @InputElementPOJOBinding(id = "applicantOrganizationSalutation", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Anrede")
        })
        @Nullable
        public String salutation;

        @InputElementPOJOBinding(id = "applicantOrganizationFirstName", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Vorname")
        })
        @Nullable
        public String firstName;

        @InputElementPOJOBinding(id = "applicantOrganizationLastName", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Nachname")
        })
        @Nullable
        public String lastName;

        @InputElementPOJOBinding(id = "applicantOrganizationEmail", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "E-Mail-Adresse")
        })
        @Nullable
        public String email;

        @InputElementPOJOBinding(id = "applicantOrganizationPhone", type = ElementType.Text,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode}, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Telefonnummer")
        })
        @Nullable
        public String phone;
    }
}
