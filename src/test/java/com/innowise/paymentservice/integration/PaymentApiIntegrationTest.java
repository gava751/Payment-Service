package com.innowise.paymentservice.integration;

import com.innowise.paymentservice.domain.PaymentEntity;
import com.innowise.paymentservice.domain.PaymentStatus;
import com.innowise.paymentservice.event.PaymentCompletedEvent;
import com.innowise.paymentservice.service.impl.PaymentRecoveryJob;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PaymentApiIntegrationTest extends IntegrationTestBase {

    @org.springframework.beans.factory.annotation.Autowired
    private PaymentRecoveryJob recoveryJob;

    private void stubNumber(String body) {
        stubFailure(200, body);
    }

    private void stubFailure(int status, String body) {
        RANDOM_API.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo("/"))
                .willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                        .withStatus(status).withBody(body)));
    }

    @Test
    void createPaymentReturnsAcceptedWithPendingThenFinalizesAsynchronously() throws Exception {
        stubNumber("42");

        mockMvc.perform(post("/api/payments")
                        .with(userToken(1L))
                        .contentType("application/json")
                        .content("""
                                {"orderId":"order-it-1","paymentAmount":149.99}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.orderId").value("order-it-1"))
                .andExpect(jsonPath("$.userId").value(1))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.paymentAmount").value(149.99));

        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500))
                .until(() -> paymentRepository.findPayments(1L, null, null,
                        org.springframework.data.domain.PageRequest.of(0, 10)).stream()
                        .anyMatch(p -> p.getStatus() == PaymentStatus.SUCCESS));

        List<PaymentEntity> stored = paymentRepository.findPayments(1L, null, null,
                org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(stored).hasSize(1);
        assertThat(stored.getFirst().getPaymentAmount()).isEqualByComparingTo("149.99");
    }

    @Test
    void createPaymentPublishesOnlyFinalEventsToKafka() throws Exception {
        stubNumber("7");

        mockMvc.perform(post("/api/payments")
                        .with(userToken(1L))
                        .contentType("application/json")
                        .content("""
                                {"orderId":"order-it-2","paymentAmount":10.00}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"));

        List<PaymentCompletedEvent> orderEvents =
                consumePaymentCompletedEvents(event -> "order-it-2".equals(event.orderId()));
        assertThat(orderEvents).isNotEmpty();
        assertThat(orderEvents).allSatisfy(event -> {
            assertThat(event.type()).isEqualTo(PaymentCompletedEvent.PAYMENT_COMPLETED);
            assertThat(event.paymentId()).isEqualTo(orderEvents.getFirst().paymentId());
            assertThat(event.status()).isEqualTo(PaymentStatus.FAILED);
            assertThat(event.userId()).isEqualTo(1L);
            assertThat(event.paymentAmount()).isEqualByComparingTo("10.00");
        });
    }

    @Test
    void createPaymentMarksFailedWhenRandomApiIsDown() throws Exception {
        stubFailure(500, "boom");

        mockMvc.perform(post("/api/payments")
                        .with(userToken(1L))
                        .contentType("application/json")
                        .content("""
                                {"orderId":"order-it-3","paymentAmount":5.00}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"));

        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500))
                .until(() -> paymentRepository.findPayments(1L, "order-it-3", null,
                        org.springframework.data.domain.PageRequest.of(0, 10)).stream()
                        .allMatch(p -> p.getStatus() == PaymentStatus.FAILED));
    }

    @Test
    void createPaymentRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .contentType("application/json")
                        .content("""
                                {"orderId":"order-it-1","paymentAmount":10}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createPaymentRejectsBlankOrderId() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(userToken(1L))
                        .contentType("application/json")
                        .content("""
                                {"orderId":"","paymentAmount":10}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.orderId").isNotEmpty());

        assertThat(paymentRepository.findAll()).isEmpty();
    }

    @Test
    void createPaymentRejectsNonPositiveAmount() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(userToken(1L))
                        .contentType("application/json")
                        .content("""
                                {"orderId":"order-it-1","paymentAmount":-5}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.paymentAmount").isNotEmpty());

        assertThat(paymentRepository.findAll()).isEmpty();
    }

    @Test
    void createPaymentRejectsMalformedJson() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(userToken(1L))
                        .contentType("application/json")
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed request body"));
    }

    @Test
    void createPaymentRejectsUnsupportedMediaType() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(userToken(1L))
                        .contentType("text/plain")
                        .content("plain body"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void getPaymentByIdReturnsForOwner() throws Exception {
        paymentRepository.save(payment(1L, "order-a", PaymentStatus.SUCCESS, "100.00"));

        mockMvc.perform(get("/api/payments/{id}", findOnlyPaymentId())
                        .with(userToken(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value("order-a"));
    }

    @Test
    void getPaymentByIdReturns404ForMissingPayment() throws Exception {
        mockMvc.perform(get("/api/payments/{id}", "no-such-id")
                        .with(userToken(1L)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Payment not found: no-such-id"));
    }

    @Test
    void getPaymentByIdReturns403ForAnotherUsersPayment() throws Exception {
        paymentRepository.save(payment(2L, "order-a", PaymentStatus.SUCCESS, "100.00"));

        mockMvc.perform(get("/api/payments/{id}", findOnlyPaymentId())
                        .with(userToken(1L)))
                .andExpect(status().isForbidden());
    }

    @Test
    void getPaymentByIdAllowsAdminToReadAnyPayment() throws Exception {
        paymentRepository.save(payment(2L, "order-a", PaymentStatus.SUCCESS, "100.00"));

        mockMvc.perform(get("/api/payments/{id}", findOnlyPaymentId())
                        .with(adminToken(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(2));
    }

    @Test
    void getAllPaymentsForUserIsPaginatedAndForcedToOwnPayments() throws Exception {
        paymentRepository.saveAll(List.of(
                payment(1L, "order-a", PaymentStatus.SUCCESS, "100.00"),
                payment(1L, "order-b", PaymentStatus.FAILED, "200.00"),
                payment(2L, "order-c", PaymentStatus.SUCCESS, "300.00")));

        mockMvc.perform(get("/api/payments")
                        .with(userToken(1L))
                        .param("userId", "2")
                        .param("page", "0")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].orderId").value("order-a"));

        mockMvc.perform(get("/api/payments")
                        .with(userToken(1L))
                        .param("status", "SUCCESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].orderId").value("order-a"));
    }

    @Test
    void getAllPaymentsForAdminCanFilterByAnyUser() throws Exception {
        paymentRepository.saveAll(List.of(
                payment(1L, "order-a", PaymentStatus.SUCCESS, "100.00"),
                payment(2L, "order-c", PaymentStatus.SUCCESS, "300.00")));

        mockMvc.perform(get("/api/payments")
                        .with(adminToken(9L))
                        .param("userId", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].orderId").value("order-c"));
    }

    @Test
    void getAllPaymentsRejectsUnknownStatusParameter() throws Exception {
        mockMvc.perform(get("/api/payments")
                        .with(userToken(1L))
                        .param("status", "FOO"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter 'status'"));
    }

    @Test
    void summaryByUserCountsSuccessPaymentsOnly() throws Exception {
        paymentRepository.saveAll(List.of(
                payment(1L, "order-a", PaymentStatus.SUCCESS, Instant.parse("2026-03-01T00:00:00Z"), "100.00"),
                payment(1L, "order-b", PaymentStatus.FAILED, Instant.parse("2026-03-02T00:00:00Z"), "50.00"),
                payment(1L, "order-c", PaymentStatus.SUCCESS, Instant.parse("2026-09-01T00:00:00Z"), "999.00")));

        mockMvc.perform(get("/api/payments/users/{userId}/summary", 1L)
                        .with(userToken(1L))
                        .param("from", "2026-03-01T00:00:00Z")
                        .param("to", "2026-03-31T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(100.00));
    }

    @Test
    void summaryByUserRejectsForeignUserForNonAdmin() throws Exception {
        mockMvc.perform(get("/api/payments/users/{userId}/summary", 2L)
                        .with(userToken(1L))
                        .param("from", "2026-03-01T00:00:00Z")
                        .param("to", "2026-03-31T00:00:00Z"))
                .andExpect(status().isForbidden());
    }

    @Test
    void summaryByUserAllowsAdminToReadAnyUser() throws Exception {
        paymentRepository.save(payment(2L, "order-a", PaymentStatus.SUCCESS,
                Instant.parse("2026-03-01T00:00:00Z"), "77.00"));

        mockMvc.perform(get("/api/payments/users/{userId}/summary", 2L)
                        .with(adminToken(1L))
                        .param("from", "2026-03-01T00:00:00Z")
                        .param("to", "2026-03-31T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(77.00));
    }

    @Test
    void summaryAllUsersIsAdminOnly() throws Exception {
        paymentRepository.saveAll(List.of(
                payment(1L, "order-a", PaymentStatus.SUCCESS, Instant.parse("2026-03-01T00:00:00Z"), "100.00"),
                payment(2L, "order-b", PaymentStatus.FAILED, Instant.parse("2026-03-02T00:00:00Z"), "75.50")));

        mockMvc.perform(get("/api/payments/summary")
                        .with(adminToken(1L))
                        .param("from", "2026-03-01T00:00:00Z")
                        .param("to", "2026-03-31T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(100.00));

        mockMvc.perform(get("/api/payments/summary")
                        .with(userToken(1L))
                        .param("from", "2026-03-01T00:00:00Z")
                        .param("to", "2026-03-31T00:00:00Z"))
                .andExpect(status().isForbidden());
    }

    @Test
    void sumsRejectReversedRange() throws Exception {
        mockMvc.perform(get("/api/payments/users/{userId}/summary", 1L)
                        .with(userToken(1L))
                        .param("from", "2026-03-31T00:00:00Z")
                        .param("to", "2026-03-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("'from' must not be after 'to'"));

        mockMvc.perform(get("/api/payments/summary")
                        .with(adminToken(1L))
                        .param("from", "2026-03-31T00:00:00Z")
                        .param("to", "2026-03-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("'from' must not be after 'to'"));
    }

    private String findOnlyPaymentId() {
        List<PaymentEntity> all = paymentRepository.findAll();
        assertThat(all).hasSize(1);
        return all.getFirst().getId();
    }


    @Test
    void secondPaymentForTheSameOrderIsRejectedWithConflict() throws Exception {
        stubNumber("42");

        mockMvc.perform(post("/api/payments").with(userToken(1L))
                        .contentType("application/json")
                        .content("{\"orderId\":\"order-dup-1\",\"paymentAmount\":10.00}"))
                .andExpect(status().isAccepted());

        mockMvc.perform(post("/api/payments").with(userToken(1L))
                        .contentType("application/json")
                        .content("{\"orderId\":\"order-dup-1\",\"paymentAmount\":10.00}"))
                .andExpect(status().isConflict());

        await().atMost(Duration.ofSeconds(10))
                .until(() -> paymentRepository.findAll().stream()
                        .anyMatch(p -> "order-dup-1".equals(p.getOrderId())
                                && p.getStatus() != PaymentStatus.PENDING));

        mockMvc.perform(post("/api/payments").with(userToken(1L))
                        .contentType("application/json")
                        .content("{\"orderId\":\"order-dup-1\",\"paymentAmount\":10.00}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("A PENDING or SUCCESS payment for order order-dup-1 already exists"));
    }

    @Test
    void paymentCanBeRetriedAfterFailure() throws Exception {
        stubFailure(500, "random api down");

        mockMvc.perform(post("/api/payments").with(userToken(1L))
                        .contentType("application/json")
                        .content("{\"orderId\":\"order-retry-1\",\"paymentAmount\":10.00}"))
                .andExpect(status().isAccepted());

        await().atMost(Duration.ofSeconds(10))
                .until(() -> paymentRepository.findAll().stream()
                        .anyMatch(p -> "order-retry-1".equals(p.getOrderId())
                                && p.getStatus() == PaymentStatus.FAILED));

        stubNumber("84");
        mockMvc.perform(post("/api/payments").with(userToken(1L))
                        .contentType("application/json")
                        .content("{\"orderId\":\"order-retry-1\",\"paymentAmount\":10.00}"))
                .andExpect(status().isAccepted());
    }

    @Test
    void missingSummaryParameterReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/api/payments/users/{userId}/summary", 1L)
                        .with(userToken(1L))
                        .param("from", "2026-01-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("Missing required parameter 'to'"));
    }

    @Test
    void recoveryJobRepublishesResultWithUnconfirmedDelivery() throws Exception {
        stubNumber("42");

        mockMvc.perform(post("/api/payments").with(userToken(1L))
                        .contentType("application/json")
                        .content("{\"orderId\":\"order-recover-1\",\"paymentAmount\":10.00}"))
                .andExpect(status().isAccepted());

        String paymentId = await().atMost(Duration.ofSeconds(10))
                .until(() -> paymentRepository.findAll().stream()
                                .filter(p -> "order-recover-1".equals(p.getOrderId()))
                                .filter(p -> p.getStatus() != PaymentStatus.PENDING)
                                .filter(PaymentEntity::isEventSent)
                                .findFirst(),
                        java.util.Optional::isPresent)
                .get().getId();

        PaymentEntity payment = paymentRepository.findById(paymentId).orElseThrow();
        payment.setEventSent(false);
        payment.setFinalizedAt(Instant.now().minusSeconds(60));
        paymentRepository.save(payment);

        recoveryJob.resendUnsentEvents();

        List<PaymentCompletedEvent> events = consumePaymentCompletedEvents(
                event -> "order-recover-1".equals(event.orderId()));
        assertThat(events).hasSize(2);
        assertThat(events).allSatisfy(event -> {
            assertThat(event.paymentId()).isEqualTo(paymentId);
            assertThat(event.status()).isEqualTo(PaymentStatus.SUCCESS);
        });
    }

    @Test
    void recoveryJobRefinalizesStalePendingPayment() throws Exception {
        paymentRepository.save(payment(1L, "order-stale-1", PaymentStatus.PENDING,
                Instant.now().minusSeconds(30), "10.00"));
        stubNumber("7");

        recoveryJob.refinalizeStalePending();

        await().atMost(Duration.ofSeconds(10))
                .until(() -> paymentRepository.findAll().stream()
                        .anyMatch(p -> "order-stale-1".equals(p.getOrderId())
                                && p.getStatus() == PaymentStatus.FAILED));

        List<PaymentCompletedEvent> events = consumePaymentCompletedEvents(
                event -> "order-stale-1".equals(event.orderId()));
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().status()).isEqualTo(PaymentStatus.FAILED);
    }

    private PaymentEntity payment(Long userId, String orderId, PaymentStatus status, String amount) {
        return payment(userId, orderId, status, Instant.now(), amount);
    }

    private PaymentEntity payment(Long userId, String orderId, PaymentStatus status, Instant timestamp, String amount) {
        return PaymentEntity.builder()
                .userId(userId)
                .orderId(orderId)
                .status(status)
                .timestamp(timestamp)
                .paymentAmount(new BigDecimal(amount))
                .build();
    }

}
