package com.innoboard.paymentservice.event;

import com.innoboard.paymentservice.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record PaymentCompletedEvent(
        String type,
        String paymentId,
        String orderId,
        Long userId,
        PaymentStatus status,
        Instant timestamp,
        BigDecimal paymentAmount
) {

    public static final String PAYMENT_COMPLETED = "PAYMENT_COMPLETED";
}
