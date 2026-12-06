package com.innoboard.paymentservice.service.impl;

import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.event.PaymentEventPublisher;
import com.innoboard.paymentservice.repository.PaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Component
@Slf4j
public class PaymentRecoveryJob {

    private final PaymentRepository paymentRepository;
    private final PaymentFinalizationProcessor finalizationProcessor;
    private final PaymentEventPublisher paymentEventPublisher;
    private final java.time.Duration pendingStaleDuration;

    public PaymentRecoveryJob(PaymentRepository paymentRepository,
                              PaymentFinalizationProcessor finalizationProcessor,
                              PaymentEventPublisher paymentEventPublisher,
                              @Value("${app.recovery.pending-stale-duration:PT1M}")
                              java.time.Duration pendingStaleDuration) {
        this.paymentRepository = paymentRepository;
        this.finalizationProcessor = finalizationProcessor;
        this.paymentEventPublisher = paymentEventPublisher;
        this.pendingStaleDuration = pendingStaleDuration;
    }

    /**
     * Republishes {@code PAYMENT_COMPLETED} for every final payment whose
     * {@code event_sent} flag is still false: a Kafka outage or an app restart
     * between the Mongo save and the send can no longer silently lose the
     * result. Delivery is at-least-once; the Order Service consumer is
     * idempotent for already processed orders.
     */
    @Scheduled(fixedDelayString = "${app.recovery.event-resend-delay:PT30S}")
    public void resendUnsentEvents() {
        for (PaymentEntity payment : paymentRepository
                .findByStatusInAndEventSentFalse(List.of(PaymentStatus.SUCCESS, PaymentStatus.FAILED))) {
            log.info("Recovery: republishing result of payment {} for order {}", payment.getId(), payment.getOrderId());
            paymentEventPublisher.publish(payment);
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
