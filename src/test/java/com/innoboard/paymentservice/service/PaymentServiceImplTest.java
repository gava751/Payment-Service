package com.innoboard.paymentservice.service;

import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.dto.CreatePaymentRequest;
import com.innoboard.paymentservice.dto.PaymentResponse;
import com.innoboard.paymentservice.exception.InvalidDateRangeException;
import com.innoboard.paymentservice.exception.PaymentAlreadyExistsException;
import com.innoboard.paymentservice.exception.PaymentNotFoundException;
import com.innoboard.paymentservice.mapper.PaymentMapper;
import com.innoboard.paymentservice.repository.PaymentRepository;
import com.innoboard.paymentservice.service.impl.PaymentFinalizationProcessor;
import com.innoboard.paymentservice.service.impl.PaymentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceImplTest {

    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-02-01T00:00:00Z");
    private static final Long USER_ID = 1L;
    private static final Pageable PAGEABLE = PageRequest.of(0, 10);

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentMapper paymentMapper;

    @Mock
    private PaymentFinalizationProcessor finalizationProcessor;

    private PaymentServiceImpl paymentService;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentServiceImpl(paymentRepository, paymentMapper, finalizationProcessor);
    }

    private CreatePaymentRequest request() {
        return new CreatePaymentRequest("order-1", new BigDecimal("100.50"));
    }

    private PaymentEntity entity(CreatePaymentRequest request) {
        return PaymentEntity.builder()
                .orderId(request.orderId())
                .paymentAmount(request.paymentAmount())
                .build();
    }

    private PaymentResponse responseOf(PaymentEntity entity) {
        return new PaymentResponse(entity.getId(), entity.getOrderId(), entity.getUserId(),
                entity.getStatus(), entity.getTimestamp(), entity.getPaymentAmount());
    }

    @Test
    void createPaymentUsesJwtUserIdSavesPendingAndTriggersFinalization() {
        CreatePaymentRequest request = request();
        when(paymentRepository.existsByOrderIdAndStatusIn("order-1",
                List.of(PaymentStatus.PENDING, PaymentStatus.SUCCESS))).thenReturn(false);
        when(paymentMapper.toEntity(request)).thenReturn(entity(request));
        when(paymentRepository.save(any(PaymentEntity.class))).thenAnswer(invocation -> {
            PaymentEntity saved = invocation.getArgument(0);
            saved.setId("pay-1");
            return saved;
        });
        when(paymentMapper.toResponse(any(PaymentEntity.class)))
                .thenAnswer(invocation -> responseOf(invocation.getArgument(0, PaymentEntity.class)));

        PaymentResponse response = paymentService.createPayment(USER_ID, request);

        assertThat(response.id()).isEqualTo("pay-1");
        assertThat(response.userId()).isEqualTo(USER_ID);
        assertThat(response.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(response.timestamp()).isNotNull();

        ArgumentCaptor<PaymentEntity> saveCaptor = ArgumentCaptor.forClass(PaymentEntity.class);
        verify(paymentRepository).save(saveCaptor.capture());
        assertThat(saveCaptor.getValue().getUserId()).isEqualTo(USER_ID);
        assertThat(saveCaptor.getValue().getStatus()).isEqualTo(PaymentStatus.PENDING);
        verify(finalizationProcessor).finalizePayment("pay-1");
    }

    @Test
    void createPaymentRejectsDuplicatePendingOrSuccessfulPayment() {
        when(paymentRepository.existsByOrderIdAndStatusIn("order-1",
                List.of(PaymentStatus.PENDING, PaymentStatus.SUCCESS))).thenReturn(true);

        assertThatThrownBy(() -> paymentService.createPayment(USER_ID, request()))
                .isInstanceOf(PaymentAlreadyExistsException.class)
                .hasMessage("A PENDING or SUCCESS payment for order order-1 already exists");

        verifyNoInteractions(paymentMapper, finalizationProcessor);
        verify(paymentRepository, never()).save(any(PaymentEntity.class));
    }

    @Test
    void createPaymentPropagatesSaveFailureWithoutFinalizing() {
        when(paymentRepository.existsByOrderIdAndStatusIn("order-1",
                List.of(PaymentStatus.PENDING, PaymentStatus.SUCCESS))).thenReturn(false);
        when(paymentMapper.toEntity(request())).thenReturn(entity(request()));
        doThrow(new IllegalStateException("mongo down"))
                .when(paymentRepository).save(any(PaymentEntity.class));

        assertThatThrownBy(() -> paymentService.createPayment(USER_ID, request()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("mongo down");

        verifyNoInteractions(finalizationProcessor);
    }

    @Test
    void getPaymentReturnsPaymentForOwner() {
        PaymentEntity payment = entity(request());
        payment.setId("pay-1");
        payment.setUserId(USER_ID);
        payment.setStatus(PaymentStatus.SUCCESS);
        when(paymentRepository.findById("pay-1")).thenReturn(Optional.of(payment));
        when(paymentMapper.toResponse(payment)).thenReturn(responseOf(payment));

        PaymentResponse response = paymentService.getPayment(USER_ID, false, "pay-1");

        assertThat(response.id()).isEqualTo("pay-1");
    }

    @Test
    void getPaymentReturnsPaymentForAdminRegardlessOfOwner() {
        PaymentEntity payment = entity(request());
        payment.setId("pay-1");
        payment.setUserId(42L);
        payment.setStatus(PaymentStatus.SUCCESS);
        when(paymentRepository.findById("pay-1")).thenReturn(Optional.of(payment));
        when(paymentMapper.toResponse(payment)).thenReturn(responseOf(payment));

        PaymentResponse response = paymentService.getPayment(USER_ID, true, "pay-1");

        assertThat(response.userId()).isEqualTo(42L);
    }

    @Test
    void getPaymentThrowsNotFoundForMissingPayment() {
        when(paymentRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> paymentService.getPayment(USER_ID, false, "missing"))
                .isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void getPaymentThrowsAccessDeniedForAnotherUsersPayment() {
        PaymentEntity payment = entity(request());
        payment.setId("pay-1");
        payment.setUserId(42L);
        when(paymentRepository.findById("pay-1")).thenReturn(Optional.of(payment));

        assertThatThrownBy(() -> paymentService.getPayment(USER_ID, false, "pay-1"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void getPaymentsForcesOwnUserIdFilterForNonAdmin() {
        PaymentEntity entity = entity(request());
        entity.setUserId(USER_ID);
        entity.setStatus(PaymentStatus.SUCCESS);
        when(paymentRepository.findPayments(USER_ID, "order-1", PaymentStatus.SUCCESS, PAGEABLE))
                .thenReturn(new PageImpl<>(List.of(entity), PAGEABLE, 1));
        when(paymentMapper.toResponse(entity)).thenReturn(responseOf(entity));

        Page<PaymentResponse> result = paymentService.getPayments(
                USER_ID, false, 999L, "order-1", PaymentStatus.SUCCESS, PAGEABLE);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().orderId()).isEqualTo("order-1");
    }

    @Test
    void getPaymentsForAdminUsesRequestedUserIdFilter() {
        when(paymentRepository.findPayments(7L, null, null, PAGEABLE))
                .thenReturn(new PageImpl<>(List.of(), PAGEABLE, 0));

        Page<PaymentResponse> result = paymentService.getPayments(
                USER_ID, true, 7L, null, null, PAGEABLE);

        assertThat(result.getContent()).isEmpty();
    }

    @Test
    void sumByUserDelegatesToRepository() {
        when(paymentRepository.sumByUserIdAndTimestampBetween(USER_ID, FROM, TO))
                .thenReturn(new BigDecimal("300.00"));

        BigDecimal sum = paymentService.sumByUser(USER_ID, false, USER_ID, FROM, TO);

        assertThat(sum).isEqualByComparingTo("300.00");
    }

    @Test
    void sumByUserForNonAdminRejectsForeignUserId() {
        assertThatThrownBy(() -> paymentService.sumByUser(USER_ID, false, 999L, FROM, TO))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void sumAllUsersDelegatesToRepository() {
        when(paymentRepository.sumByTimestampBetween(FROM, TO)).thenReturn(new BigDecimal("425.00"));

        BigDecimal sum = paymentService.sumAllUsers(FROM, TO);

        assertThat(sum).isEqualByComparingTo("425.00");
    }

    @Test
    void sumByUserRejectsReversedRange() {
        assertThatThrownBy(() -> paymentService.sumByUser(USER_ID, false, USER_ID, TO, FROM))
                .isInstanceOf(InvalidDateRangeException.class)
                .hasMessage("'from' must not be after 'to'");

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void sumAllUsersRejectsReversedRange() {
        assertThatThrownBy(() -> paymentService.sumAllUsers(TO, FROM))
                .isInstanceOf(InvalidDateRangeException.class);

        verifyNoInteractions(paymentRepository);
    }
}
