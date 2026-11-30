package com.innoboard.paymentservice.integration;

import com.innoboard.paymentservice.domain.PaymentEntity;
import com.innoboard.paymentservice.domain.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentRepositoryIntegrationTest extends IntegrationTestBase {

    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-02-01T00:00:00Z");
    private static final Pageable PAGEABLE = PageRequest.of(0, 10);

    private PaymentEntity payment(Long userId, String orderId, PaymentStatus status, Instant timestamp, String amount) {
        return PaymentEntity.builder()
                .userId(userId)
                .orderId(orderId)
                .status(status)
                .timestamp(timestamp)
                .paymentAmount(new BigDecimal(amount))
                .build();
    }

    private void seed() {
        paymentRepository.saveAll(List.of(
                payment(1L, "order-1", PaymentStatus.SUCCESS, Instant.parse("2026-01-05T10:00:00Z"), "100.00"),
                payment(1L, "order-2", PaymentStatus.FAILED, Instant.parse("2026-01-15T10:00:00Z"), "200.00"),
                payment(1L, "order-3", PaymentStatus.SUCCESS, Instant.parse("2026-03-01T10:00:00Z"), "300.00"),
                payment(2L, "order-4", PaymentStatus.SUCCESS, FROM, "50.00"),
                payment(2L, "order-5", PaymentStatus.FAILED, TO, "75.00")
        ));
    }

    @Test
    void createAssignsGeneratedIdAndUsesSchemaFieldNames() {
        PaymentEntity saved = paymentRepository.save(
                payment(1L, "order-1", PaymentStatus.SUCCESS, Instant.parse("2026-01-05T10:00:00Z"), "100.50"));

        assertThat(saved.getId()).isNotBlank();

        PaymentEntity loaded = paymentRepository.findById(saved.getId()).orElseThrow();
        assertThat(loaded.getOrderId()).isEqualTo("order-1");
        assertThat(loaded.getUserId()).isEqualTo(1L);
        assertThat(loaded.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(loaded.getTimestamp()).isEqualTo(Instant.parse("2026-01-05T10:00:00Z"));
        assertThat(loaded.getPaymentAmount()).isEqualByComparingTo("100.50");

        org.bson.Document raw = mongoTemplate.getDb().getCollection("payments").find().first();
        assertThat(raw).containsKeys("order_id", "user_id", "status", "timestamp", "payment_amount");
    }

    @Test
    void findPaymentsFiltersByUserIdOnly() {
        seed();

        Page<PaymentEntity> result = paymentRepository.findPayments(1L, null, null, PAGEABLE);

        assertThat(result.getContent()).hasSize(3)
                .allSatisfy(p -> assertThat(p.getUserId()).isEqualTo(1L));
        assertThat(result.getTotalElements()).isEqualTo(3);
    }

    @Test
    void findPaymentsFiltersByOrderIdOnly() {
        seed();

        Page<PaymentEntity> result = paymentRepository.findPayments(null, "order-2", null, PAGEABLE);

        assertThat(result.getContent()).hasSize(1)
                .first()
                .satisfies(p -> {
                    assertThat(p.getOrderId()).isEqualTo("order-2");
                    assertThat(p.getPaymentAmount()).isEqualByComparingTo("200.00");
                });
    }

    @Test
    void findPaymentsFiltersByStatusOnly() {
        seed();

        Page<PaymentEntity> result = paymentRepository.findPayments(null, null, PaymentStatus.FAILED, PAGEABLE);

        assertThat(result.getContent()).hasSize(2)
                .allSatisfy(p -> assertThat(p.getStatus()).isEqualTo(PaymentStatus.FAILED));
    }

    @Test
    void findPaymentsCombinesUserIdAndStatus() {
        seed();

        Page<PaymentEntity> result = paymentRepository.findPayments(1L, null, PaymentStatus.SUCCESS, PAGEABLE);

        assertThat(result.getContent()).hasSize(2)
                .allSatisfy(p -> {
                    assertThat(p.getUserId()).isEqualTo(1L);
                    assertThat(p.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
                });
    }

    @Test
    void findPaymentsCombinesAllFilters() {
        seed();

        Page<PaymentEntity> result = paymentRepository.findPayments(2L, "order-4", PaymentStatus.SUCCESS, PAGEABLE);

        assertThat(result.getContent()).hasSize(1)
                .first()
                .satisfies(p -> assertThat(p.getPaymentAmount()).isEqualByComparingTo("50.00"));
    }

    @Test
    void findPaymentsWithoutFiltersReturnsAllSortedByTimestamp() {
        seed();

        Page<PaymentEntity> result = paymentRepository.findPayments(null, null, null, PAGEABLE);

        assertThat(result.getContent()).hasSize(5);
        assertThat(result.getContent()).isSortedAccordingTo(Comparator.comparing(PaymentEntity::getTimestamp));
    }

    @Test
    void findPaymentsAppliesPageable() {
        seed();

        Page<PaymentEntity> firstPage = paymentRepository.findPayments(null, null, null,
                PageRequest.of(0, 2, Sort.by(Sort.Direction.ASC, "timestamp")));
        Page<PaymentEntity> secondPage = paymentRepository.findPayments(null, null, null,
                PageRequest.of(1, 2, Sort.by(Sort.Direction.ASC, "timestamp")));

        assertThat(firstPage.getTotalElements()).isEqualTo(5);
        assertThat(firstPage.getContent()).hasSize(2);
        assertThat(secondPage.getContent()).hasSize(2);
        assertThat(firstPage.getContent().getFirst().getTimestamp())
                .isBefore(secondPage.getContent().getFirst().getTimestamp());
    }

    @Test
    void sumByUserCountsSuccessOnlyWithinRangeBoundaries() {
        seed();

        BigDecimal sum = paymentRepository.sumByUserIdAndTimestampBetween(1L, FROM, TO);

        assertThat(sum).isEqualByComparingTo("100.00");
    }

    @Test
    void sumForAllUsersAggregatesSuccessOnly() {
        seed();

        BigDecimal sum = paymentRepository.sumByTimestampBetween(FROM, TO);

        assertThat(sum).isEqualByComparingTo("150.00");
    }

    @Test
    void sumsReturnZeroWhenRangeHasNoPayments() {
        seed();

        BigDecimal userSum = paymentRepository.sumByUserIdAndTimestampBetween(1L,
                Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-02-01T00:00:00Z"));
        BigDecimal allSum = paymentRepository.sumByTimestampBetween(
                Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-02-01T00:00:00Z"));

        assertThat(userSum).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(allSum).isEqualByComparingTo(BigDecimal.ZERO);
    }
}
