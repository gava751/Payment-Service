package com.innowise.paymentservice.mapper;

import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.dto.CreatePaymentRequest;
import com.innowise.paymentservice.dto.PaymentResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface PaymentMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "userId", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "timestamp", ignore = true)
    @Mapping(target = "eventSent", ignore = true)
    @Mapping(target = "finalizedAt", ignore = true)
    PaymentEntity toEntity(CreatePaymentRequest request);

    PaymentResponse toResponse(PaymentEntity entity);
}
