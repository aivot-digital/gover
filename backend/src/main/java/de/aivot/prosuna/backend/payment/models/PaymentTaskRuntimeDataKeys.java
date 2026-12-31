package de.aivot.prosuna.backend.payment.models;

/**
 * Runtime data keys used by process tasks that wait for a payment transaction.
 */
public final class PaymentTaskRuntimeDataKeys {
    public static final String PAYMENT_PAYLOAD = "paymentPayload";
    /** Is part of public addresses, so the export of an instance removes it from messages. */
    public static final String PAYMENT_TRANSACTION_KEY = "paymentTransaction";
    /** The ID that every payment provider receives with the payment, so staff can look for it there. */
    public static final String PAYMENT_REQUEST_ID = "paymentRequestId";

    private PaymentTaskRuntimeDataKeys() {
    }
}
