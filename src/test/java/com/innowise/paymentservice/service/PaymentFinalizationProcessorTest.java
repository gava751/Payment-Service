package com.innowise.paymentservice.service;

import com.innowise.paymentservice.client.RandomNumberClient;
import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.domain.PaymentStatus;
import com.innowise.paymentservice.event.PaymentEventPublisher;
import com.innowise.paymentservice.exception.RandomNumberServiceUnavailableException;
import com.innowise.paymentservice.repository.PaymentRepository;
import com.innowise.paymentservice.service.impl.PaymentFinalizationProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentFinalizationProcessor: idempotent claim-based finalization")
class PaymentFinalizationProcessorTest {

    private static final String PAYMENT_ID = "pay-1";

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private RandomNumberClient randomNumberClient;

    @Mock
    private PaymentEventPublisher paymentEventPublisher;

    private PaymentFinalizationProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new PaymentFinalizationProcessor(paymentRepository, randomNumberClient, paymentEventPublisher);
    }

    private PaymentEntity pendingPayment() {
        return PaymentEntity.builder()
                .id(PAYMENT_ID)
                .orderId("order-1")
                .userId(1L)
                .status(PaymentStatus.PENDING)
                .timestamp(Instant.now())
                .paymentAmount(new BigDecimal("100.00"))
                .build();
    }

    private void claimSucceeds() {
        when(paymentRepository.finalizeIfPending(eq(PAYMENT_ID), any(PaymentStatus.class), any(Instant.class)))
                .thenReturn(true);
    }

    private PaymentStatus claimedStatus() {
        ArgumentCaptor<PaymentStatus> statusCaptor = ArgumentCaptor.forClass(PaymentStatus.class);
        verify(paymentRepository).finalizeIfPending(eq(PAYMENT_ID), statusCaptor.capture(), any(Instant.class));
        return statusCaptor.getValue();
    }

    @Test
    void evenNumberFinalizesPaymentAsSuccessAndPublishesEvent() {
        PaymentEntity payment = pendingPayment();
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));
        when(randomNumberClient.getRandomNumber()).thenReturn(42);
        claimSucceeds();

        processor.finalizePayment(PAYMENT_ID);

        assertThat(claimedStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(payment.getFinalizedAt()).isNotNull();
        verify(paymentEventPublisher).publish(payment);
        verify(paymentRepository, never()).save(any(PaymentEntity.class));
    }

    @Test
    void oddNumberFinalizesPaymentAsFailedAndPublishesEvent() {
        PaymentEntity payment = pendingPayment();
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));
        when(randomNumberClient.getRandomNumber()).thenReturn(7);
        claimSucceeds();

        processor.finalizePayment(PAYMENT_ID);

        assertThat(claimedStatus()).isEqualTo(PaymentStatus.FAILED);
        verify(paymentEventPublisher).publish(payment);
    }

    @Test
    void randomApiFailureRetriesThenMarksPaymentFailedAndPublishesEvent() {
        PaymentEntity payment = pendingPayment();
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));
        when(randomNumberClient.getRandomNumber())
                .thenThrow(new RandomNumberServiceUnavailableException())
                .thenThrow(new RandomNumberServiceUnavailableException())
                .thenThrow(new RandomNumberServiceUnavailableException());
        claimSucceeds();

        processor.finalizePayment(PAYMENT_ID);

        verify(randomNumberClient, times(PaymentFinalizationProcessor.MAX_ATTEMPTS)).getRandomNumber();
        assertThat(claimedStatus()).isEqualTo(PaymentStatus.FAILED);
        verify(paymentEventPublisher).publish(payment);
    }

    @Test
    void randomApiSucceedsAfterRetry() {
        PaymentEntity payment = pendingPayment();
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));
        when(randomNumberClient.getRandomNumber())
                .thenThrow(new RandomNumberServiceUnavailableException())
                .thenReturn(42);
        claimSucceeds();

        processor.finalizePayment(PAYMENT_ID);

        assertThat(claimedStatus()).isEqualTo(PaymentStatus.SUCCESS);
        verify(paymentEventPublisher).publish(payment);
    }

    @Test
    void finalizedPaymentIsNotRedrawn() {
        PaymentEntity payment = pendingPayment();
        payment.setStatus(PaymentStatus.SUCCESS);
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));

        processor.finalizePayment(PAYMENT_ID);

        verifyNoInteractions(randomNumberClient, paymentEventPublisher);
        verify(paymentRepository, never()).finalizeIfPending(any(), any(), any());
    }

    @Test
    void lostClaimStopsSecondFinalizationWithoutPublishing() {
        PaymentEntity payment = pendingPayment();
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(Optional.of(payment));
        when(randomNumberClient.getRandomNumber()).thenReturn(42);
        when(paymentRepository.finalizeIfPending(eq(PAYMENT_ID), any(PaymentStatus.class), any(Instant.class)))
                .thenReturn(false);

        processor.finalizePayment(PAYMENT_ID);

        verify(randomNumberClient, times(1)).getRandomNumber();
        verify(paymentEventPublisher, never()).publish(any(PaymentEntity.class));
    }

    @Test
    void missingPaymentIsIgnored() {
        when(paymentRepository.findById(PAYMENT_ID)).thenReturn(java.util.Optional.empty());

        processor.finalizePayment(PAYMENT_ID);

        verifyNoInteractions(randomNumberClient);
        verifyNoInteractions(paymentEventPublisher);
        verify(paymentRepository).findById(PAYMENT_ID);
    }
}
