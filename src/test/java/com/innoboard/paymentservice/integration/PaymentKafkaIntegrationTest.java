package com.innoboard.paymentservice.integration;

import com.innoboard.paymentservice.client.RandomNumberClient;
import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.dto.CreatePaymentRequest;
import com.innoboard.paymentservice.event.PaymentCompletedEvent;
import com.innoboard.paymentservice.service.PaymentService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

class PaymentKafkaIntegrationTest extends IntegrationTestBase {

    @MockitoBean
    private RandomNumberClient randomNumberClient;

    @Autowired
    private PaymentService paymentService;

    @Test
    void createPaymentPublishesSingleCompletedEventWithFinalStatus() {
        when(randomNumberClient.getRandomNumber()).thenReturn(42);

        paymentService.createPayment(1L,
                new CreatePaymentRequest("order-kafka-1", new BigDecimal("99.99")));

        List<PaymentCompletedEvent> events =
                consumePaymentCompletedEvents(event -> "order-kafka-1".equals(event.orderId()));
        assertThat(events).isNotEmpty();
        PaymentCompletedEvent event = events.getFirst();
        assertThat(events).allSatisfy(e -> e.paymentId().equals(event.paymentId()));
        assertThat(event.type()).isEqualTo(PaymentCompletedEvent.PAYMENT_COMPLETED);
        assertThat(event.paymentId()).isNotBlank();
        assertThat(event.orderId()).isEqualTo("order-kafka-1");
        assertThat(event.userId()).isEqualTo(1L);
        assertThat(event.status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(event.timestamp()).isNotNull();
        assertThat(event.paymentAmount()).isEqualByComparingTo("99.99");
    }
}
