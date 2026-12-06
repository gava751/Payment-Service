package com.innoboard.paymentservice.service.impl;

import com.innoboard.paymentservice.client.RandomNumberClient;
import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.event.PaymentEventPublisher;
import com.innoboard.paymentservice.repository.PaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Asynchronous finalization of a PENDING payment: draws the random number
 * (with retries), stores the terminal status and publishes the
 * {@code PAYMENT_COMPLETED} event. Runs on its own thread, outside any
 * transaction: this deployment uses standalone MongoDB, which has no
 * multi-document transactions without a replica set, so each step is a single
 * atomic document write and cross-step recovery is the job of the scheduled
 * recovery job (stale PENDING re-finalization, unsent event republication).
 */
@Component
@Slf4j
public class PaymentFinalizationProcessor {

    public static final int MAX_ATTEMPTS = 3;
    static final long RETRY_BACKOFF_MILLIS = 500;

    private final PaymentRepository paymentRepository;
    private final RandomNumberClient randomNumberClient;
    private final PaymentEventPublisher paymentEventPublisher;

    public PaymentFinalizationProcessor(PaymentRepository paymentRepository,
                                        RandomNumberClient randomNumberClient,
                                        PaymentEventPublisher paymentEventPublisher) {
        this.paymentRepository = paymentRepository;
        this.randomNumberClient = randomNumberClient;
        this.paymentEventPublisher = paymentEventPublisher;
    }

    @Async
    public void finalizePayment(String paymentId) {
        paymentRepository.findById(paymentId).ifPresent(this::complete);
    }

    /**
     * Draws the number, stores the terminal status and publishes the event. If
     * saving or publishing fails here, the payment either stays PENDING (the
     * recovery job re-finalizes it later) or keeps {@code event_sent = false}
     * (the recovery job republishes it later) - no state is lost.
     */
    private void complete(PaymentEntity payment) {
        int randomNumber;
        try {
            randomNumber = drawNumberWithRetry(payment);
        } catch (RuntimeException e) {
            log.error("Random number API unavailable after {} attempts, payment {} marked FAILED",
                    MAX_ATTEMPTS, payment.getId(), e);
            randomNumber = 1;
        }
        payment.setStatus(randomNumber % 2 == 0 ? PaymentStatus.SUCCESS : PaymentStatus.FAILED);
        paymentRepository.save(payment);
        paymentEventPublisher.publish(payment);
        log.info("Payment {} finalized as {}", payment.getId(), payment.getStatus());
    }

    private int drawNumberWithRetry(PaymentEntity payment) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return randomNumberClient.getRandomNumber();
            } catch (RuntimeException e) {
                lastFailure = e;
                log.warn("Attempt {}/{} to draw a random number for payment {} failed: {}",
                        attempt, MAX_ATTEMPTS, payment.getId(), e.getMessage());
                if (attempt < MAX_ATTEMPTS) {
                    sleepBeforeRetry();
                }
            }
        }
        throw lastFailure;
    }

    private void sleepBeforeRetry() {
        try {
            Thread.sleep(RETRY_BACKOFF_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrying payment finalization", e);
        }
    }
}
