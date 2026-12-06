package com.innoboard.paymentservice.service.impl;

import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.dto.CreatePaymentRequest;
import com.innoboard.paymentservice.dto.PaymentResponse;
import com.innoboard.paymentservice.exception.InvalidDateRangeException;
import com.innoboard.paymentservice.exception.PaymentAlreadyExistsException;
import com.innoboard.paymentservice.exception.PaymentNotFoundException;
import com.innoboard.paymentservice.mapper.PaymentMapper;
import com.innoboard.paymentservice.repository.PaymentRepository;
import com.innoboard.paymentservice.service.PaymentService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Service
public class PaymentServiceImpl implements PaymentService {

    private final PaymentRepository paymentRepository;
    private final PaymentMapper paymentMapper;
    private final PaymentFinalizationProcessor finalizationProcessor;

    public PaymentServiceImpl(PaymentRepository paymentRepository, PaymentMapper paymentMapper,
                              PaymentFinalizationProcessor finalizationProcessor) {
        this.paymentRepository = paymentRepository;
        this.paymentMapper = paymentMapper;
        this.finalizationProcessor = finalizationProcessor;
    }

    /**
     * Creates a PENDING payment and triggers asynchronous finalization. The
     * write path relies on single-document atomicity: this deployment runs
     * standalone MongoDB without a replica set, so MongoTransactionManager is
     * not available and multi-document transactions cannot be used. Atomicity
     * between the Mongo save and the Kafka publish is achieved by the
     * {@code event_sent} flag and the scheduled recovery job instead of a
     * transaction (see {@link PaymentFinalizationProcessor}).
     *
     * @throws com.innoboard.paymentservice.exception.PaymentAlreadyExistsException
     *         when a PENDING or SUCCESS payment already exists for the order
     */
    @Override
    public PaymentResponse createPayment(Long userId, CreatePaymentRequest request) {
        if (paymentRepository.existsByOrderIdAndStatusIn(request.orderId(),
                List.of(PaymentStatus.PENDING, PaymentStatus.SUCCESS))) {
            throw new PaymentAlreadyExistsException(request.orderId());
        }
        PaymentEntity payment = paymentMapper.toEntity(request);
        payment.setUserId(userId);
        payment.setStatus(PaymentStatus.PENDING);
        payment.setTimestamp(Instant.now());
        paymentRepository.save(payment);
        finalizationProcessor.finalizePayment(payment.getId());
        return paymentMapper.toResponse(payment);
    }

    @Override
    public PaymentResponse getPayment(Long callerUserId, boolean callerIsAdmin, String paymentId) {
        PaymentEntity payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(paymentId));
        if (!callerIsAdmin && !payment.getUserId().equals(callerUserId)) {
            throw new AccessDeniedException("Payment of another user cannot be accessed");
        }
        return paymentMapper.toResponse(payment);
    }

    @Override
    public Page<PaymentResponse> getPayments(Long callerUserId, boolean callerIsAdmin,
                                             Long userId, String orderId, PaymentStatus status,
                                             Pageable pageable) {
        Long effectiveUserId = callerIsAdmin ? userId : callerUserId;
        return paymentRepository.findPayments(effectiveUserId, orderId, status, pageable)
                .map(paymentMapper::toResponse);
    }

    @Override
    public BigDecimal sumByUser(Long callerUserId, boolean callerIsAdmin, Long userId, Instant from, Instant to) {
        if (!callerIsAdmin && !userId.equals(callerUserId)) {
            throw new AccessDeniedException("Summary of another user cannot be accessed");
        }
        validateRange(from, to);
        return paymentRepository.sumByUserIdAndTimestampBetween(userId, from, to);
    }

    @Override
    public BigDecimal sumAllUsers(Instant from, Instant to) {
        validateRange(from, to);
        return paymentRepository.sumByTimestampBetween(from, to);
    }

    private void validateRange(Instant from, Instant to) {
        if (from.isAfter(to)) {
            throw new InvalidDateRangeException("'from' must not be after 'to'");
        }
    }
}
