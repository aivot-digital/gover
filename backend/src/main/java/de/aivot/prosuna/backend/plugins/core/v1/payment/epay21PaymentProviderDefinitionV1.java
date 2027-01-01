package de.aivot.prosuna.backend.plugins.core.v1.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nimbusds.common.contenttype.ContentType;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.GuardedHttpClient;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValidationFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SecretSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentMissingDataException;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.payment.models.XBezahldiensteVersion;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.utils.HttpClientUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

@Component
public class epay21PaymentProviderDefinitionV1 implements PaymentProviderDefinition {
    private static final String URL_REGEX = "^(https?):\\/\\/([\\da-z.-]+)\\.([a-z.]{2,6})([\\/\\w .-]*)*\\/?$";
    private final static String ORIGINATOR_ID_FIELD = "originatorId";
    private final static String ENDPOINT_ID_FIELD = "endpointId";
    private final static String PASSWORD_SECRET_KEY_FIELD = "passwordSecretKey";
    private final static String USERNAME_FIELD = "username";
    private final static String PAYMENT_TRANSACTION_URL_FIELD = "paymentTransactionUrl";

    private final SecretService secretService;
    private final HttpServiceProperties httpServiceProperties;

    @Autowired
    public epay21PaymentProviderDefinitionV1(SecretService secretService, HttpServiceProperties httpServiceProperties) {
        this.secretService = secretService;
        this.httpServiceProperties = httpServiceProperties;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "epay21";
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
        return "ePay21-Zahlungsanbieter";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Bindet den Zahlungsanbieter ePay21 über XBezahldienste an.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Integriert den Zahlungsdienstleister ePay21 über eine XBezahldienste-kompatible Schnittstelle in Prosuna.

                Die Komponente erzeugt standardisierte Zahlungsanforderungen, übermittelt sie an den konfigurierten Dienst und verarbeitet die zurückgegebenen Transaktionsinformationen. Dadurch können Zahlungen in Prosuna gestartet und ihr Status im weiteren Ablauf berücksichtigt werden.
                """;
    }

    @Nonnull
    @Override
    public String getProviderName() {
        return "ePay21";
    }

    @Nonnull
    @Override
    public String getProviderDescription() {
        return "Zahlungsdienstleister ePay21";
    }

    @Nonnull
    @Override
    public GroupLayoutElement getPaymentConfigLayout() throws ResponseException {
        var list = new LinkedList<BaseFormElement>();

        var originatorIdInput = new TextInputElement();
        originatorIdInput.setPlaceholder("Originator ID");
        originatorIdInput.setType(ElementType.Text);
        originatorIdInput.setRequired(true);
        originatorIdInput.setLabel("Originator ID");
        originatorIdInput.setHint("Diese ID wird vom Zahlungsdienstleister festgelegt. Üblicherweise ist dies eine Kennzeichnung für das Formular wie z.B. der Formularname, eine LeiKa-ID etc.");
        originatorIdInput.setWeight(6.0d);
        originatorIdInput.setId(ORIGINATOR_ID_FIELD);
        list.add(originatorIdInput);

        var endpointIdInput = new TextInputElement();
        endpointIdInput.setId(ENDPOINT_ID_FIELD);
        endpointIdInput.setType(ElementType.Text);
        endpointIdInput.setRequired(true);
        endpointIdInput.setLabel("Endpoint ID");
        endpointIdInput.setPlaceholder("Endpoint ID");
        endpointIdInput.setHint("Diese ID wird vom Zahlungsdienstleister festgelegt. Üblicherweise ist dies eine Kennzeichnung der verantwortlichen Stelle z.B. der Ortsname, Amtlicher Regionalschlüssel etc.");
        endpointIdInput.setWeight(6.0d);
        list.add(endpointIdInput);

        var usernameInput = new TextInputElement();
        usernameInput.setType(ElementType.Text);
        usernameInput.setId(USERNAME_FIELD);
        usernameInput.setRequired(true);
        usernameInput.setLabel("Benutzername");
        usernameInput.setPlaceholder("Benutzername");
        usernameInput.setHint("Der Benutzername für die Authentifizierung am Zahlungsdienstleister.");
        usernameInput.setWeight(6.0d);
        list.add(usernameInput);

        var passwordInput = new SecretSelectInputElement();
        passwordInput.setId(PASSWORD_SECRET_KEY_FIELD);
        passwordInput.setRequired(true);
        passwordInput.setLabel("Passwort");
        passwordInput.setPlaceholder("Passwort");
        passwordInput.setHint("Das Passwort für die Authentifizierung am Zahlungsdienstleister.");
        passwordInput.setWeight(6.0d);
        list.add(passwordInput);

        var paymentTransactionUrlInput = new TextInputElement();
        paymentTransactionUrlInput.setType(ElementType.Text);
        paymentTransactionUrlInput.setId(PAYMENT_TRANSACTION_URL_FIELD);
        paymentTransactionUrlInput.setRequired(true);
        paymentTransactionUrlInput.setLabel("Basis-URL");
        paymentTransactionUrlInput.setPlaceholder("https://epay-qs.ekom21.de/xbezahldienste/api/v1.2.0/");
        paymentTransactionUrlInput.setHint("Die Basis-URL des Zielsystems gemäß XBezahldienste-Standard. Diese wird vom Zahlungsdienstleister bereitgestellt.");
        paymentTransactionUrlInput.setValidation(urlValidation(PAYMENT_TRANSACTION_URL_FIELD));
        list.add(paymentTransactionUrlInput);

        list.add(XBezahldiensteVersion.createConfigField());

        var group = new GroupLayoutElement();
        group.setType(ElementType.GroupLayout);
        group.setId("epay21Config");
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

        var originatorID = (String) effectiveValues.get(ORIGINATOR_ID_FIELD);
        if (StringUtils.isNullOrEmpty(originatorID)) {
            throw new PaymentException("Die Originator-ID für den Zahlungsanbieter %s fehlt.", getProviderName());
        }

        var endpointID = (String) effectiveValues.get(ENDPOINT_ID_FIELD);
        if (StringUtils.isNullOrEmpty(endpointID)) {
            throw new PaymentException("Die Endpoint-ID für den Zahlungsanbieter %s fehlt.", getProviderName());
        }

        var username = getUsername(paymentProviderEntity, config);
        var password = getPasswordSecret(paymentProviderEntity, config);
        var auth = Base64.getEncoder().encodeToString((username + ":" + password).getBytes());

        var paymentTransactionUrl = (String) effectiveValues.get(PAYMENT_TRANSACTION_URL_FIELD);
        var normalizedPaymentTransactionUrl = StringUtils.normalizeUrl(paymentTransactionUrl);

        var version = XBezahldiensteVersion.of(config);

        var objectMapper = JsonMapperFactory
                .getInstance();

        var body = serializePaymentRequest(paymentRequest, objectMapper, version);

        var paymentPath = String
                .format("%spaymenttransaction/%s/%s", normalizedPaymentTransactionUrl, originatorID, endpointID);

        var requestBuilder = HttpRequest
                .newBuilder(URI.create(paymentPath))
                .timeout(Duration.ofSeconds(httpServiceProperties.getReadTimeoutSeconds()))
                .headers("Content-Type", ContentType.APPLICATION_JSON.getType())
                .headers("Accept", ContentType.APPLICATION_JSON.getType())
                .headers("Authorization", "Basic " + auth)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (version.sendsHeader()) {
            requestBuilder.header(XBezahldiensteVersion.HEADER, version.getValue());
        }
        var request = requestBuilder.build();

        var client = new GuardedHttpClient(() -> HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(httpServiceProperties.getConnectionTimeoutSeconds()))
                .version(HttpClient.Version.HTTP_1_1)
                .build(), false);

        HttpResponse<String> response;
        try {
            response = HttpClientUtils.sendWithDeadline(client, request);
        } catch (IOException | InterruptedException e) {
            throw new PaymentException(e, "Der Zahlungsstatus konnte beim Zahlungsanbieter %s nicht abgerufen werden.", getProviderName());
        }

        if (response.statusCode() != 200) {
            throw new PaymentException(
                    "Der Zahlungsstatus konnte beim Zahlungsanbieter %s nicht abgerufen werden. Statuscode: %d. Antwort: %s",
                    getProviderName(),
                    response.statusCode(),
                    response.body()
            );
        }

        try {
            return objectMapper.readValue(response.body(), XBezahldienstePaymentTransaction.class);
        } catch (JacksonException e) {
            throw new PaymentException(e, "Die Zahlungstransaktion konnte nicht verarbeitet werden.");
        } finally {
            client.close();
        }
    }

    static String serializePaymentRequest(
            @Nonnull XBezahldienstePaymentRequest paymentRequest,
            @Nonnull JsonMapper baseMapper,
            @Nonnull XBezahldiensteVersion version
    ) throws PaymentException {
        for (var item : paymentRequest.getItems()) {
            if (item.getBookingData().isEmpty()) {
                item.setBookingData(null);
            }
        }

        var objectMapper = baseMapper
                .rebuild()
                .changeDefaultPropertyInclusion(ignored -> JsonInclude.Value.construct(
                        JsonInclude.Include.NON_NULL,
                        JsonInclude.Include.NON_NULL
                ))
                .build();

        try {
            return version.toRequestBody(objectMapper, paymentRequest);
        } catch (JacksonException e) {
            throw new PaymentException(e, "Die Zahlungsanforderung konnte nicht in das benötigte Datenformat umgewandelt werden.");
        }
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction onPaymentResultPull(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentTransaction transaction
    ) throws PaymentException {
        var originatorID = getOriginatorID(paymentProviderEntity, config);
        var endpointID = getEndpointID(paymentProviderEntity, config);
        var username = getUsername(paymentProviderEntity, config);
        var password = getPasswordSecret(paymentProviderEntity, config);
        var auth = Base64.getEncoder().encodeToString((username + ":" + password).getBytes());
        var normalizedPaymentTransactionUrl = getNormalizedPaymentTransactionUrl(paymentProviderEntity, config);

        var client = new GuardedHttpClient(() -> HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(httpServiceProperties.getConnectionTimeoutSeconds()))
                .version(HttpClient.Version.HTTP_1_1)
                .build(), false);

        var paymentPath = String
                .format("%spaymenttransaction/%s/%s/%s", normalizedPaymentTransactionUrl, originatorID, endpointID, transaction.getPaymentInformation().getTransactionId());

        var version = XBezahldiensteVersion.of(config);
        var requestBuilder = HttpRequest
                .newBuilder(URI.create(paymentPath))
                .timeout(Duration.ofSeconds(httpServiceProperties.getReadTimeoutSeconds()))
                .headers("Content-Type", ContentType.APPLICATION_JSON.getType())
                .headers("Accept", ContentType.APPLICATION_JSON.getType())
                .headers("Authorization", "Basic " + auth)
                .GET();
        if (version.sendsHeader()) {
            requestBuilder.header(XBezahldiensteVersion.HEADER, version.getValue());
        }
        var request = requestBuilder.build();

        HttpResponse<String> response;
        try {
            response = HttpClientUtils.sendWithDeadline(client, request);
        } catch (IOException | InterruptedException e) {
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
            updatedTransaction = JsonMapperFactory.getInstance()
                    .readValue(response.body(), XBezahldienstePaymentTransaction.class);
        } catch (JacksonException e) {
            throw new PaymentException(e, "Die Zahlungstransaktion des Zahlungsanbieters %s (%s) konnte nicht verarbeitet werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        client.close();

        if (updatedTransaction.getPaymentInformation().getStatus() != XBezahldienstStatus.INITIAL) {
            updatedTransaction
                    .getPaymentInformation()
                    .setTransactionRedirectUrl(null);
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

    @Nonnull
    private String getUsername(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config
    ) throws PaymentException {
        var username = (String) config.getEffectiveValues().get(USERNAME_FIELD);
        if (StringUtils.isNullOrEmpty(username)) {
            throw new PaymentException("Der Benutzername für den Zahlungsanbieter %s (%s) fehlt.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }
        return username;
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

    @Nonnull
    private String getPasswordSecret(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config
    ) throws PaymentMissingDataException {
        var passwordSecretField = (String) config.getEffectiveValues().get(PASSWORD_SECRET_KEY_FIELD);
        if (StringUtils.isNullOrEmpty(passwordSecretField)) {
            throw new PaymentMissingDataException("Projektpasswort", paymentProviderEntity);
        }

        UUID passwordSecretFieldKey;
        try {
            passwordSecretFieldKey = UUID.fromString(passwordSecretField);
        } catch (IllegalArgumentException e) {
            throw new PaymentMissingDataException("Projektpasswort", paymentProviderEntity);
        }

        var passwordSecretEntity = secretService
                .retrieve(passwordSecretFieldKey)
                .orElseThrow(() -> new PaymentMissingDataException("Geheimnis für das Projektpasswort", paymentProviderEntity));

        String passwordSecret = null;
        try {
            passwordSecret = secretService
                    .decrypt(passwordSecretEntity);
        } catch (Exception e) {
            throw new PaymentMissingDataException("Wert des Projektpassworts", paymentProviderEntity);
        }

        if (StringUtils.isNullOrEmpty(passwordSecret)) {
            throw new PaymentMissingDataException("Wert des Projektpassworts", paymentProviderEntity);
        }

        return passwordSecret;
    }
}
