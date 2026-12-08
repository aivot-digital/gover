package de.aivot.prosuna.backend.plugins.core.v1.payment.models;

import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;

/**
 * Form parameters of a request that starts a GiroCheckout payment, in the order of the GiroCheckout API: the hash is
 * built over the values in this order.
 */
public class GiroPayPaymentRequest {
    private final LinkedHashMap<String, Object> parameters = new LinkedHashMap<>();

    private GiroPayPaymentRequest() {
    }

    /**
     * Converts an amount to the cents that GiroCheckout expects and reports back.
     */
    public static int toCents(BigDecimal amount) {
        return amount.multiply(BigDecimal.valueOf(100)).intValue();
    }

    /**
     * Starts a payment with a single payment method (transaction/start).
     */
    public static GiroPayPaymentRequest forTransactionStart(XBezahldienstePaymentRequest xRequest, String merchantId, String projectId, String giroPayPassword, String notifyUrl) {
        var gRequest = withPayment(xRequest, merchantId, projectId);
        gRequest.parameters.put("urlRedirect", xRequest.getRedirectUrl());
        gRequest.parameters.put("urlNotify", notifyUrl);
        return gRequest.signedWith(giroPayPassword);
    }

    /**
     * Starts a payment on a payment page, where payers choose between several payment methods (paypage/init).
     */
    public static GiroPayPaymentRequest forPaymentPage(XBezahldienstePaymentRequest xRequest, String merchantId, String projectId, String giroPayPassword, String notifyUrl, boolean test) {
        var gRequest = withPayment(xRequest, merchantId, projectId);
        // A transaction records one result. If payers could try again on the same page after a failed attempt, a later
        // success would arrive for a payment that has already failed.
        gRequest.parameters.put("single", 1);
        gRequest.parameters.put("test", test ? 1 : 0);
        // Prosuna reads the result from the parameters GiroCheckout appends, so all outcomes return to the same URL.
        gRequest.parameters.put("successUrl", xRequest.getRedirectUrl());
        gRequest.parameters.put("backUrl", xRequest.getRedirectUrl());
        gRequest.parameters.put("failUrl", xRequest.getRedirectUrl());
        gRequest.parameters.put("notifyUrl", notifyUrl);
        return gRequest.signedWith(giroPayPassword);
    }

    private static GiroPayPaymentRequest withPayment(XBezahldienstePaymentRequest xRequest, String merchantId, String projectId) {
        var gRequest = new GiroPayPaymentRequest();
        gRequest.parameters.put("merchantId", Integer.parseInt(merchantId));
        gRequest.parameters.put("projectId", Integer.parseInt(projectId));
        gRequest.parameters.put("merchantTxId", xRequest.getRequestId());
        gRequest.parameters.put("amount", toCents(xRequest.getGrosAmount()));
        gRequest.parameters.put("currency", xRequest.getCurrency());
        gRequest.parameters.put("purpose", xRequest.getPurpose());
        return gRequest;
    }

    private GiroPayPaymentRequest signedWith(String projectPassword) {
        if (parameters.containsValue(null)) {
            throw new IllegalArgumentException("Die Prüfsumme der Zahlungsanforderung kann nicht berechnet werden, weil Pflichtangaben fehlen.");
        }

        var values = parameters
                .values()
                .stream()
                .map(String::valueOf)
                .collect(Collectors.joining());

        try {
            var mac = Mac.getInstance("HmacMD5");
            mac.init(new SecretKeySpec(projectPassword.getBytes(StandardCharsets.UTF_8), "HmacMD5"));
            var digest = mac.doFinal(values.getBytes(StandardCharsets.UTF_8));
            var hash = new StringBuilder();
            for (byte b : digest) {
                hash.append(String.format("%02x", b));
            }
            parameters.put("hash", hash.toString());
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new RuntimeException(e);
        }

        return this;
    }

    public String toApplicationXWwwFormUrlEncoded() {
        // GiroCheckout 2.0 rejects malformed parameters, e.g. unencoded spaces in the purpose. The hash is built over
        // the unencoded values.
        return parameters
                .entrySet()
                .stream()
                .map(entry -> entry.getKey() + "=" + URLEncoder.encode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
