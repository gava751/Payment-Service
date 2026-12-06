package com.innoboard.paymentservice.service;

import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.event.PaymentEventPublisher;
import com.innoboard.paymentservice.repository.PaymentRepository;
import com.innoboard.paymentservice.service.impl.PaymentFinalizationProcessor;
import com.innoboard.paymentservice.service.impl.PaymentRecoveryJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Payment recovery job")
class PaymentRecoveryJobTest {

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentFinalizationProcessor finalizationProcessor;

    @Mock
    private PaymentEventPublisher paymentEventPublisher;

    private PaymentRecoveryJob job;

    @BeforeEach
    void setUp() {
        job = new PaymentRecoveryJob(paymentRepository, finalizationProcessor,
                paymentEventPublisher, Duration.ofSeconds(60));
    }

    private PaymentEntity payment(String id, String orderId, PaymentStatus status, boolean eventSent) {
        return PaymentEntity.builder()
                .id(id)
                .orderId(orderId)
                .userId(1L)
                .status(status)
                .timestamp(Instant.now())
                .eventSent(eventSent)
                .build();
    }

    @Test
    void republishesResultsOfFinalPaymentsWithoutConfirmedDelivery() {
        PaymentEntity unsent = payment("pay-1", "order-1", PaymentStatus.SUCCESS, false);
        when(paymentRepository.findByStatusInAndEventSentFalse(
                List.of(PaymentStatus.SUCCESS, PaymentStatus.FAILED)))
                .thenReturn(List.of(unsent));

        job.resendUnsentEvents();

        verify(paymentEventPublisher).publish(unsent);
    }

    @Test
    void doesNothingWhenEveryResultWasDelivered() {
        when(paymentRepository.findByStatusInAndEventSentFalse(any())).thenReturn(List.of());

        job.resendUnsentEvents();

        verifyNoInteractions(paymentEventPublisher, finalizationProcessor);
    }

    @Test
    void refinalizesStalePendingPayments() {
        PaymentEntity stale = payment("pay-2", "order-2", PaymentStatus.PENDING, false);
        when(paymentRepository.findByStatusAndTimestampBefore(
                eq(PaymentStatus.PENDING), any(Instant.class)))
                .thenReturn(List.of(stale));

        job.refinalizeStalePending();

        verify(finalizationProcessor).finalizePayment("pay-2");
        verifyNoInteractions(paymentEventPublisher);
    }
}
