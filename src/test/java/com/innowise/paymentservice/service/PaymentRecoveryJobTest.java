package com.innowise.paymentservice.service;

import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.domain.PaymentStatus;
import com.innowise.paymentservice.event.PaymentEventPublisher;
import com.innowise.paymentservice.repository.PaymentRepository;
import com.innowise.paymentservice.service.impl.PaymentFinalizationProcessor;
import com.innowise.paymentservice.service.impl.PaymentRecoveryJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.inOrder;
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
                paymentEventPublisher, Duration.ofSeconds(60), Duration.ofSeconds(10));
    }

    private PaymentEntity payment(String id, String orderId, PaymentStatus status, Instant finalizedAt) {
        return PaymentEntity.builder()
                .id(id)
                .orderId(orderId)
                .userId(1L)
                .status(status)
                .timestamp(Instant.now())
                .finalizedAt(finalizedAt)
                .eventSent(false)
                .build();
    }

    @Test
    void republishesOnlyResultsPastTheGracePeriod() {
        PaymentEntity old = payment("pay-1", "order-1", PaymentStatus.SUCCESS,
                Instant.now().minusSeconds(60));
        when(paymentRepository.findUnsentResultsOlderThan(any(Instant.class)))
                .thenReturn(List.of(old));

        job.resendUnsentEvents();

        verify(paymentEventPublisher).publish(old);
    }

    @Test
    void doesNothingWhenEveryResultWasDelivered() {
        when(paymentRepository.findUnsentResultsOlderThan(any(Instant.class))).thenReturn(List.of());

        job.resendUnsentEvents();

        verifyNoInteractions(paymentEventPublisher, finalizationProcessor);
    }

    @Test
    void oneFailingRepublishDoesNotStopTheRest() {
        PaymentEntity first = payment("pay-1", "order-1", PaymentStatus.FAILED,
                Instant.now().minusSeconds(60));
        PaymentEntity second = payment("pay-2", "order-2", PaymentStatus.SUCCESS,
                Instant.now().minusSeconds(60));
        when(paymentRepository.findUnsentResultsOlderThan(any(Instant.class)))
                .thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("broker down"))
                .when(paymentEventPublisher).publish(first);

        job.resendUnsentEvents();

        InOrder inOrder = inOrder(paymentEventPublisher);
        inOrder.verify(paymentEventPublisher).publish(first);
        inOrder.verify(paymentEventPublisher).publish(second);
    }

    @Test
    void refinalizesStalePendingPayments() {
        PaymentEntity stale = payment("pay-3", "order-3", PaymentStatus.PENDING, null);
        when(paymentRepository.findByStatusAndTimestampBefore(
                eq(PaymentStatus.PENDING), any(Instant.class)))
                .thenReturn(List.of(stale));

        job.refinalizeStalePending();

        verify(finalizationProcessor).finalizePayment("pay-3");
        verifyNoInteractions(paymentEventPublisher);
    }
}
