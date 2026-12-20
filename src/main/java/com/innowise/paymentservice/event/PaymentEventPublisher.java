package com.innowise.paymentservice.event;

import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.repository.PaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@Slf4j
public class PaymentEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final PaymentRepository paymentRepository;
    private final String paymentEventsTopic;

    public PaymentEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper,
                                 PaymentRepository paymentRepository,
                                 @Value("${app.kafka.topics.payment-events}") String paymentEventsTopic) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.paymentRepository = paymentRepository;
        this.paymentEventsTopic = paymentEventsTopic;
    }

    /**
     * Publishes the final {@code PAYMENT_COMPLETED} event and marks it as
     * delivered with an atomic single-field update after a successful send
     * (a full save from the producer thread could overwrite a concurrent
     * change). A failed send is logged here and retried later by the
     * scheduled recovery job, which republishes every final payment whose
     * {@code event_sent} flag is still false.
     *
     * @param payment the payment in a terminal state (SUCCESS or FAILED)
     */
    public void publish(PaymentEntity payment) {
        PaymentCompletedEvent event = new PaymentCompletedEvent(
                PaymentCompletedEvent.PAYMENT_COMPLETED,
                payment.getId(), payment.getOrderId(), payment.getUserId(),
                payment.getStatus(), payment.getTimestamp(), payment.getPaymentAmount());
        String payload = objectMapper.writeValueAsString(event);
        kafkaTemplate.send(paymentEventsTopic, event.orderId(), payload)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Kafka send failed for payment {} (order {}): the recovery job will retry",
                                event.paymentId(), event.orderId(), ex);
                    } else {
                        log.info("PaymentCompletedEvent sent for payment {} to order {} with status {}",
                                event.paymentId(), event.orderId(), event.status());
                        paymentRepository.markEventSent(event.paymentId());
                    }
                });
    }
}
