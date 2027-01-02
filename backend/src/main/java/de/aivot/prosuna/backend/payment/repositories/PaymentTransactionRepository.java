package de.aivot.prosuna.backend.payment.repositories;

import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import jakarta.annotation.Nonnull;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

public interface PaymentTransactionRepository extends JpaRepository<PaymentTransactionEntity, String>, JpaSpecificationExecutor<PaymentTransactionEntity> {
    @Nonnull
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PaymentTransactionEntity> findForUpdateByKey(@Nonnull String key);

    @Nonnull
    List<PaymentTransactionEntity> findAllByNotificationPendingTrue();

    Optional<PaymentTransactionEntity> findFirstByRedirectUrlOrderByCreatedDesc(String redirectUrl);
}
