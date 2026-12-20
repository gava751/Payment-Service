package com.innowise.paymentservice.repository;

import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.domain.PaymentStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface PaymentRepositoryCustom {

    Page<PaymentEntity> findPayments(Long userId, String orderId, PaymentStatus status, Pageable pageable);

    BigDecimal sumByUserIdAndTimestampBetween(Long userId, Instant from, Instant to);

    BigDecimal sumByTimestampBetween(Instant from, Instant to);

    /**
     * Atomically writes the terminal status only if the payment is still
     * PENDING, acting as a claim: a concurrent or repeated finalization of the
     * same payment does not overwrite the first result.
     *
     * @return true when this call performed the transition
     */
    boolean finalizeIfPending(String id, PaymentStatus target, Instant finalizedAt);

    /**
     * Marks the event as delivered with an atomic single-field update: a full
     * save from the producer thread could overwrite a concurrent change or
     * resurrect a deleted document.
     */
    boolean markEventSent(String id);

    /** Final payments whose result was never confirmed as delivered, older than the resend grace period. */
    List<PaymentEntity> findUnsentResultsOlderThan(Instant threshold);
}
