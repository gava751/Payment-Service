package com.innowise.paymentservice.service.impl;

import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.domain.PaymentStatus;
import com.innowise.paymentservice.event.PaymentEventPublisher;
import com.innowise.paymentservice.repository.PaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@Slf4j
public class PaymentRecoveryJob {

    private final PaymentRepository paymentRepository;
    private final PaymentFinalizationProcessor finalizationProcessor;
    private final PaymentEventPublisher paymentEventPublisher;
    private final java.time.Duration pendingStaleDuration;
    private final java.time.Duration resendGraceDuration;

    public PaymentRecoveryJob(PaymentRepository paymentRepository,
                              PaymentFinalizationProcessor finalizationProcessor,
                              PaymentEventPublisher paymentEventPublisher,
                              @Value("${app.recovery.pending-stale-duration:PT1M}")
                              java.time.Duration pendingStaleDuration,
                              @Value("${app.recovery.resend-grace-duration:PT10S}")
                              java.time.Duration resendGraceDuration) {
        this.paymentRepository = paymentRepository;
        this.finalizationProcessor = finalizationProcessor;
        this.paymentEventPublisher = paymentEventPublisher;
        this.pendingStaleDuration = pendingStaleDuration;
        this.resendGraceDuration = resendGraceDuration;
    }

    /**
     * Republishes {@code PAYMENT_COMPLETED} for final payments whose
     * {@code event_sent} flag is still false, but only after a grace period
     * past {@code finalized_at}: a send that is still in flight is not
     * duplicated. Every payment is processed independently, so one failure
     * does not stop the rest. Delivery is at-least-once; the Order Service
     * consumer is idempotent for already processed orders.
     */
    @Scheduled(fixedDelayString = "${app.recovery.event-resend-delay:PT30S}")
    public void resendUnsentEvents() {
        Instant graceBefore = Instant.now().minus(resendGraceDuration);
        for (PaymentEntity payment : paymentRepository.findUnsentResultsOlderThan(graceBefore)) {
            log.info("Recovery: republishing result of payment {} for order {}", payment.getId(), payment.getOrderId());
            try {
                paymentEventPublisher.publish(payment);
            } catch (RuntimeException e) {
                log.error("Recovery: failed to republish payment {} (order {}), will retry next cycle",
                        payment.getId(), payment.getOrderId(), e);
            }
        }
    }

    /**
     * Re-finalizes PENDING payments older than {@code pending-stale-duration}:
     * a crash or restart between the save and the asynchronous finalization can
     * no longer leave a payment pending forever.
     */
    @Scheduled(fixedDelayString = "${app.recovery.pending-recheck-delay:PT30S}")
    public void refinalizeStalePending() {
        Instant staleBefore = Instant.now().minus(pendingStaleDuration);
        for (PaymentEntity payment : paymentRepository
                .findByStatusAndTimestampBefore(PaymentStatus.PENDING, staleBefore)) {
            log.info("Recovery: re-finalizing stale PENDING payment {} for order {}",
                    payment.getId(), payment.getOrderId());
            finalizationProcessor.finalizePayment(payment.getId());
        }
    }
}
