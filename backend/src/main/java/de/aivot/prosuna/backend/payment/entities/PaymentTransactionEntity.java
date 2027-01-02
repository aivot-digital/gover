package de.aivot.prosuna.backend.payment.entities;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_transactions")
public class PaymentTransactionEntity {
    @JsonIgnore
    public static final int KEY_LENGTH = 128;

    @Id
    @Column(length = 128)
    private String key;

    @NotNull
    private UUID paymentProviderKey;

    @NotNull
    @JdbcTypeCode(SqlTypes.JSON)
    private XBezahldienstePaymentRequest paymentRequest;

    /** Missing until the provider has answered the request that creates the payment. */
    @JdbcTypeCode(SqlTypes.JSON)
    private XBezahldienstePaymentInformation paymentInformation;

    private String paymentError;

    /** The current status is stored, but the change listeners have not processed it yet. */
    private boolean notificationPending;

    @NotNull
    private String redirectUrl;

    @NotNull
    private Instant created;

    @NotNull
    private Instant updated;

    @PrePersist
    public void prePersist() {
        created = Instant.now();
        updated = Instant.now();
    }

    @PreUpdate
    public void preUpdate() {
        updated = Instant.now();
    }

    @Nonnull
    public Boolean hasError() {
        return StringUtils.isNotNullOrEmpty(paymentError);
    }

    @Nonnull
    public XBezahldienstStatus getStatus() {
        return paymentInformation != null ? paymentInformation.getStatus() : XBezahldienstStatus.INITIAL;
    }

    public String getKey() {
        return key;
    }

    public PaymentTransactionEntity setKey(String key) {
        this.key = key;
        return this;
    }

    public UUID getPaymentProviderKey() {
        return paymentProviderKey;
    }

    public PaymentTransactionEntity setPaymentProviderKey(UUID paymentProviderKey) {
        this.paymentProviderKey = paymentProviderKey;
        return this;
    }

    public XBezahldienstePaymentRequest getPaymentRequest() {
        return paymentRequest;
    }

    public PaymentTransactionEntity setPaymentRequest(XBezahldienstePaymentRequest paymentRequest) {
        this.paymentRequest = paymentRequest;
        return this;
    }

    @Nullable
    public XBezahldienstePaymentInformation getPaymentInformation() {
        return paymentInformation;
    }

    public PaymentTransactionEntity setPaymentInformation(XBezahldienstePaymentInformation paymentInformation) {
        this.paymentInformation = paymentInformation;
        return this;
    }

    public Instant getCreated() {
        return created;
    }

    public PaymentTransactionEntity setCreated(Instant created) {
        this.created = created;
        return this;
    }

    public Instant getUpdated() {
        return updated;
    }

    public PaymentTransactionEntity setUpdated(Instant updated) {
        this.updated = updated;
        return this;
    }

    public String getRedirectUrl() {
        return redirectUrl;
    }

    public PaymentTransactionEntity setRedirectUrl(String redirectUrl) {
        this.redirectUrl = redirectUrl;
        return this;
    }

    public String getPaymentError() {
        return paymentError;
    }

    public PaymentTransactionEntity setPaymentError(String paymentError) {
        this.paymentError = paymentError;
        return this;
    }

    public boolean isNotificationPending() {
        return notificationPending;
    }

    public PaymentTransactionEntity setNotificationPending(boolean notificationPending) {
        this.notificationPending = notificationPending;
        return this;
    }
}
