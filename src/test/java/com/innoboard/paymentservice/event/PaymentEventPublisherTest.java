package com.innoboard.paymentservice.event;

import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.repository.PaymentRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentEventPublisherTest {

    private static final String PAYMENT_EVENTS_TOPIC = "payment-events";

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private PaymentRepository paymentRepository;

    private PaymentEventPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new PaymentEventPublisher(kafkaTemplate, new ObjectMapper(), paymentRepository, PAYMENT_EVENTS_TOPIC);
    }

    private PaymentEntity payment(PaymentStatus status) {
        return PaymentEntity.builder()
                .id("pay-1")
                .orderId("order-1")
                .userId(1L)
                .status(status)
                .timestamp(Instant.parse("2026-11-21T12:00:00Z"))
                .paymentAmount(new BigDecimal("100.50"))
                .build();
    }

    @Test
    void publishesCompletedEventWithTypeKeyedByOrderId() {
        when(kafkaTemplate.send(anyString(), anyString(), any(String.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        publisher.publish(payment(PaymentStatus.SUCCESS));

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq(PAYMENT_EVENTS_TOPIC), eq("order-1"), payloadCaptor.capture());
        PaymentCompletedEvent event = new ObjectMapper()
                .readValue(payloadCaptor.getValue(), PaymentCompletedEvent.class);
        assertThat(event.type()).isEqualTo(PaymentCompletedEvent.PAYMENT_COMPLETED);
        assertThat(event.paymentId()).isEqualTo("pay-1");
        assertThat(event.orderId()).isEqualTo("order-1");
        assertThat(event.userId()).isEqualTo(1L);
        assertThat(event.status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(event.timestamp()).isEqualTo(Instant.parse("2026-11-21T12:00:00Z"));
        assertThat(event.paymentAmount()).isEqualByComparingTo("100.50");
        ArgumentCaptor<PaymentEntity> paymentCaptor = ArgumentCaptor.forClass(PaymentEntity.class);
        verify(paymentRepository).save(paymentCaptor.capture());
        assertThat(paymentCaptor.getValue().isEventSent()).isTrue();
    }

    @Test
    void sendFailureDoesNotThrowAndKeepsPaymentUnsent() {
        when(kafkaTemplate.send(anyString(), anyString(), any(String.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        PaymentEntity payment = payment(PaymentStatus.FAILED);

        assertThatCode(() -> publisher.publish(payment))
                .doesNotThrowAnyException();

        verify(paymentRepository, never()).save(any(PaymentEntity.class));
        assertThat(payment.isEventSent()).isFalse();
    }
}
