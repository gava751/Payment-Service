package com.innowise.paymentservice.service;

import com.innowise.paymentservice.domain.PaymentStatus;
import com.innowise.paymentservice.dto.CreatePaymentRequest;
import com.innowise.paymentservice.dto.PaymentResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;

public interface PaymentService {

    PaymentResponse createPayment(Long userId, CreatePaymentRequest request);

    PaymentResponse getPayment(Long callerUserId, boolean callerIsAdmin, String paymentId);

    Page<PaymentResponse> getPayments(Long callerUserId, boolean callerIsAdmin,
                                      Long userId, String orderId, PaymentStatus status,
                                      Pageable pageable);

    BigDecimal sumByUser(Long callerUserId, boolean callerIsAdmin, Long userId, Instant from, Instant to);

    BigDecimal sumAllUsers(Instant from, Instant to);
}
