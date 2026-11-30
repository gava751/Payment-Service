package com.innoboard.paymentservice.repository;

import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;

public interface PaymentRepositoryCustom {

    Page<PaymentEntity> findPayments(Long userId, String orderId, PaymentStatus status, Pageable pageable);

    BigDecimal sumByUserIdAndTimestampBetween(Long userId, Instant from, Instant to);

    BigDecimal sumByTimestampBetween(Instant from, Instant to);
}
