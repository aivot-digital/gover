package de.aivot.prosuna.backend.plugins.core.v1.payment;

import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SecretSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentHttpRequestException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentMissingDataException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentSerializationException;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.payment.models.GiroPayCallbackResponse;
import de.aivot.prosuna.backend.plugins.core.v1.payment.models.GiroPayPaymentRequest;
import de.aivot.prosuna.backend.plugins.core.v1.payment.models.GiroPaymentStartResponse;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.net.URI;
import java.net.http.HttpResponse;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
public class GirocheckoutPaymentProviderDefinitionV1 implements PaymentProviderDefinition {
    private final static String MERCHANT_ID_FIELD = "sellerId";
    private final static String PROJECT_ID_FIELD = "projectId";
    private final static String PROJECT_PASSWORD_FIELD = "projectPasswordSecret";
    private final static String SYSTEM_FIELD = "system";
    private final static String LEGACY_SYSTEM = "legacy";
    // Merchants move to GiroCheckout 2.0 at different times, so the system is chosen per connection.
    private final static Map<String, String> PAYMENT_URLS = Map.of(
            LEGACY_SYSTEM, "https://payment.girosolution.de/girocheckout/api/v2/transaction/start",
            "v2", "https://payment.girocheckout.de/girocheckout/v2/transaction/start",
            "v2-test", "https://preprod-payment.girocheckout.de/girocheckout/v2/transaction/start"
    );

    private final SecretService secretService;
    private final ScopedAuditService auditService;
    private final HttpService httpService;

    @Autowired
    public GirocheckoutPaymentProviderDefinitionV1(AuditService auditService, SecretService secretService, HttpService httpService) {
        this.auditService = auditService.createScopedAuditService(GirocheckoutPaymentProviderDefinitionV1.class, "Zahlungen");
        this.secretService = secretService;
        this.httpService = httpService;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "girocheckout";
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
        return "GiroCheckout-Zahlungsanbieter";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Bindet GiroCheckout zur Abwicklung der für Ihre Anbindung freigeschalteten Zahlungsarten an.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Integriert den Zahlungsdienstleister GiroCheckout in die Zahlungsabwicklung von Prosuna.

                Die Komponente erstellt Zahlungsanforderungen für die in Ihrer Anbindung freigeschalteten Zahlungsarten. Rückmeldungen des Dienstleisters werden in den Prosuna-Zahlungsstatus übernommen und können im weiteren Prozess verarbeitet werden.
                """;
    }

    @Nonnull
    @Override
    public String getProviderName() {
        return "GiroCheckout";
    }

    @Nonnull
    @Override
    public String getProviderDescription() {
        return "Zahlungsdienstleister GiroCheckout";
    }

    @Nonnull
    @Override
    public GroupLayoutElement getPaymentConfigLayout() throws ResponseException {
        var list = new LinkedList<BaseFormElement>();

        var sellerIdInput = new TextInputElement();
        sellerIdInput.setType(ElementType.Text);
        sellerIdInput.setId(MERCHANT_ID_FIELD);
        sellerIdInput.setRequired(true);
        sellerIdInput.setLabel("Verkäufer-ID");
        sellerIdInput.setPlaceholder("Verkäufer-ID");
        sellerIdInput.setHint("Die Verkäufer-ID finden Sie in Ihrem GiroCockpit.");
        sellerIdInput.setWeight(6.0d);
        list.add(sellerIdInput);

        var projectIdInput = new TextInputElement();
        projectIdInput.setType(ElementType.Text);
        projectIdInput.setId(PROJECT_ID_FIELD);
        projectIdInput.setRequired(true);
        projectIdInput.setLabel("Projekt-ID");
        projectIdInput.setPlaceholder("Projekt-ID");
        projectIdInput.setHint("Die Projekt-ID finden Sie in Ihrem GiroCockpit.");
        projectIdInput.setWeight(6.0d);
        list.add(projectIdInput);

        var projectPasswordInput = new SecretSelectInputElement();
        projectPasswordInput.setId(PROJECT_PASSWORD_FIELD);
        projectPasswordInput.setRequired(true);
        projectPasswordInput.setLabel("Projekt-Passwort");
        projectPasswordInput.setPlaceholder("Projekt-Passwort");
        projectPasswordInput.setHint("Das Projekt-Passwort finden Sie in Ihrem GiroCockpit. Es muss zuvor unter \"Geheimnisse\" hinterlegt werden, um hier auswählbar zu sein.");
        list.add(projectPasswordInput);

        var systemInput = new SelectInputElement();
        systemInput.setId(SYSTEM_FIELD);
        systemInput.setRequired(false);
        systemInput.setLabel("GiroCheckout-System");
        systemInput.setHint("Wählen Sie GiroCheckout 2.0, sobald Ihr Konto auf GiroCheckout 2.0 umgestellt ist. Ohne Auswahl wird das bisherige System verwendet.");
        systemInput.setOptions(List.of(
                SelectInputElementOption.of(LEGACY_SYSTEM, "Bisheriges System"),
                SelectInputElementOption.of("v2", "GiroCheckout 2.0"),
                SelectInputElementOption.of("v2-test", "GiroCheckout 2.0 (Testsystem)")
        ));
        list.add(systemInput);

        var group = new GroupLayoutElement();
        group.setType(ElementType.GroupLayout);
        group.setId("giroCheckoutConfig");
        group.setChildren(list);

        return group;
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction initiatePayment(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentRequest paymentRequest
    ) throws PaymentException {
        var effectiveValues = config.getEffectiveValues();

        var merchantId = (String) effectiveValues.get(MERCHANT_ID_FIELD);
        if (StringUtils.isNullOrEmpty(merchantId)) {
            throw new PaymentMissingDataException("Verkäufer-ID", paymentProviderEntity);
        }

        var projectId = (String) effectiveValues.get(PROJECT_ID_FIELD);
        if (StringUtils.isNullOrEmpty(projectId)) {
            throw new PaymentMissingDataException("Projekt-ID", paymentProviderEntity);
        }

        var passwordSecret = getPasswordSecret(paymentProviderEntity, config);
        var paymentUrl = getPaymentUrl(config);

        var notifyUrl = paymentRequest
                .getRedirectUrl()
                .replace("redirect", "notify");

        var giroPayPaymentRequest = GiroPayPaymentRequest
                .valueOf(paymentRequest, merchantId, projectId, passwordSecret, notifyUrl);

        var xFormUrlEncoded = giroPayPaymentRequest.toApplicationXWwwFormUrlEncoded();

        auditService.create()
                .withSystem()
                .setMessage("Eine Zahlungsanforderung wurde an GiroCheckout übermittelt.")
                .setMetadata(Map.of(
                        "paymentProviderKey", String.valueOf(paymentProviderEntity.getKey()),
                        "paymentProviderName", paymentProviderEntity.getName(),
                        "requestBody", xFormUrlEncoded
                )).log();

        HttpResponse<String> response;
        try {
            response = httpService
                    .post(
                            URI.create(paymentUrl),
                            xFormUrlEncoded,
                            HttpServiceHeaders
                                    .create()
                                    .withContentType(HttpServiceHeaders.APPLICATION_X_WWW_FORM_URLENCODED)
                    );
        } catch (HttpConnectionException e) {
            throw new PaymentHttpRequestException(e, paymentProviderEntity, xFormUrlEncoded);
        }

        if (response.statusCode() != 200) {
            throw new PaymentHttpRequestException(
                    response.statusCode(),
                    paymentProviderEntity,
                    xFormUrlEncoded,
                    response.body()
            );
        }

        var objectMapper = JsonMapperFactory
                .getInstance();

        GiroPaymentStartResponse transaction;
        try {
            transaction = objectMapper
                    .readValue(response.body(), GiroPaymentStartResponse.class);
        } catch (JacksonException e) {
            throw new PaymentSerializationException(e, "Die Antwort des Zahlungsanbieters konnte nicht verarbeitet werden.", response.body(), paymentProviderEntity);
        }

        if (transaction.getRc() != 0) {
            throw new PaymentHttpRequestException(
                    transaction.getRc(),
                    paymentProviderEntity,
                    xFormUrlEncoded,
                    response.body()
            );
        }

        return transaction.toXBezahldienstePaymentTransaction(paymentRequest, paymentUrl);
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction onPaymentResultPull(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentTransaction paymentRequest
    ) throws PaymentException {
        // No implementation for checkPaymentStatus because GiroCheckout has no API for this
        return paymentRequest;
    }

    @Nonnull
    @Override
    public XBezahldienstePaymentTransaction onPaymentResultPush(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config,
            @Nonnull XBezahldienstePaymentTransaction paymentTransaction,
            @Nonnull Map<String, Object> callbackData
    ) throws PaymentException {
        var objectMapper = JsonMapperFactory
                .getInstance();
        var callbackResponse = objectMapper
                .convertValue(callbackData, GiroPayCallbackResponse.class);

        var projectPassword = getPasswordSecret(paymentProviderEntity, config);

        String desiredHash;
        try {
            desiredHash = GiroPayCallbackResponse.generateHash(callbackResponse, projectPassword);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new PaymentException(
                    e,
                    "Der Prüfwert für die Callback-Antwort des Zahlungsanbieters %s (%s) konnte nicht erzeugt werden.",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey()
            );
        }

        if (!desiredHash.equals(callbackResponse.getGcHash())) {
            throw new PaymentException(
                    "Die Prüfsumme der Zahlungsrückmeldung des Zahlungsanbieters %s (%s) stimmt nicht mit dem erwarteten Wert überein.",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey()
            );
        }

        // The hash only proves that GiroCheckout signed the result, not for which transaction. GiroCheckout appends the
        // signed result to the redirect URL of the payer, so the result of one transaction must not settle another.
        if (!isResultOfTransaction(callbackResponse, paymentTransaction)) {
            throw new PaymentException(
                    "Die Callback-Antwort des Zahlungsanbieters %s (%s) gehört nicht zu dieser Zahlungstransaktion.",
                    paymentProviderEntity.getName(),
                    paymentProviderEntity.getKey()
            );
        }

        var updatedPaymentInformation = callbackResponse.toXBezahldienstePaymentInformation(paymentTransaction.getPaymentInformation());

        paymentTransaction.setPaymentInformation(updatedPaymentInformation);

        return paymentTransaction;
    }


    private static boolean isResultOfTransaction(@Nonnull GiroPayCallbackResponse callbackResponse,
                                                 @Nonnull XBezahldienstePaymentTransaction paymentTransaction) {
        var paymentRequest = paymentTransaction.getPaymentRequest();
        var paymentInformation = paymentTransaction.getPaymentInformation();
        if (paymentRequest == null
                || paymentInformation == null
                || paymentRequest.getGrosAmount() == null
                || callbackResponse.getGcMerchantTxId() == null
                || callbackResponse.getGcReference() == null) {
            return false;
        }

        return callbackResponse.getGcMerchantTxId().equals(paymentRequest.getRequestId())
                && callbackResponse.getGcReference().equals(paymentInformation.getTransactionId())
                && callbackResponse.getGcAmount() == GiroPayPaymentRequest.toCents(paymentRequest.getGrosAmount())
                && Objects.equals(callbackResponse.getGcCurrency(), paymentRequest.getCurrency());
    }

    /**
     * Connections saved before GiroCheckout 2.0 have no system and keep using the legacy system.
     */
    @Nonnull
    private static String getPaymentUrl(@Nonnull DerivedRuntimeElementData config) {
        // Map.of rejects null keys, so a missing value must not reach the lookup.
        var system = Objects.requireNonNullElse(config.getEffectiveValues().get(SYSTEM_FIELD), LEGACY_SYSTEM);
        return PAYMENT_URLS.getOrDefault(system, PAYMENT_URLS.get(LEGACY_SYSTEM));
    }

    @Nonnull
    private String getPasswordSecret(
            @Nonnull PaymentProviderEntity paymentProviderEntity,
            @Nonnull DerivedRuntimeElementData config
    ) throws PaymentMissingDataException {
        var passwordSecretField = (String) config.getEffectiveValues().get(PROJECT_PASSWORD_FIELD);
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
