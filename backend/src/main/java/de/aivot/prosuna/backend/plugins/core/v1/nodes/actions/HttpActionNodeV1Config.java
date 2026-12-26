package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;

import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.ReplicatingContainerLayoutElementElementPOJOBinding;
import de.aivot.prosuna.backend.enums.ElementType;

import java.util.*;

@LayoutElementPOJOBinding(id = HttpActionNodeV1Config.HTTP_CONFIG, type = ElementType.ConfigLayout)
public class HttpActionNodeV1Config {
    public static final String HTTP_CONFIG = "config";
    
    public static final String HTTP_METHOD_OPT_GET = "GET";
    public static final String HTTP_METHOD_OPT_POST = "POST";
    public static final String HTTP_METHOD_OPT_PUT = "PUT";
    public static final String HTTP_METHOD_OPT_PATCH = "PATCH";
    public static final String HTTP_METHOD_OPT_DELETE = "DELETE";
    public static final String HTTP_METHOD_FIELD_ID = "httpMethod";
    @InputElementPOJOBinding(id = HTTP_METHOD_FIELD_ID , type = ElementType.Select, properties = {})
    public String httpMethod;
    
    public static final String URL_FIELD_ID = "url";
    @InputElementPOJOBinding(id = URL_FIELD_ID , type = ElementType.Text, properties = {})
    public String url;
    
    public static final String QUERY_PARAMETERS_FIELD_ID = "queryParameters";
    /** Rows with {@code name} and {@code value}; the node encodes both and appends them to the URL's query. */
    @InputElementPOJOBinding(id = QUERY_PARAMETERS_FIELD_ID , type = ElementType.Table, properties = {})
    public List<Map<String, Object>> queryParameters;
    
    public static final String AUTH_METHOD_OPT_BASIC_NUTZERNAME_UND_PASSWORT = "basic";
    public static final String AUTH_METHOD_OPT_BEARER_HEADERTOKEN = "bearer";
    public static final String AUTH_METHOD_OPT_BEARER_GEHEIMNIS = "bearerSecret";
    public static final String AUTH_METHOD_FIELD_ID = "authMethod";
    @InputElementPOJOBinding(id = AUTH_METHOD_FIELD_ID , type = ElementType.Select, properties = {})
    public String authMethod;
    
    public static final String BASIC_AUTH_CONFIG = "gp_nuIGFl68sm";
    @LayoutElementPOJOBinding(id = BASIC_AUTH_CONFIG, type = ElementType.GroupLayout)
    public static class BasicAuthConfig {
        public static final String USERNAME_FIELD_ID = "username";
        @InputElementPOJOBinding(id = USERNAME_FIELD_ID , type = ElementType.Text, properties = {})
        public String username;
        
        public static final String PASSWORD_SECRET_KEY_FIELD_ID = "passwordSecretKey";
        @InputElementPOJOBinding(id = PASSWORD_SECRET_KEY_FIELD_ID , type = ElementType.SecretSelectInput, properties = {})
        public String passwordSecretKey;
        
    }
    public BasicAuthConfig basicAuthConfig;
    
    public static final String BEARER_AUTH_CONFIG = "gp_335S8aTN0c";
    @LayoutElementPOJOBinding(id = BEARER_AUTH_CONFIG, type = ElementType.GroupLayout)
    public static class BearerAuthConfig {
        public static final String BEARER_TOKEN_FIELD_ID = "bearerToken";
        @InputElementPOJOBinding(id = BEARER_TOKEN_FIELD_ID , type = ElementType.Text, properties = {})
        public String bearerToken;
        
    }
    public BearerAuthConfig bearerAuthConfig;
    
    public static final String BEARER_SECRET_AUTH_CONFIG = "gp_Ktw4ZrB7qe";
    @LayoutElementPOJOBinding(id = BEARER_SECRET_AUTH_CONFIG, type = ElementType.GroupLayout)
    public static class BearerSecretAuthConfig {
        public static final String BEARER_TOKEN_SECRET_KEY_FIELD_ID = "bearerTokenSecretKey";
        /** Key of the stored secret that holds the token without the word "Bearer". */
        @InputElementPOJOBinding(id = BEARER_TOKEN_SECRET_KEY_FIELD_ID , type = ElementType.SecretSelectInput, properties = {})
        public String bearerTokenSecretKey;
        
    }
    public BearerSecretAuthConfig bearerSecretAuthConfig;
    
    public static final String CLIENT_CERTIFICATE_ASSET_KEY_FIELD_ID = "clientCertificateAssetKey";
    /** Key of a private asset with a PKCS#12 file or a PEM certificate for mutual TLS. Without a value, Prosuna sends no client certificate. */
    @InputElementPOJOBinding(id = CLIENT_CERTIFICATE_ASSET_KEY_FIELD_ID , type = ElementType.AssetSelectInput, properties = {})
    public String clientCertificateAssetKey;
    
    public static final String CLIENT_CERTIFICATE_SECRET_KEY_FIELD_ID = "clientCertificateSecretKey";
    /** Key of the stored secret with the password of a PKCS#12 file or the PEM private key of a PEM certificate. A PKCS#12 file without it is read without a password. */
    @InputElementPOJOBinding(id = CLIENT_CERTIFICATE_SECRET_KEY_FIELD_ID , type = ElementType.SecretSelectInput, properties = {})
    public String clientCertificateSecretKey;
    
    public static final String REQUEST_DATA = "gp_1QrsEeDLfv";
    @LayoutElementPOJOBinding(id = REQUEST_DATA, type = ElementType.GroupLayout)
    public static class RequestData {
        public static final String REQUEST_CONTENT_TYPE_OPT_JSON = "application/json";
        public static final String REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA = "multipart/form-data";
        public static final String REQUEST_CONTENT_TYPE_OPT_FORMURLENCODED = "application/x-www-form-urlencoded";
        public static final String REQUEST_CONTENT_TYPE_OPT_MANUELL = "custom";
        public static final String REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT = "lowCodeText";
        public static final String REQUEST_CONTENT_TYPE_FIELD_ID = "requestContentType";
        @InputElementPOJOBinding(id = REQUEST_CONTENT_TYPE_FIELD_ID , type = ElementType.Select, properties = {})
        public String requestContentType;
        
            public static final String REQUEST_CONTENT_TYPE_JSON_CONFIG = "gp_wIXoMcKYPn";
        @LayoutElementPOJOBinding(id = REQUEST_CONTENT_TYPE_JSON_CONFIG, type = ElementType.GroupLayout)
        public static class RequestContentTypeJsonConfig {
            public static final String REQUEST_JSON_SOURCE_OPT_ALLE_VORGANGSDATEN = "allProcessData";
            public static final String REQUEST_JSON_SOURCE_OPT_VORGANGSDATEN = "processData";
            public static final String REQUEST_JSON_SOURCE_OPT_LOWCODE = "lowCode";
            public static final String REQUEST_JSON_SOURCE_FIELD_ID = "requestJsonSource";
            @InputElementPOJOBinding(id = REQUEST_JSON_SOURCE_FIELD_ID , type = ElementType.Select, properties = {
                    @ElementPOJOBindingProperty(key = "presentation", strValue = "radio")})
            public String requestJsonSource;
            
            public static final String REQUEST_JSON_PROCESS_DATA_KEY_FIELD_ID = "requestJsonProcessDataKey";
            @InputElementPOJOBinding(id = REQUEST_JSON_PROCESS_DATA_KEY_FIELD_ID , type = ElementType.ProcessDataKeyInput, properties = {})
            public String requestJsonProcessDataKey;
            
            public static final String REQUEST_JSON_LOW_CODE_FIELD_ID = "requestJsonLowCode";
            @InputElementPOJOBinding(id = REQUEST_JSON_LOW_CODE_FIELD_ID , type = ElementType.CodeInput, properties = {})
            public String requestJsonLowCode;
            
        }
        public RequestContentTypeJsonConfig requestContentTypeJsonConfig;
        
        public static final String REQUEST_BODY_LOW_CODE_FIELD_ID = "requestBodyLowCode";
        /** Script whose text result is sent as the body of a free request. A {@code null} result sends an empty body. */
        @InputElementPOJOBinding(id = REQUEST_BODY_LOW_CODE_FIELD_ID , type = ElementType.CodeInput, properties = {})
        public String requestBodyLowCode;
        
        public static final String REQUEST_BODY_CONTENT_TYPE_FIELD_ID = "requestBodyContentType";
        /** Content-Type of a JSON or free body. Without a value, JSON uses application/json and a free body text/plain; charset=UTF-8. */
        @InputElementPOJOBinding(id = REQUEST_BODY_CONTENT_TYPE_FIELD_ID , type = ElementType.Text, properties = {})
        public String requestBodyContentType;
        
        public static final String REQUEST_FORM_FIELDS_FIELD_ID = "requestFormFields";
        @InputElementPOJOBinding(id = REQUEST_FORM_FIELDS_FIELD_ID , type = ElementType.Table, properties = {})
        public List<Map<String, Object>> requestFormFields;
        
        public static final String REQUEST_FORM_ATTACHMENT_SET_DATA_KEYS_FIELD_ID = "requestFormAttachments";
        @InputElementPOJOBinding(id = REQUEST_FORM_ATTACHMENT_SET_DATA_KEYS_FIELD_ID , type = ElementType.ProcessInstanceAttachmentSetSelect, properties = {})
        public List<String> requestFormAttachmentSetDataKeys;
        
        public static final String REQUEST_FORM_ATTACHMENT_PARTS_FIELD_ID = "requestFormAttachmentParts";
        /** Attachment sets sent under a field name of their own; the older {@link #requestFormAttachmentSetDataKeys} use "files". */
        public List<AttachmentPart> requestFormAttachmentParts;
        
        @ReplicatingContainerLayoutElementElementPOJOBinding(id = REQUEST_FORM_ATTACHMENT_PARTS_FIELD_ID, properties = {})
        public static class AttachmentPart {
            public static final String FIELD_NAME_FIELD_ID = "attachmentPartFieldName";
            /** Multipart field name of the files, required. */
            @InputElementPOJOBinding(id = FIELD_NAME_FIELD_ID , type = ElementType.Text, properties = {})
            public String fieldName;
            
            public static final String ATTACHMENT_SET_DATA_KEYS_FIELD_ID = "attachmentPartSetDataKeys";
            /** Data keys of the attachment sets whose attachments are sent under {@link #fieldName}. */
            @InputElementPOJOBinding(id = ATTACHMENT_SET_DATA_KEYS_FIELD_ID , type = ElementType.ProcessInstanceAttachmentSetSelect, properties = {})
            public List<String> attachmentSetDataKeys;
            
        }
        
    }
    public RequestData requestData;
    
    public static final String RESPONSE_CONFIG = "gp_uco56RTmgy";
    @LayoutElementPOJOBinding(id = RESPONSE_CONFIG, type = ElementType.GroupLayout)
    public static class ResponseConfig {
        public static final String RESPONSE_STATUS_CODE_FIELD_ID = "responseStatusCode";
        @InputElementPOJOBinding(id = RESPONSE_STATUS_CODE_FIELD_ID , type = ElementType.ChipInput, properties = {})
        public List<String> responseStatusCode;
        
        public static final String RESPONSE_BODY_TYPE_OPT_JSON = "json";
        public static final String RESPONSE_BODY_TYPE_OPT_TEXT = "text";
        public static final String RESPONSE_BODY_TYPE_OPT_DATEI = "file";
        public static final String RESPONSE_BODY_TYPE_OPT_XML = "xml";
        public static final String RESPONSE_BODY_TYPE_FIELD_ID = "responseBodyType";
        @InputElementPOJOBinding(id = RESPONSE_BODY_TYPE_FIELD_ID , type = ElementType.Select, properties = {})
        public String responseBodyType;
        
        public static final String RESPONSE_FILE_NAME_FIELD_ID = "responseFileName";
        @InputElementPOJOBinding(id = RESPONSE_FILE_NAME_FIELD_ID , type = ElementType.Text, properties = {})
        public String responseFileName;
        
    }
    public ResponseConfig responseConfig;
    
    public static final String ADDITIONAL_SETTINGS = "gp_rHh87nZvvM";
    @LayoutElementPOJOBinding(id = ADDITIONAL_SETTINGS, type = ElementType.GroupLayout)
    public static class AdditionalSettings {
        public static final String ADDITIONAL_HEADERS_FIELD_ID = "additionalHeaders";
        @InputElementPOJOBinding(id = ADDITIONAL_HEADERS_FIELD_ID , type = ElementType.Table, properties = {})
        public List<Map<String, Object>> additionalHeaders;
        
        public static final String SECRET_HEADERS_FIELD_ID = "secretHeaders";
        /** Headers whose values come from stored secrets, so API keys stay out of the process version. */
        public List<SecretHeader> secretHeaders;
        
        @ReplicatingContainerLayoutElementElementPOJOBinding(id = SECRET_HEADERS_FIELD_ID, properties = {})
        public static class SecretHeader {
            public static final String NAME_FIELD_ID = "secretHeaderName";
            /** Header name, required. */
            @InputElementPOJOBinding(id = NAME_FIELD_ID , type = ElementType.Text, properties = {})
            public String name;
            
            public static final String SECRET_KEY_FIELD_ID = "secretHeaderSecretKey";
            /** Key of the stored secret that holds the header value, required. */
            @InputElementPOJOBinding(id = SECRET_KEY_FIELD_ID , type = ElementType.SecretSelectInput, properties = {})
            public String secretKey;
            
        }
        
    }
    public AdditionalSettings additionalSettings;
    
}
