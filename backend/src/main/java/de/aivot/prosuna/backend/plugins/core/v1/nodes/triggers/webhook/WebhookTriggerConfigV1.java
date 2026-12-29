package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nullable;

import java.util.List;

@LayoutElementPOJOBinding(id = WebhookTriggerNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class WebhookTriggerConfigV1 {
    // The basic slug for this webhook node
    public static final String SLUG_CONFIG_KEY = "slug";

    // The allowed request method for this node
    public static final String REQUEST_METHOD_CONFIG_KEY = "request_method";
    public static final String REQUEST_METHOD_OPTION_GET = "GET";
    public static final String REQUEST_METHOD_OPTION_POST = "POST";
    public static final String REQUEST_METHOD_OPTION_PUT = "PUT";
    public static final String REQUEST_METHOD_OPTION_PATCH = "PATCH";
    public static final String REQUEST_METHOD_OPTION_DELETE = "DELETE";

    // Flag if authentication is required
    public static final String AUTH_REQUIRED_CONFIG_KEY = "auth_required";
    // Authentication configuration group
    public static final String AUTH_CONFIG_GROUP_ID = "auth_config";
    public static final String AUTH_METHOD_CONFIG_KEY = "auth_method";
    // Options for authentication method
    public static final String AUTH_METHOD_OPTION_BASIC = "basic";
    public static final String AUTH_METHOD_OPTION_BEARER = "bearer";
    public static final String AUTH_METHOD_OPTION_QUERY_PARAM = "query_param";
    // Basic auth credentials
    public static final String AUTH_USERNAME_CONFIG_KEY = "auth_username";
    // Plain-text password of webhooks configured before stored secrets; only read while no secret is selected
    public static final String AUTH_PASSWORD_CONFIG_KEY = "auth_password";
    public static final String AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY = "auth_password_secret_key";
    // Token passed as query parameter or bearer token; the plain-text field is legacy like the password
    public static final String AUTH_TOKEN_CONFIG_KEY = "auth_token";
    public static final String AUTH_TOKEN_SECRET_KEY_CONFIG_KEY = "auth_token_secret_key";

    // Additional request body configuration group
    public static final String REQUEST_BODY_CONFIG_GROUP_ID = "request_body_config";
    // Request body type
    public static final String REQUEST_BODY_TYPE_CONFIG_KEY = "request_body_type";
    // Options for request body type
    public static final String REQUEST_BODY_TYPE_OPTION_JSON = "json";
    public static final String REQUEST_BODY_TYPE_OPTION_FORM = "form";
    public static final String REQUEST_BODY_TYPE_OPTION_XML = "xml";

    // Optional validation of the received data
    public static final String SCHEMA_CHECK_CONFIG_KEY = "schema_check";
    public static final String JSON_SCHEMA_CONFIG_KEY = "json_schema";
    public static final String XML_SCHEMA_CONFIG_KEY = "xml_schema";
    // Multipart fields whose files are offered as attachment sets
    public static final String FILE_FIELDS_CONFIG_KEY = "file_fields";
    // How the received data is taken over
    public static final String DATA_TRANSFER_CONFIG_KEY = "data_transfer";
    public static final String DATA_TRANSFER_OPTION_AUTOMATIC = "automatic";
    public static final String DATA_TRANSFER_OPTION_LOW_CODE = "low_code";
    public static final String TRANSFORM_CODE_CONFIG_KEY = "transform_code";

    // Flag to copy data to process data
    public static final String COPY_TO_PROCESS_DATA_CONFIG_KEY = "copy_to_process_data";

    @Nullable
    @InputElementPOJOBinding(id = REQUEST_METHOD_CONFIG_KEY, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "HTTP-Methode"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie dieselbe HTTP-Methode, die das aufrufende System verwendet."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
    })
    public String requestMethod = REQUEST_METHOD_OPTION_POST;

    @Nullable
    public WebhookRequestBodyConfig requestBodyConfig;

    @Nullable
    @InputElementPOJOBinding(id = SLUG_CONFIG_KEY, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "URL-Segment des Webhooks"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Legt den Namen dieses Webhooks innerhalb der Adresse fest. Die vollständige Adresse hängt von HTTP-Methode und Datenformat ab; Sie können sie am Feld kopieren."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "destinationKey", strValue = WebhookTriggerConfigV1.SLUG_CONFIG_KEY),
    })
    public String slug = "";

    @Nullable
    @InputElementPOJOBinding(id = AUTH_REQUIRED_CONFIG_KEY, type = ElementType.Checkbox, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Authentifizierung erforderlich"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Nur Aufrufe mit den hier hinterlegten Zugangsdaten können einen Vorgang starten. Ohne diese Option sind Aufrufe ohne Zugangsdaten möglich."),
            @ElementPOJOBindingProperty(key = "variant", strValue = "switch"),
    })
    public Boolean authRequired = false;

    @Nullable
    public WebhookConfigAuth authConfig;

    /**
     * Plain-text password of webhooks configured before stored secrets were available. Published versions keep
     * working with it while no secret is selected; publishing a new version requires it to be cleared. It is kept
     * outside of {@link #authConfig}, so it can also be cleared while the authentication is switched off.
     */
    @Nullable
    @InputElementPOJOBinding(id = AUTH_PASSWORD_CONFIG_KEY, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Bisheriges Passwort im Klartext"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Dieser Wert ist ungeschützt in der Konfiguration gespeichert. Leeren Sie dieses Feld. Wenn der Webhook das Passwort weiterhin benötigt, hinterlegen Sie es vorher als Geheimnis und wählen Sie es unter „Passwort“ aus."),
    })
    public String authPassword;

    /**
     * Plain-text token of webhooks configured before stored secrets were available; handled like
     * {@link #authPassword}.
     */
    @Nullable
    @InputElementPOJOBinding(id = AUTH_TOKEN_CONFIG_KEY, type = ElementType.Text, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Bisheriges Token im Klartext"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Dieser Wert ist ungeschützt in der Konfiguration gespeichert. Leeren Sie dieses Feld. Wenn der Webhook das Token weiterhin benötigt, hinterlegen Sie es vorher als Geheimnis und wählen Sie es unter „Token“ aus."),
    })
    public String authToken;

    @LayoutElementPOJOBinding(id = AUTH_CONFIG_GROUP_ID, type = ElementType.GroupLayout)
    public static class WebhookConfigAuth {
        @Nullable
        @InputElementPOJOBinding(id = AUTH_METHOD_CONFIG_KEY, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Authentifizierungsmethode"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, wie das andere System die Zugangsdaten mitsendet."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String authMethod;

        @Nullable
        @InputElementPOJOBinding(id = AUTH_USERNAME_CONFIG_KEY, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Benutzername"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Der für diesen Webhook vereinbarte Benutzername für Basic Auth."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String authUsername;

        /** Key of the stored secret with the Basic Auth password. It takes precedence over {@link WebhookTriggerConfigV1#authPassword}. */
        @Nullable
        @InputElementPOJOBinding(id = AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY, type = ElementType.SecretSelectInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Passwort"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie das gespeicherte Geheimnis mit dem für diesen Webhook vereinbarten Passwort für Basic Auth."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String authPasswordSecretKey;

        /** Key of the stored secret with the token. It takes precedence over {@link WebhookTriggerConfigV1#authToken}. */
        @Nullable
        @InputElementPOJOBinding(id = AUTH_TOKEN_SECRET_KEY_CONFIG_KEY, type = ElementType.SecretSelectInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Token"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie das gespeicherte Geheimnis mit dem Token. Das aufrufende System muss diesen Wert je nach Methode im URL-Parameter „token“ oder im Header „Authorization: Bearer …“ mitsenden."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String authTokenSecretKey;
    }

    @LayoutElementPOJOBinding(id = REQUEST_BODY_CONFIG_GROUP_ID, type = ElementType.GroupLayout)
    public static class WebhookRequestBodyConfig {
        @Nullable
        @InputElementPOJOBinding(id = REQUEST_BODY_TYPE_CONFIG_KEY, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Datenformat"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie das Format, in dem das andere System die Daten überträgt. Die kopierte Webhook-Adresse enthält den passenden Zusatz."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String requestBodyType;

        @Nullable
        @InputElementPOJOBinding(id = SCHEMA_CHECK_CONFIG_KEY, type = ElementType.Checkbox, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Schema zur Prüfung verwenden"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Prüft die empfangenen Daten vor dem Anlegen des Vorgangs: JSON mit einem JSON-Schema, XML mit einem XSD-Schema."),
                @ElementPOJOBindingProperty(key = "variant", strValue = "switch"),
        })
        public Boolean schemaCheck;

        @Nullable
        @InputElementPOJOBinding(id = JSON_SCHEMA_CONFIG_KEY, type = ElementType.CodeInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "JSON-Schema zur Prüfung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Aufrufe, deren Daten nicht dem Schema entsprechen, werden mit HTTP 400 und den gefundenen Abweichungen abgelehnt; es wird kein Vorgang angelegt. Werden die Daten unverändert in die Vorgangsdaten übernommen, bietet Prosuna die im Schema beschriebenen Felder in nachfolgenden Prozesselementen an."),
                @ElementPOJOBindingProperty(key = "language", strValue = "json"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String jsonSchema;

        @Nullable
        @InputElementPOJOBinding(id = XML_SCHEMA_CONFIG_KEY, type = ElementType.CodeInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "XSD-Schema zur Prüfung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Aufrufe, deren Daten nicht dem Schema entsprechen, werden mit HTTP 400 und den gefundenen Abweichungen abgelehnt; es wird kein Vorgang angelegt. Das Schema muss vollständig sein, eingebundene oder importierte Dateien werden nicht geladen. Werden die Daten unverändert in die Vorgangsdaten übernommen, bietet Prosuna die im Schema beschriebenen Elemente und Attribute in nachfolgenden Prozesselementen an."),
                @ElementPOJOBindingProperty(key = "language", strValue = "xml"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String xmlSchema;

        @Nullable
        @InputElementPOJOBinding(id = FILE_FIELDS_CONFIG_KEY, type = ElementType.ChipInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Dateifelder"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die Namen der Multipart-Felder für Datei-Uploads an, zum Beispiel „nachweise“. Die Anlagensätze dieser Felder stehen in nachfolgenden Prozesselementen zur Auswahl. Dateien aus nicht angegebenen Feldern werden ebenfalls gespeichert; ihre Anlagensätze stehen dort jedoch nicht zur Auswahl."),
        })
        public List<String> fileFields;

        @Nullable
        @InputElementPOJOBinding(id = DATA_TRANSFER_CONFIG_KEY, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Datenübernahme"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "„Unverändert übernehmen“ stellt die empfangenen Werte so bereit, wie sie im Anfrageinhalt stehen. „Mit Low-Code umwandeln“ gibt sie vor dem Anlegen des Vorgangs an eine JavaScript-Funktion; deren Ergebnis wird übernommen. Schlägt die Umwandlung fehl, wird der Aufruf mit HTTP 422 abgelehnt und kein Vorgang angelegt."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String dataTransfer = DATA_TRANSFER_OPTION_AUTOMATIC;

        @Nullable
        @InputElementPOJOBinding(id = TRANSFORM_CODE_CONFIG_KEY, type = ElementType.CodeInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "JavaScript-Code zur Umwandlung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Die empfangenen Werte stehen als „payload“ bereit, die Anfragedetails als „request“ mit „method“, „headers“ und „queryParameters“. Der Code muss ein Objekt ergeben, zum Beispiel ({ name: payload.vorname + ' ' + payload.nachname }). Das Ergebnis steht in den Elementdaten unter „Umgewandelte Daten“ bereit."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
        })
        public String transformCode;

        @Nullable
        @InputElementPOJOBinding(id = COPY_TO_PROCESS_DATA_CONFIG_KEY, type = ElementType.Checkbox, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Daten in Vorgangsdaten übernehmen"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Übernimmt die Werte aus dem Anfrageinhalt zusätzlich in die Vorgangsdaten, bei der Umwandlung mit Low-Code das Ergebnis der Funktion. Ohne diese Option bleiben die Vorgangsdaten leer; die Werte stehen weiterhin in den Elementdaten bereit."),
                @ElementPOJOBindingProperty(key = "variant", strValue = "switch"),
        })
        public Boolean copyToProcessData;

        // Nodes created before the option existed have no value and keep taking the data over unchanged.
        boolean usesLowCode() {
            return DATA_TRANSFER_OPTION_LOW_CODE.equals(dataTransfer);
        }

        // A schema stays stored when the check is switched off, but only applies while it is switched on.
        boolean checksJsonSchema() {
            return Boolean.TRUE.equals(schemaCheck)
                    && REQUEST_BODY_TYPE_OPTION_JSON.equals(requestBodyType)
                    && StringUtils.isNotNullOrEmpty(jsonSchema);
        }

        boolean checksXmlSchema() {
            return Boolean.TRUE.equals(schemaCheck)
                    && REQUEST_BODY_TYPE_OPTION_XML.equals(requestBodyType)
                    && StringUtils.isNotNullOrEmpty(xmlSchema);
        }
    }
}
