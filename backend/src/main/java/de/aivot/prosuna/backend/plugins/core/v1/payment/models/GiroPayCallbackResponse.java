package de.aivot.prosuna.backend.plugins.core.v1.payment.models;

import de.aivot.prosuna.backend.enums.XBezahldienstPaymentMethod;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;

public class GiroPayCallbackResponse {
    public static final String RESULT_PAYMENT_SUCCESS = "4000";

    // The parameters of a result in the order in which GiroCheckout builds its hash. Payment pages also report the
    // payment method, transaction type and project used, and may report masked card or account details.
    private static final List<String> HASHED_PARAMETERS = List.of(
            "gcPaymethod", "gcType", "gcProjectId",
            "gcReference", "gcMerchantTxId", "gcBackendTxId", "gcAmount", "gcCurrency", "gcResultPayment",
            "gcPkn", "gcCardnumber", "gcCardExpDate", "gcAccountHolder", "gcIban"
    );

    private String gcReference;
    private String gcMerchantTxId;
    private String gcBackendTxId;
    private int gcAmount;
    private String gcCurrency;
    private String gcResultPayment;
    private String gcHash;

    public XBezahldienstePaymentInformation toXBezahldienstePaymentInformation(XBezahldienstePaymentInformation xInfoEx) {
        var xInfo = new XBezahldienstePaymentInformation();

        if (RESULT_PAYMENT_SUCCESS.equals(gcResultPayment)) {
            xInfo.setStatus(XBezahldienstStatus.PAYED);
        } else {
            xInfo.setStatus(XBezahldienstStatus.FAILED);
        }

        xInfo.setStatusDetail(gcResultPayment);
        xInfo.setTransactionId(gcReference);
        xInfo.setTransactionReference(gcReference);
        xInfo.setTransactionRedirectUrl(null);
        // GiroCheckout 2.0 no longer offers giropay. transaction/start does not report the payment method used, and the
        // number a payment page reports is not mapped.
        xInfo.setPaymentMethod(XBezahldienstPaymentMethod.OTHER);
        xInfo.setPaymentMethodDetail(null);
        xInfo.setTransactionTimestamp(xInfoEx.getTransactionTimestamp());
        xInfo.setTransactionUrl(xInfoEx.getTransactionUrl());

        return xInfo;
    }

    /**
     * Builds the hash that GiroCheckout appends to a result, from the values of the parameters it reported.
     */
    public static String generateHash(Map<String, Object> callbackData, String projectPassword) throws NoSuchAlgorithmException, InvalidKeyException {
        StringBuilder sb = new StringBuilder();
        for (var parameter : HASHED_PARAMETERS) {
            var value = callbackData.get(parameter);
            if (value != null) {
                sb.append(value);
            }
        }

        Mac mac = Mac.getInstance("HmacMD5");
        SecretKeySpec secretKeySpec = new SecretKeySpec(projectPassword.getBytes(StandardCharsets.UTF_8), "HmacMD5");
        mac.init(secretKeySpec);
        byte[] digest = mac.doFinal(sb.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder hash = new StringBuilder();
        for (byte b : digest) {
            hash.append(String.format("%02x", b));
        }

        return hash.toString();
    }

    public String getGcReference() {
        return gcReference;
    }

    public void setGcReference(String gcReference) {
        this.gcReference = gcReference;
    }

    public String getGcMerchantTxId() {
        return gcMerchantTxId;
    }

    public void setGcMerchantTxId(String gcMerchantTxId) {
        this.gcMerchantTxId = gcMerchantTxId;
    }

    public String getGcBackendTxId() {
        return gcBackendTxId;
    }

    public void setGcBackendTxId(String gcBackendTxId) {
        this.gcBackendTxId = gcBackendTxId;
    }

    public int getGcAmount() {
        return gcAmount;
    }

    public void setGcAmount(int gcAmount) {
        this.gcAmount = gcAmount;
    }

    public String getGcCurrency() {
        return gcCurrency;
    }

    public void setGcCurrency(String gcCurrency) {
        this.gcCurrency = gcCurrency;
    }

    public String getGcResultPayment() {
        return gcResultPayment;
    }

    public void setGcResultPayment(String gcResultPayment) {
        this.gcResultPayment = gcResultPayment;
    }

    public String getGcHash() {
        return gcHash;
    }

    public void setGcHash(String gcHash) {
        this.gcHash = gcHash;
    }
}