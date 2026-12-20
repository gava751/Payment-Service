package com.innowise.paymentservice.repository;

import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.domain.PaymentStatus;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface PaymentRepository extends MongoRepository<PaymentEntity, String>, PaymentRepositoryCustom {

    boolean existsByOrderIdAndStatusIn(String orderId, Collection<PaymentStatus> statuses);

    List<PaymentEntity> findByStatusAndTimestampBefore(PaymentStatus status, Instant timestamp);
}
