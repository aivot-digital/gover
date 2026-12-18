package de.aivot.prosuna.backend.plugins.core.v1.payment;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.audit.services.AuditLogService;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.enums.XBezahldienstPaymentMethod;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentMissingDataException;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.plugins.core.v1.payment.models.GiroPayCallbackResponse;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GirocheckoutPaymentProviderDefinitionV1Test {
    private static final String PROJECT_PASSWORD = "project-password";
    private static final String MERCHANT_TX_ID = "request-1";
    private static final String REFERENCE = "giro-reference-1";
    // paypage/init returns the ID of the payment page; the result of the payment made on it carries another ID.
    private static final String PAYMENT_REFERENCE = "giro-payment-1";
    private static final String REDIRECT_URL = "https://prosuna.example/api/public/payment-transaction-callback/key-1/redirect/";
    private static final String PRODUCTION_URL = "https://payment.girocheckout.de/girocheckout/v2/transaction/start";

    private JsonMapper previousMapper;
    private GirocheckoutPaymentProviderDefinitionV1 definition;
    private DerivedRuntimeElementData config;
    private EffectiveElementValues effectiveValues;
    private HttpService httpService;

    @BeforeEach
    void setUp() throws Exception {
        previousMapper = JsonMapperTestUtils.installMapper();

        var secretKey = UUID.randomUUID();
        var secretEntity = mock(SecretEntity.class);
        var secretService = mock(SecretService.class);
        when(secretService.retrieve(secretKey)).thenReturn(Optional.of(secretEntity));
        when(secretService.decrypt(secretEntity)).thenReturn(PROJECT_PASSWORD);

        httpService = mock(HttpService.class);
        definition = new GirocheckoutPaymentProviderDefinitionV1(
                new AuditService(mock(AuditLogService.class)),
                secretService,
                httpService
        );

        effectiveValues = new EffectiveElementValues();
        effectiveValues.put("projectPasswordSecret", secretKey.toString());
        config = new DerivedRuntimeElementData(effectiveValues, new ComputedElementStates());
    }

    @AfterEach
    void tearDown() {
        JsonMapperTestUtils.restoreMapper(previousMapper);
    }

    @Test
    void acceptsTheSignedResultOfTheTransaction() throws Exception {
        var result = definition.onPaymentResultPush(
                new PaymentProviderEntity(),
                config,
                createTransaction(),
                createSignedCallback(callback -> {
                })
        );

        assertEquals(XBezahldienstStatus.PAYED, result.getPaymentInformation().getStatus());
        assertEquals(XBezahldienstPaymentMethod.OTHER, result.getPaymentInformation().getPaymentMethod());
    }

    @Test
    void preselectsSettingsThatPassTheRequiredCheck() throws Exception {
        var derived = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                new AssetSelectionValidationService(mock(AssetRepository.class))
        ).derive(definition.getPaymentConfigLayout(), new AuthoredElementValues());

        assertEquals("paymentMethod", derived.getEffectiveValues().get("connectionType"));
        assertNull(derived.getElementStates().get("connectionType").getError());
        assertEquals("v2", derived.getEffectiveValues().get("system"));
        assertNull(derived.getElementStates().get("system").getError());
    }

    @ParameterizedTest
    @CsvSource(value = {
            "NULL,          NULL,    " + PRODUCTION_URL,
            // Saved with the previous system, which GiroCheckout shut down.
            "paymentMethod, legacy,  " + PRODUCTION_URL,
            "paymentMethod, v2,      " + PRODUCTION_URL,
            "paymentMethod, v2-test, https://preprod-payment.girocheckout.de/girocheckout/v2/transaction/start",
            "paymentPage,   NULL,    https://payment.girocheckout.de/girocheckout/v2/paypage/init",
            "paymentPage,   v2,      https://payment.girocheckout.de/girocheckout/v2/paypage/init",
            "paymentPage,   v2-test, https://preprod-payment.girocheckout.de/girocheckout/v2/paypage/init"
    }, nullValues = "NULL")
    void startsThePaymentAtTheSelectedSystem(String connectionType, String system, String expectedUrl) throws Exception {
        if (connectionType != null) {
            effectiveValues.put("connectionType", connectionType);
        }
        if (system != null) {
            effectiveValues.put("system", system);
        }
        respondWithStartedTransaction();

        var transaction = definition.initiatePayment(createProvider(), config, createStartRequest());

        verify(httpService).post(eq(URI.create(expectedUrl)), any(), any());
        assertEquals(URI.create(expectedUrl), transaction.getPaymentInformation().getTransactionUrl());
        assertEquals(URI.create("https://payment.example/pay"), transaction.getPaymentInformation().getTransactionRedirectUrl());
        assertEquals(XBezahldienstPaymentMethod.OTHER, transaction.getPaymentInformation().getPaymentMethod());
    }

    @ParameterizedTest
    @CsvSource({
            "v2,      0",
            "v2-test, 1"
    })
    void sendsThePaymentPageRequestSignedInTheDocumentedOrder(String system, String test) throws Exception {
        effectiveValues.put("connectionType", "paymentPage");
        effectiveValues.put("system", system);
        respondWithStartedTransaction();

        definition.initiatePayment(createProvider(), config, createStartRequest());

        var body = ArgumentCaptor.forClass(String.class);
        verify(httpService).post(any(), body.capture(), any());
        var values = parseForm(body.getValue());
        var notifyUrl = REDIRECT_URL.replace("redirect", "notify");
        assertEquals(
                List.of("merchantId", "projectId", "merchantTxId", "amount", "currency", "purpose", "single", "test",
                        "successUrl", "backUrl", "failUrl", "notifyUrl", "hash"),
                List.copyOf(values.keySet())
        );
        assertEquals("5678", values.get("projectId"));
        assertEquals(test, values.get("test"));
        assertEquals(REDIRECT_URL, values.get("successUrl"));
        assertEquals(REDIRECT_URL, values.get("backUrl"));
        assertEquals(REDIRECT_URL, values.get("failUrl"));
        assertEquals(notifyUrl, values.get("notifyUrl"));
        assertEquals(
                hmacMd5("1234567" + "5678" + MERCHANT_TX_ID + "1250" + "EUR" + "Antrag 123" + "1" + test
                        + REDIRECT_URL + REDIRECT_URL + REDIRECT_URL + notifyUrl),
                values.get("hash")
        );
    }

    @Test
    void doesNotStartAPaymentPageWithThePaymentMethodId() throws Exception {
        effectiveValues.put("connectionType", "paymentPage");
        respondWithStartedTransaction();
        effectiveValues.remove("paymentPageId");

        assertThrows(PaymentMissingDataException.class,
                () -> definition.initiatePayment(createProvider(), config, createStartRequest()));
    }

    @Test
    void acceptsTheSignedResultOfAPaymentPage() throws Exception {
        var result = definition.onPaymentResultPush(new PaymentProviderEntity(), config, createPaymentPageTransaction(),
                createSignedPaymentPageCallback(MERCHANT_TX_ID));

        assertEquals(XBezahldienstStatus.PAYED, result.getPaymentInformation().getStatus());
        assertEquals(PAYMENT_REFERENCE, result.getPaymentInformation().getTransactionId());
    }

    @Test
    void rejectsTheSignedPaymentPageResultOfAnotherMerchantTransaction() throws Exception {
        var callback = createSignedPaymentPageCallback("request-2");

        assertThrows(PaymentException.class, () -> definition.onPaymentResultPush(
                new PaymentProviderEntity(),
                config,
                createPaymentPageTransaction(),
                callback
        ));
    }

    @Test
    void sendsEncodedFormValuesSignedOverTheUnencodedValues() throws Exception {
        respondWithStartedTransaction();

        definition.initiatePayment(createProvider(), config, createStartRequest());

        var body = ArgumentCaptor.forClass(String.class);
        verify(httpService).post(any(), body.capture(), any());
        assertTrue(body.getValue().contains("purpose=Antrag+123"), body.getValue());
        assertTrue(body.getValue().contains("urlRedirect=https%3A%2F%2Fprosuna.example%2F"), body.getValue());

        var values = parseForm(body.getValue());
        var notifyUrl = REDIRECT_URL.replace("redirect", "notify");
        assertEquals(REDIRECT_URL, values.get("urlRedirect"));
        assertEquals(notifyUrl, values.get("urlNotify"));
        assertEquals("Antrag 123", values.get("purpose"));
        assertEquals(
                hmacMd5("1234567" + "1234" + MERCHANT_TX_ID + "1250" + "EUR" + "Antrag 123" + REDIRECT_URL + notifyUrl),
                values.get("hash")
        );
    }

    @Test
    void rejectsTheSignedResultOfAnotherMerchantTransaction() throws Exception {
        var callback = createSignedCallback(response -> response.setGcMerchantTxId("request-2"));

        assertThrows(PaymentException.class, () -> definition.onPaymentResultPush(
                new PaymentProviderEntity(),
                config,
                createTransaction(),
                callback
        ));
    }

    @Test
    void rejectsTheSignedResultOfAnotherGiroCheckoutTransaction() throws Exception {
        var callback = createSignedCallback(response -> response.setGcReference("giro-reference-2"));

        assertThrows(PaymentException.class, () -> definition.onPaymentResultPush(
                new PaymentProviderEntity(),
                config,
                createTransaction(),
                callback
        ));
    }

    @Test
    void rejectsASignedResultWithAnotherAmount() throws Exception {
        var callback = createSignedCallback(response -> response.setGcAmount(100));

        assertThrows(PaymentException.class, () -> definition.onPaymentResultPush(
                new PaymentProviderEntity(),
                config,
                createTransaction(),
                callback
        ));
    }

    @Test
    void rejectsASignedResultWithAnotherCurrency() throws Exception {
        var callback = createSignedCallback(response -> response.setGcCurrency("USD"));

        assertThrows(PaymentException.class, () -> definition.onPaymentResultPush(
                new PaymentProviderEntity(),
                config,
                createTransaction(),
                callback
        ));
    }

    @Test
    void rejectsAResultWithAnInvalidHash() throws Exception {
        var callback = createSignedCallback(response -> {
        });
        callback.put("gcHash", "invalid");

        assertThrows(PaymentException.class, () -> definition.onPaymentResultPush(
                new PaymentProviderEntity(),
                config,
                createTransaction(),
                callback
        ));
    }

    @SuppressWarnings("unchecked")
    private void respondWithStartedTransaction() throws Exception {
        effectiveValues.put("sellerId", "1234567");
        effectiveValues.put("projectId", "1234");
        effectiveValues.put("paymentPageId", "5678");

        // transaction/start returns the address to send the payer to as redirect, paypage/init as url.
        var redirectKey = "paymentPage".equals(effectiveValues.get("connectionType")) ? "url" : "redirect";
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"rc\":0,\"msg\":\"\",\"reference\":\"" + REFERENCE + "\",\"" + redirectKey + "\":\"https://payment.example/pay\"}");
        when(httpService.post(any(), any(), any())).thenReturn(response);
    }

    private static Map<String, String> parseForm(String body) {
        return Arrays.stream(body.split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(
                        pair -> pair[0],
                        pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8),
                        (first, second) -> second,
                        LinkedHashMap::new
                ));
    }

    private static PaymentProviderEntity createProvider() {
        var provider = new PaymentProviderEntity();
        provider.setName("GiroCheckout Musterstadt");
        return provider;
    }

    private static XBezahldienstePaymentRequest createStartRequest() {
        var paymentRequest = new XBezahldienstePaymentRequest();
        paymentRequest.setRequestId(MERCHANT_TX_ID);
        paymentRequest.setGrosAmount(new BigDecimal("12.50"));
        paymentRequest.setCurrency("EUR");
        paymentRequest.setPurpose("Antrag 123");
        paymentRequest.setRedirectUrl(REDIRECT_URL);
        return paymentRequest;
    }

    // Computed independently of GiroPayPaymentRequest, as GiroCheckout documents it: HMAC-MD5 over the values in order.
    private static String hmacMd5(String value) throws Exception {
        var mac = Mac.getInstance("HmacMD5");
        mac.init(new SecretKeySpec(PROJECT_PASSWORD.getBytes(StandardCharsets.UTF_8), "HmacMD5"));
        return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static XBezahldienstePaymentTransaction createTransaction() {
        var paymentRequest = new XBezahldienstePaymentRequest();
        paymentRequest.setRequestId(MERCHANT_TX_ID);
        paymentRequest.setGrosAmount(new BigDecimal("12.50"));
        paymentRequest.setCurrency("EUR");

        var paymentInformation = new XBezahldienstePaymentInformation();
        paymentInformation.setTransactionId(REFERENCE);
        paymentInformation.setStatus(XBezahldienstStatus.INITIAL);

        var transaction = new XBezahldienstePaymentTransaction();
        transaction.setPaymentRequest(paymentRequest);
        transaction.setPaymentInformation(paymentInformation);
        return transaction;
    }

    private static XBezahldienstePaymentTransaction createPaymentPageTransaction() {
        var transaction = createTransaction();
        transaction.getPaymentInformation().setTransactionUrl(URI.create("https://payment.girocheckout.de/girocheckout/v2/paypage/init"));
        return transaction;
    }

    /**
     * Creates a successful payment result of a payment page, which also reports the payment method, transaction type
     * and project used, and signs it like GiroCheckout does.
     */
    private static Map<String, Object> createSignedPaymentPageCallback(String merchantTxId) throws Exception {
        var callback = new HashMap<String, Object>();
        callback.put("gcPaymethod", "11");
        callback.put("gcType", "SALE");
        callback.put("gcProjectId", "4321");
        callback.put("gcReference", PAYMENT_REFERENCE);
        callback.put("gcMerchantTxId", merchantTxId);
        callback.put("gcBackendTxId", "backend-1");
        callback.put("gcAmount", "1250");
        callback.put("gcCurrency", "EUR");
        callback.put("gcResultPayment", GiroPayCallbackResponse.RESULT_PAYMENT_SUCCESS);
        callback.put("gcHash", hmacMd5("11" + "SALE" + "4321" + PAYMENT_REFERENCE + merchantTxId + "backend-1" + "1250" + "EUR"
                + GiroPayCallbackResponse.RESULT_PAYMENT_SUCCESS));
        return callback;
    }

    /**
     * Creates a successful payment result for the transaction, applies the change and signs the result, like
     * GiroCheckout signs every result it reports.
     */
    private static Map<String, Object> createSignedCallback(Consumer<GiroPayCallbackResponse> change) throws Exception {
        var response = new GiroPayCallbackResponse();
        response.setGcReference(REFERENCE);
        response.setGcMerchantTxId(MERCHANT_TX_ID);
        response.setGcBackendTxId("backend-1");
        response.setGcAmount(1250);
        response.setGcCurrency("EUR");
        response.setGcResultPayment(GiroPayCallbackResponse.RESULT_PAYMENT_SUCCESS);
        change.accept(response);

        var callback = new HashMap<String, Object>();
        callback.put("gcReference", response.getGcReference());
        callback.put("gcMerchantTxId", response.getGcMerchantTxId());
        callback.put("gcBackendTxId", response.getGcBackendTxId());
        callback.put("gcAmount", response.getGcAmount());
        callback.put("gcCurrency", response.getGcCurrency());
        callback.put("gcResultPayment", response.getGcResultPayment());
        callback.put("gcHash", hmacMd5(response.getGcReference() + response.getGcMerchantTxId() + response.getGcBackendTxId()
                + response.getGcAmount() + response.getGcCurrency() + response.getGcResultPayment()));
        return callback;
    }
}
