package com.innowise.paymentservice.domain;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

@Document("payments")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentEntity {

    @Id
    private String id;

    @Field("order_id")
    private String orderId;

    @Field("user_id")
    private Long userId;

    @Field("status")
    private PaymentStatus status;

    @Field("timestamp")
    private Instant timestamp;

    @Field("payment_amount")
    private BigDecimal paymentAmount;

    /**
     * Delivery marker for the {@code PAYMENT_COMPLETED} event: set to true only
     * after a successful Kafka send. The scheduled recovery job republishes
     * final payments whose flag is still false, so a lost send is retried
     * instead of being silently dropped.
     */
    @Builder.Default
    @Field("event_sent")
    private boolean eventSent = false;

    /** Moment the terminal status was written; drives the resend grace period of the recovery job. */
    @Field("finalized_at")
    private Instant finalizedAt;
}
