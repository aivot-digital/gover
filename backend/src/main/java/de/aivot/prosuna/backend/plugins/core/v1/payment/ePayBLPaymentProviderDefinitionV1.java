package de.aivot.prosuna.backend.plugins.core.v1.payment;

import com.nimbusds.common.contenttype.ContentType;
import de.aivot.prosuna.backend.asset.repositories.VStorageIndexItemWithAssetRepository;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.GuardedHttpClient;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.AssetVisibility;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValidationFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssetSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SecretSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.payment.models.XBezahldiensteVersion;
import de.aivot.prosuna.backend.plugin.models.PluginComponent;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.HttpClientUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyStore;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class ePayBLPaymentProviderDefinitionV1 implements PaymentProviderDefinition, PluginComponent {
    private static final Logger logger = LoggerFactory.getLogger(ePayBLPaymentProviderDefinitionV1.class);
    private static final ZoneId TRANSACTION_TIMESTAMP_ZONE = ZoneId.of("Europe/Berlin");
    private static final String URL_REGEX = "^(https?):\\/\\/([\\da-z.-]+)\\.([a-z.]{2,6})([\\/\\w .-]*)*\\/?$";
    private final static String ORIGINATOR_ID_FIELD = "originatorId";
    private final static String ENDPOINT_ID_FIELD = "endpointId";
    private final static String CERTIFICATE_FIELD = "certificate";
    private final static String CERTIFICATE_PASSWORD_FIELD = "certificatePassword";
    private final static String PAYMENT_TRANSACTION_URL_FIELD = "paymentTransactionUrl";

    private static final String CERTIFICATE_MIME_TYPE = "application/x-pkcs12";

    private final SecretService secretService;
    private final StorageService assetStorageService;
    private final VStorageIndexItemWithAssetRepository vStorageIndexItemWithAssetRepository;
    private final HttpServiceProperties httpServiceProperties;

    @Autowired
    public ePayBLPaymentProviderDefinitionV1(SecretService secretService,
                                             StorageService assetStorageService,
                                             VStorageIndexItemWithAssetRepository vStorageIndexItemWithAssetRepository,
                                             HttpServiceProperties httpServiceProperties) {
        this.secretService = secretService;
        this.assetStorageService = assetStorageService;
        this.vStorageIndexItemWithAssetRepository = vStorageIndexItemWithAssetRepository;
        this.httpServiceProperties = httpServiceProperties;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "epaybl";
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
        return "ePayBL-Zahlungsanbieter";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Bindet den Zahlungsanbieter ePayBL gemäß XBezahldienste-Standard an.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Integriert den Zahlungsdienstleister ePayBL über den XBezahldienste-Standard in Prosuna.

                Die Komponente übermittelt standardisierte Zahlungsanforderungen an eine konfigurierte ePayBL-Schnittstelle und verarbeitet die zurückgegebenen Transaktionsinformationen. So können Zahlungen aus Formularen und Prozessen heraus gestartet und ihr Status weiterverfolgt werden.
                """;
    }

    @Nonnull
    @Override
    public String getProviderName() {
        return "ePayBL";
    }

    @Nonnull
    @Override
    public String getProviderDescription() {
        return "Zahlungsdienstleister ePayBL";
    }

    @Nullable
    @Override
    public String fixTransactionTimestamp(@Nullable String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return null;
        }

        try {
            var parsedTimestamp = OffsetDateTime.parse(timestamp);
            if (!ZoneOffset.UTC.equals(parsedTimestamp.getOffset())) {
                return parsedTimestamp.toInstant().toString();
            }

            // ePayBL labels Berlin local times as UTC. Reinterpret the local fields;
            // converting the supplied instant would retain the incorrect point in time.
            var localTimestamp = parsedTimestamp.toLocalDateTime();
            var offsets = TRANSACTION_TIMESTAMP_ZONE.getRules().getValidOffsets(localTimestamp);
            if (offsets.size() != 1) {
                logger.warn("Cannot correct ePayBL transaction timestamp '{}': local time is {} in {}",
                        timestamp, offsets.isEmpty() ? "nonexistent" : "ambiguous", TRANSACTION_TIMESTAMP_ZONE);
                return null;
            }

            return localTimestamp.toInstant(offsets.getFirst()).toString();
        } catch (DateTimeException e) {
            logger.warn("Cannot correct ePayBL transaction timestamp '{}': {}", timestamp, e.getMessage());
            return null;
        }
    }

    @Nullable
    @Override
    public GroupLayoutElement getPaymentConfigLayout() throws ResponseException {
        var list = new LinkedList<BaseFormElement>();

        var originatorIdInput = new TextInputElement();
        originatorIdInput.setId(ORIGINATOR_ID_FIELD);
        originatorIdInput.setIsMultiline(false);
        originatorIdInput.setRequired(true);
        originatorIdInput.setLabel("Originator ID");
        originatorIdInput.setPlaceholder("Originator ID");
        originatorIdInput.setHint("Diese ID wird vom Zahlungsdienstleister festgelegt. Üblicherweise ist dies eine Kennzeichnung für das Formular wie z.B. der Formularname, eine LeiKa-ID etc.");
        originatorIdInput.setWeight(6.0d);
        list.add(originatorIdInput);

        var endpointIdInput = new TextInputElement();
        endpointIdInput.setId(ENDPOINT_ID_FIELD);
        endpointIdInput.setIsMultiline(false);
        endpointIdInput.setRequired(true);
        endpointIdInput.setLabel("Endpoint ID");
        endpointIdInput.setPlaceholder("Endpoint ID");
        endpointIdInput.setHint("Diese ID wird vom Zahlungsdienstleister festgelegt. Üblicherweise ist dies eine Kennzeichnung der verantwortlichen Stelle z.B. der Ortsname, Amtlicher Regionalschlüssel etc.");
        endpointIdInput.setWeight(6.0d);
        list.add(endpointIdInput);


        var clientCertificateInput = new AssetSelectInputElement();
        clientCertificateInput.setId(CERTIFICATE_FIELD);
        clientCertificateInput.setRequired(true);
        clientCertificateInput.setLabel("Zertifikat");
        clientCertificateInput.setPlaceholder("ePayBL Zertifikat");
        clientCertificateInput.setDialogTitle("ePayBL Zertifikat auswählen");
        clientCertificateInput.setAllowedMimeTypes(List.of(CERTIFICATE_MIME_TYPE));
        clientCertificateInput.setAssetVisibility(AssetVisibility.All);
        clientCertificateInput.setHint("Das .p12-Zertifikat wird vom Zahlungsdienstleister bereitgestellt. Es muss zuvor unter \"Dateien und Medien\" hochgeladen werden, um hier auswählbar zu sein.");
        clientCertificateInput.setWeight(6.0d);
        list.add(clientCertificateInput);

        var clientSecretInput = new SecretSelectInputElement();
        clientSecretInput.setId(CERTIFICATE_PASSWORD_FIELD);
        clientSecretInput.setRequired(true);
        clientSecretInput.setLabel("Zertifikatpasswort");
        clientSecretInput.setPlaceholder("ePayBL Zertifikat Passwort");
        clientSecretInput.setHint("Das vom Zahlungsdienstleister bereitgestellte Passwort für das .p12-Zertifikat. Es muss zuvor unter \"Geheimnisse\" hinterlegt werden, um hier auswählbar zu sein.");
        clientSecretInput.setWeight(6.0d);
        list.add(clientSecretInput);

        var paymentTransactionUrlInput = new TextInputElement();
        paymentTransactionUrlInput.setId(PAYMENT_TRANSACTION_URL_FIELD);
        paymentTransactionUrlInput.setRequired(true);
        paymentTransactionUrlInput.setLabel("Basis-URL");
        paymentTransactionUrlInput.setPlaceholder("https://epayment-stage.dataport.de/konnektor/epayment/");
        paymentTransactionUrlInput.setHint("Die Basis-URL des Zielsystems gemäß XBezahldienste-Standard. Diese wird vom Zahlungsdienstleister bereitgestellt.");
        paymentTransactionUrlInput.setValidation(urlValidation(PAYMENT_TRANSACTION_URL_FIELD));
        list.add(paymentTransactionUrlInput);

        list.add(XBezahldiensteVersion.createConfigField());

        var group = new GroupLayoutElement();
        group.setType(ElementType.GroupLayout);
        group.setId("ePayBLConfig");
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
        var originatorID = getOriginatorID(paymentProviderEntity, config);
        var endpointID = getEndpointID(paymentProviderEntity, config);
        var normalizedPaymentTransactionUrl = getNormalizedPaymentTransactionUrl(paymentProviderEntity, config);
        var version = XBezahldiensteVersion.of(config);

        var objectMapper = JsonMapperFactory
                .getInstance();

        String body;
        try {
            body = version.toRequestBody(objectMapper, paymentRequest);
        } catch (JacksonException e) {
            throw new PaymentException(e, "Die Zahlungsanforderung für den Zahlungsanbieter %s (%s) konnte nicht in das benötigte Datenformat umgewandelt werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        var paymentPath = String
                .format("%spaymenttransaction/%s/%s", normalizedPaymentTransactionUrl, originatorID, endpointID);

        var requestBuilder = HttpRequest
                .newBuilder(URI.create(paymentPath))
                .timeout(Duration.ofSeconds(httpServiceProperties.getReadTimeoutSeconds()))
                .headers("Content-Type", ContentType.APPLICATION_JSON.getType())
                .headers("Accept", ContentType.APPLICATION_JSON.getType())
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (version.sendsHeader()) {
            requestBuilder.header(XBezahldiensteVersion.HEADER, version.getValue());
        }
        var request = requestBuilder.build();

        // We need to use a custom HttpClient to provide the client certificate for mutual TLS authentication and cannot use the common http service.
        // We need to pay attention to close the client after the request to avoid resource leaks.
        var sslContext = getSslContext(paymentProviderEntity, config);
        var client = new GuardedHttpClient(() -> HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(httpServiceProperties.getConnectionTimeoutSeconds()))
                .sslContext(sslContext)
                .version(HttpClient.Version.HTTP_1_1)
                .build(), false);

        HttpResponse<String> response;
        try {
            response = HttpClientUtils.sendWithDeadline(client, request);
        } catch (IOException | InterruptedException e) {
            client.close();
            throw new PaymentException(
                    e,
                    "Die Zahlung beim Zahlungsanbieter %s (%s) konnte nicht gestartet werden. Anfrage: %s",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey(),
                    body
            );
        }

        if (response.statusCode() != 200) {
            client.close();
            throw new PaymentException(
                    "Die Zahlung beim Zahlungsanbieter %s (%s) konnte nicht gestartet werden. Statuscode: %d. Antwort: %s",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey(),
                    response.statusCode(),
                    response.body()
            );
        }

        XBezahldienstePaymentTransaction tx;
        try {
            tx = objectMapper.readValue(response.body(), XBezahldienstePaymentTransaction.class);
        } catch (JacksonException e) {
            client.close();
            throw new PaymentException(e, "Die Zahlungstransaktion des Zahlungsanbieters %s (%s) konnte nicht verarbeitet werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        client.close();

        return tx;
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
        var normalizedPaymentTransactionUrl = getNormalizedPaymentTransactionUrl(paymentProviderEntity, config);

        // We need to use a custom HttpClient to provide the client certificate for mutual TLS authentication and cannot use the common http service.
        // We need to pay attention to close the client after the request to avoid resource leaks.
        var sslContext = getSslContext(paymentProviderEntity, config);
        var client = new GuardedHttpClient(() -> HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(httpServiceProperties.getConnectionTimeoutSeconds()))
                .sslContext(sslContext)
                .version(HttpClient.Version.HTTP_1_1)
                .build(), false);

        var paymentPath = String
                .format("%spaymenttransaction/%s/%s/%s", normalizedPaymentTransactionUrl, originatorID, endpointID, transaction.getPaymentInformation().getTransactionId());

        var version = XBezahldiensteVersion.of(config);
        var requestBuilder = HttpRequest
                .newBuilder(URI.create(paymentPath))
                .timeout(Duration.ofSeconds(httpServiceProperties.getReadTimeoutSeconds()))
                .GET();
        if (version.sendsHeader()) {
            requestBuilder.header(XBezahldiensteVersion.HEADER, version.getValue());
        }
        var request = requestBuilder.build();

        HttpResponse<String> response;
        try {
            response = HttpClientUtils.sendWithDeadline(client, request);
        } catch (IOException | InterruptedException e) {
            client.close();
            throw new PaymentException(e, "Der Zahlungsstatus konnte beim Zahlungsanbieter %s (%s) nicht abgerufen werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        if (response.statusCode() != 200) {
            client.close();
            throw new PaymentException(
                    "Der Zahlungsstatus konnte beim Zahlungsanbieter %s (%s) nicht abgerufen werden. Statuscode: %d. Antwort: %s",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey(),
                    response.statusCode(),
                    response.body()
            );
        }

        XBezahldienstePaymentTransaction updatedTransaction;
        try {
            updatedTransaction = JsonMapperFactory
                    .getInstance()
                    .readValue(response.body(), XBezahldienstePaymentTransaction.class);
        } catch (JacksonException e) {
            client.close();
            throw new PaymentException(e, "Die Zahlungstransaktion des Zahlungsanbieters %s (%s) konnte nicht verarbeitet werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        client.close();

        return updatedTransaction;
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction onPaymentResultPush(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentTransaction paymentRequest,
            @Nonnull Map<String, Object> callbackData
    ) throws PaymentException {
        return onPaymentResultPull(paymentProviderEntity, config, paymentRequest);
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
    private static String getNormalizedPaymentTransactionUrl(@Nonnull PaymentProviderEntity paymentProviderEntity,
                                                             @Nonnull DerivedRuntimeElementData config) throws PaymentException {
        var paymentTransactionUrl = (String) config.getEffectiveValues().get(PAYMENT_TRANSACTION_URL_FIELD);
        if (StringUtils.isNullOrEmpty(paymentTransactionUrl)) {
            throw new PaymentException("Die URL der Zahlungstransaktion für den Zahlungsanbieter %s (%s) fehlt.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }
        return StringUtils.normalizeUrl(paymentTransactionUrl);
    }

    @Nonnull
    private SSLContext getSslContext(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config
    ) throws PaymentException {
        var effectiveValues = config.getEffectiveValues();

        var paymentProviderPasswordSecretKeyStr = (String) effectiveValues.get(CERTIFICATE_PASSWORD_FIELD);
        if (StringUtils.isNullOrEmpty(paymentProviderPasswordSecretKeyStr)) {
            throw new PaymentException("Die Kennung des Zertifikatspassworts für den Zahlungsanbieter %s (%s) fehlt.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        UUID paymentProviderPasswordSecretKey;
        try {
            paymentProviderPasswordSecretKey = UUID.fromString(paymentProviderPasswordSecretKeyStr);
        } catch (IllegalArgumentException e) {
            throw new PaymentException("Die Kennung des Zertifikatspassworts für den Zahlungsanbieter %s (%s) ist keine gültige UUID.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        var paymentProviderClientCertPassSecret = secretService
                .retrieve(paymentProviderPasswordSecretKey)
                .orElseThrow(() -> new PaymentException("Das hinterlegte Zertifikatspasswort für den Zahlungsanbieter %s (%s) wurde nicht gefunden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey()));

        String paymentProviderClientCertPass;
        try {
            paymentProviderClientCertPass = secretService
                    .decrypt(paymentProviderClientCertPassSecret);
        } catch (Exception e) {
            throw new PaymentException(e, "Das Zertifikatspasswort für den Zahlungsanbieter %s (%s) konnte nicht entschlüsselt werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        if (StringUtils.isNullOrEmpty(paymentProviderClientCertPass)) {
            throw new PaymentException("Das Zertifikatspasswort für den Zahlungsanbieter %s (%s) ist leer.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        var paymentProviderClientCertificateAssetKey = (String) effectiveValues.get(CERTIFICATE_FIELD);
        if (StringUtils.isNullOrEmpty(paymentProviderClientCertificateAssetKey)) {
            throw new PaymentException("Der Dateischlüssel des Zertifikats für den Zahlungsanbieter %s (%s) fehlt.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }

        var key = UUID
                .fromString(paymentProviderClientCertificateAssetKey);

        var paymentProviderClientCertAsset = vStorageIndexItemWithAssetRepository
                .findByAssetKey(key)
                .orElseThrow(() -> new PaymentException("Das Zertifikat für den Zahlungsanbieter %s (%s) wurde nicht gefunden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey()));

        try {
            InputStream paymentProviderClientCertStream = assetStorageService
                    .getDocumentContent(paymentProviderClientCertAsset.getStorageProviderId(), paymentProviderClientCertAsset.getPathFromRoot());
            try (paymentProviderClientCertStream) {
                KeyStore clientKeyStore = KeyStore.getInstance("PKCS12");
                clientKeyStore.load(paymentProviderClientCertStream, paymentProviderClientCertPass.toCharArray());

                var keyManagerFactory = KeyManagerFactory
                        .getInstance(KeyManagerFactory.getDefaultAlgorithm());
                keyManagerFactory.init(clientKeyStore, paymentProviderClientCertPass.toCharArray());

                var sslContext = SSLContext.getInstance("TLS");
                sslContext.init(
                        keyManagerFactory.getKeyManagers(),
                        null,
                        null
                );

                return sslContext;
            }
        } catch (ResponseException e) {
            throw new PaymentException(e, "Das Zertifikat für den Zahlungsanbieter %s (%s) konnte nicht geladen werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        } catch (Exception e) {
            throw new PaymentException(e, "Die verschlüsselte Verbindung zum Zahlungsanbieter %s (%s) konnte nicht vorbereitet werden.", paymentProviderEntity.getName(), paymentProviderEntity.getKey());
        }
    }
}
