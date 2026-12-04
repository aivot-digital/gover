package de.aivot.prosuna.backend.plugins.core.v1.payment;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValidationFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SecretSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentHttpRequestException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentMissingDataException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentSerializationException;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.payment.models.XBezahldiensteVersion;
import de.aivot.prosuna.backend.plugin.models.PluginComponent;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.net.URI;
import java.net.http.HttpResponse;
import java.util.LinkedList;
import java.util.Map;
import java.util.UUID;

@Component
public class pmPaymentPaymentProviderDefinitionV1 implements PaymentProviderDefinition, PluginComponent {
    private static final String URL_REGEX = "^(https?):\\/\\/([\\da-z.-]+)\\.([a-z.]{2,6})([\\/\\w .-]*)*\\/?$";
    private final static String ORIGINATOR_ID_FIELD = "originatorId";
    private final static String ENDPOINT_ID_FIELD = "endpointId";
    private final static String CLIENT_ID_FIELD = "clientId";
    private final static String CLIENT_SECRET_FIELD = "clientSecret";
    private final static String OAUTH_URL_FIELD = "oauthUrl";
    private final static String PAYMENT_TRANSACTION_URL_FIELD = "paymentTransactionUrl";

    private final SecretService secretService;
    private final HttpService httpService;

    @Autowired
    public pmPaymentPaymentProviderDefinitionV1(SecretService secretService, HttpService httpService) {
        this.secretService = secretService;
        this.httpService = httpService;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "pmpayment";
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public String getName() {
        return "pmPayment-Zahlungsanbieter";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Zahlungsdienstleister pmPayment zur Abwicklung von Zahlungen gemäß XBezahldienste-Standard.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Integriert den Zahlungsdienstleister pmPayment über den XBezahldienste-Standard in Prosuna.

                Die Komponente übermittelt standardisierte Zahlungsanforderungen an eine konfigurierte pmPayment-Schnittstelle und verarbeitet die zugehörigen Transaktionsinformationen. Zahlungen können dadurch aus Prosuna heraus initiiert und ihr weiterer Status nachverfolgt werden.
                """;
    }

    @Nonnull
    @Override
    public String getProviderName() {
        return "pmPayment";
    }

    @Nonnull
    @Override
    public String getProviderDescription() {
        return "Zahlungsdienstleister pmPayment";
    }

    @Nonnull
    @Override
    public GroupLayoutElement getPaymentConfigLayout() throws ResponseException {
        var list = new LinkedList<BaseFormElement>();

        var originatorIdInput = new TextInputElement()
                .setPlaceholder("Originator ID")
                .setRequired(true)
                .setLabel("Originator ID")
                .setHint("Diese ID wird vom Zahlungsdienstleister festgelegt. Üblicherweise ist dies eine Kennzeichnung für das Formular wie z.B. der Formularname, eine LeiKa-ID etc.")
                .setWeight(6.0d)
                .setId(ORIGINATOR_ID_FIELD);
        list.add((BaseFormElement) originatorIdInput);

        var endpointIdInput = new TextInputElement();
        endpointIdInput.setId(ENDPOINT_ID_FIELD);
        endpointIdInput.setRequired(true);
        endpointIdInput.setLabel("Endpoint ID");
        endpointIdInput.setPlaceholder("Endpoint ID");
        endpointIdInput.setHint("Diese ID wird vom Zahlungsdienstleister festgelegt. Üblicherweise ist dies eine Kennzeichnung der verantwortlichen Stelle z.B. der Ortsname, Amtlicher Regionalschlüssel etc.");
        endpointIdInput.setWeight(6.0d);
        list.add(endpointIdInput);

        var clientIdInput = new TextInputElement();
        clientIdInput.setId(CLIENT_ID_FIELD);
        clientIdInput.setRequired(true);
        clientIdInput.setLabel("OAuth Client-ID");
        clientIdInput.setPlaceholder("Client ID");
        clientIdInput.setHint("Die OAuth Client ID aus dem pmPayment-System.");
        clientIdInput.setWeight(6.0d);
        list.add(clientIdInput);

        var clientSecretInput = new SecretSelectInputElement();
        clientSecretInput.setId(CLIENT_SECRET_FIELD);
        clientSecretInput.setRequired(true);
        clientSecretInput.setLabel("OAuth Client Secret");
        clientSecretInput.setPlaceholder("Client Secret");
        clientSecretInput.setHint("Das OAuth Client Secret aus dem pmPayment-System. Es muss zuvor unter \"Geheimnisse\" hinterlegt werden, um hier auswählbar zu sein.");
        clientSecretInput.setWeight(6.0d);
        list.add(clientSecretInput);

        var oauthUrlInput = new TextInputElement();
        oauthUrlInput.setId(OAUTH_URL_FIELD);
        oauthUrlInput.setRequired(true);
        oauthUrlInput.setLabel("OAuth URL");
        oauthUrlInput.setPlaceholder("https://payment-test.govconnect.de/oauth/token/");
        oauthUrlInput.setHint("Die OAuth-URL des Zielsystems. Diese wird vom Zahlungsdienstleister bereitgestellt.");
        oauthUrlInput.setValidation(urlValidation(OAUTH_URL_FIELD));
        list.add(oauthUrlInput);

        var paymentTransactionUrlInput = new TextInputElement();
        paymentTransactionUrlInput.setId(PAYMENT_TRANSACTION_URL_FIELD);
        paymentTransactionUrlInput.setRequired(true);
        paymentTransactionUrlInput.setLabel("Basis-URL");
        paymentTransactionUrlInput.setPlaceholder("https://payment-test.govconnect.de/");
        paymentTransactionUrlInput.setHint("Die Basis-URL des Zielsystems gemäß XBezahldienste-Standard. Diese wird vom Zahlungsdienstleister bereitgestellt.");
        paymentTransactionUrlInput.setValidation(urlValidation(PAYMENT_TRANSACTION_URL_FIELD));
        list.add(paymentTransactionUrlInput);

        list.add(XBezahldiensteVersion.createConfigField());

        var group = new GroupLayoutElement();
        group.setId("pmPaymentConfig");
        group.setChildren(list);

        return group;
    }

    private static ElementValidationFunctions urlValidation(@Nonnull String fieldId) {
        return ElementValidationFunctions.of(
                NoCodeExpression.of(
                        NoCodeRegexMatchOperator.OPERATOR_ID,
                        NoCodeReference.of(fieldId),
                        NoCodeStaticValue.of(URL_REGEX)
                ),
                "Bitte geben Sie eine gültige URL ein (z. B. https://example.com)."
        );
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction initiatePayment(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentRequest paymentRequest
    ) throws PaymentException {
        var effectiveValues = config.getEffectiveValues();
        var accessToken = getAccessToken(config, paymentProviderEntity);

        var originatorID = (String) effectiveValues.get(ORIGINATOR_ID_FIELD);
        if (StringUtils.isNullOrEmpty(originatorID)) {
            throw new PaymentException("Die Originator-ID für den Zahlungsanbieter %s fehlt.", getProviderName());
        }

        var endpointID = (String) effectiveValues.get(ENDPOINT_ID_FIELD);
        if (StringUtils.isNullOrEmpty(endpointID)) {
            throw new PaymentException("Die Endpoint-ID für den Zahlungsanbieter %s fehlt.", getProviderName());
        }

        var paymentTransactionUrl = (String) effectiveValues.get(PAYMENT_TRANSACTION_URL_FIELD);
        var normalizedPaymentTransactionUrl = StringUtils.normalizeUrl(paymentTransactionUrl);
        var version = XBezahldiensteVersion.of(config);

        var objectMapper = JsonMapperFactory
                .getInstance();

        String body;
        try {
            body = version.toRequestBody(objectMapper, paymentRequest);
        } catch (JacksonException e) {
            throw new PaymentException(e, "Die Zahlungsanforderung konnte nicht in das benötigte Datenformat umgewandelt werden.");
        }

        var paymentPath = String
                .format("%spaymenttransaction/%s/%s", normalizedPaymentTransactionUrl, originatorID, endpointID);

        HttpResponse<String> response;
        try {
            response = httpService
                    .post(
                            URI.create(paymentPath),
                            body,
                            createHeaders(accessToken, version)
                    );
        } catch (HttpConnectionException e) {
            throw new PaymentException(
                    e,
                    "Die Zahlung beim Zahlungsanbieter %s unter %s konnte nicht erstellt werden. Anfrage: %s",
                    getProviderName(),
                    paymentPath,
                    body
            );
        }

        if (response.statusCode() != 200) {
            throw new PaymentException(
                    "Die Zahlung beim Zahlungsanbieter %s unter %s konnte nicht erstellt werden. Statuscode: %d. Antwort: %s. Anfrage: %s",
                    getProviderName(),
                    paymentPath,
                    response.statusCode(),
                    response.body(),
                    body
            );
        }

        try {
            return objectMapper.readValue(response.body(), XBezahldienstePaymentTransaction.class);
        } catch (JacksonException e) {
            throw new PaymentException(e, "Die Zahlungstransaktion konnte nicht verarbeitet werden. Antwort: %s", response.body());
        }
    }

    @Nonnull
    private static HttpServiceHeaders createHeaders(@Nonnull String accessToken, @Nonnull XBezahldiensteVersion version) {
        var headers = HttpServiceHeaders
                .create()
                .withContentType(HttpServiceHeaders.APPLICATION_JSON)
                .withAccept(HttpServiceHeaders.APPLICATION_JSON)
                .withAuthorizationBearer(accessToken);
        if (version.sendsHeader()) {
            headers.with(XBezahldiensteVersion.HEADER, version.getValue());
        }
        return headers;
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction onPaymentResultPull(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentTransaction transaction
    ) throws PaymentException {
        var accessToken = getAccessToken(config, paymentProviderEntity);

        var originatorID = getOriginatorID(paymentProviderEntity, config);
        var endpointID = getEndpointID(paymentProviderEntity, config);
        var normalizedPaymentTransactionUrl = getNormalizedPaymentTransactionUrl(paymentProviderEntity, config);

        var paymentPath = String
                .format("%spaymenttransaction/%s/%s/%s", normalizedPaymentTransactionUrl, originatorID, endpointID, transaction.getPaymentInformation().getTransactionId());

        HttpResponse<String> response;
        try {
            response = httpService
                    .get(
                            URI.create(paymentPath),
                            createHeaders(accessToken, XBezahldiensteVersion.of(config))
                    );
        } catch (HttpConnectionException e) {
            throw new PaymentException(e, "Der Zahlungsstatus konnte beim Zahlungsanbieter %s (%s) nicht abgerufen werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        if (response.statusCode() != 200) {
            throw new PaymentException(
                    "Der Zahlungsstatus konnte beim Zahlungsanbieter %s (%s) nicht abgerufen werden. Statuscode: %d. Antwort: %s",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey(),
                    response.statusCode(),
                    response.body()
            );
        }

        XBezahldienstePaymentTransaction updatedTransaction = null;
        try {
            updatedTransaction = JsonMapperFactory
                    .getInstance()
                    .readValue(response.body(), XBezahldienstePaymentTransaction.class);
        } catch (JacksonException e) {
            throw new PaymentException(e, "Die Zahlungstransaktion des Zahlungsanbieters %s (%s) konnte nicht verarbeitet werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        return updatedTransaction;
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction onPaymentResultPush(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentTransaction paymentTransaction,
            @Nonnull Map<String, Object> callbackData
    ) throws PaymentException {
        return onPaymentResultPull(paymentProviderEntity, config, paymentTransaction);
    }

    private String getAccessToken(DerivedRuntimeElementData config, PaymentProviderEntity paymentProviderEntity) throws PaymentException {
        var effectiveValues = config.getEffectiveValues();

        var paymentProviderOAuthUrl = (String) effectiveValues.get(OAUTH_URL_FIELD);
        if (StringUtils.isNullOrEmpty(paymentProviderOAuthUrl)) {
            throw new PaymentMissingDataException("OAuth-URL", paymentProviderEntity);
        }
        var normalizedPaymentProviderOAuthUrl = StringUtils
                .normalizeUrl(paymentProviderOAuthUrl)
                .replaceAll("/$", "");

        var paymentProviderClientId = (String) effectiveValues.get(CLIENT_ID_FIELD);
        if (StringUtils.isNullOrEmpty(paymentProviderClientId)) {
            throw new PaymentException("Die Client-ID für den Zahlungsanbieter %s fehlt.", getProviderName());
        }

        var paymentProviderClientSecretKey = (String) effectiveValues.get(CLIENT_SECRET_FIELD);
        var paymentProviderClientSecret = getDecryptedClientSecret(paymentProviderClientSecretKey);
        if (StringUtils.isNullOrEmpty(paymentProviderClientSecret)) {
            throw new PaymentException("Das Client-Geheimnis mit der Kennung %s ist leer.", paymentProviderClientSecretKey);
        }

        var formData = String.format("grant_type=client_credentials&client_id=%s&client_secret=%s", paymentProviderClientId, paymentProviderClientSecret);

        HttpResponse<String> response;
        try {
            response = httpService
                    .post(
                            URI.create(normalizedPaymentProviderOAuthUrl),
                            formData,
                            HttpServiceHeaders
                                    .create()
                                    .withContentType(HttpServiceHeaders.APPLICATION_X_WWW_FORM_URLENCODED)
                                    .withAccept(HttpServiceHeaders.APPLICATION_JSON)
                    );
        } catch (HttpConnectionException e) {
            throw new PaymentHttpRequestException(e, paymentProviderEntity, formData.replaceAll("client_secret=.*", "client_secret=***"));
        }

        if (response.statusCode() != 200) {
            throw new PaymentHttpRequestException(response.statusCode(), paymentProviderEntity, formData.replaceAll("client_secret=.*", "client_secret=***"), response.body());
        }

        var objectMapper = JsonMapperFactory
                .getInstance();

        String token;
        try {
            token = objectMapper
                    .readTree(response.body())
                    .get("access_token")
                    .asText();
        } catch (JacksonException e) {
            throw new PaymentSerializationException(e, "Die Antwort des Zahlungsanbieters konnte nicht verarbeitet werden.", response.body(), paymentProviderEntity);
        }

        return token;
    }

    @Nonnull
    private String getOriginatorID(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config
    ) throws PaymentException {
        var originatorID = (String) config.getEffectiveValues().get(ORIGINATOR_ID_FIELD);
        if (StringUtils.isNullOrEmpty(originatorID)) {
            throw new PaymentException("Die Originator-ID für den Zahlungsanbieter %s (%s) fehlt.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }
        return originatorID;
    }

    @Nonnull
    private String getEndpointID(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config
    ) throws PaymentException {
        var endpointID = (String) config.getEffectiveValues().get(ENDPOINT_ID_FIELD);
        if (StringUtils.isNullOrEmpty(endpointID)) {
            throw new PaymentException("Die Endpoint-ID für den Zahlungsanbieter %s (%s) fehlt.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }
        return endpointID;
    }

    private String getDecryptedClientSecret(@Nonnull String clientSecretKey) throws PaymentException {
        try {
            var uuid = UUID.fromString(clientSecretKey);
            return getDecryptedClientSecret(uuid);
        } catch (IllegalArgumentException e) {
            throw new PaymentException(e, "Die Kennung %s des Client-Geheimnisses ist keine gültige UUID.", clientSecretKey);
        }
    }

    @Nonnull
    private String getDecryptedClientSecret(@Nonnull UUID clientSecretKey) throws PaymentException {
        var paymentProviderClientSecretEntity = secretService
                .retrieve(clientSecretKey)
                .orElseThrow(() -> new PaymentException("Das Client-Geheimnis mit der Kennung %s wurde nicht gefunden.", clientSecretKey));
        try {
            return secretService
                    .decrypt(paymentProviderClientSecretEntity);
        } catch (Exception e) {
            throw new PaymentException(e, "Das Client-Geheimnis mit der Kennung %s konnte nicht entschlüsselt werden.", clientSecretKey);
        }
    }

    @Nonnull
    private static String getNormalizedPaymentTransactionUrl(@Nonnull PaymentProviderEntity paymentProviderEntity,
                                                             @Nonnull DerivedRuntimeElementData config) throws PaymentException {
        var paymentTransactionUrl = (String) config.getEffectiveValues().get(PAYMENT_TRANSACTION_URL_FIELD);
        if (StringUtils.isNullOrEmpty(paymentTransactionUrl)) {
            throw new PaymentException("Die URL der Zahlungstransaktion für den Zahlungsanbieter %s (%s) fehlt.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }
        return StringUtils.normalizeUrl(paymentTransactionUrl);
    }
}
