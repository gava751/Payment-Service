package com.innoboard.paymentservice.controller;

import com.innoboard.paymentservice.domain.PaymentStatus;
import com.innoboard.paymentservice.dto.CreatePaymentRequest;
import com.innoboard.paymentservice.dto.PaymentResponse;
import com.innoboard.paymentservice.security.CurrentUser;
import com.innoboard.paymentservice.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;
    private final CurrentUser currentUser;

    @PostMapping
    ResponseEntity<PaymentResponse> create(@Valid @RequestBody CreatePaymentRequest request) {
        return ResponseEntity.accepted().body(paymentService.createPayment(currentUser.userId(), request));
    }

    @GetMapping("/{id}")
    ResponseEntity<PaymentResponse> getById(@PathVariable String id) {
        return ResponseEntity.ok(paymentService.getPayment(currentUser.userId(), currentUser.isAdmin(), id));
    }

    @GetMapping
    ResponseEntity<Page<PaymentResponse>> getAll(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String orderId,
            @RequestParam(required = false) PaymentStatus status,
            @PageableDefault(size = 10, sort = "timestamp") Pageable pageable) {
        return ResponseEntity.ok(paymentService.getPayments(
                currentUser.userId(), currentUser.isAdmin(), userId, orderId, status, pageable));
    }

    @GetMapping("/users/{userId}/summary")
    ResponseEntity<BigDecimal> sumByUser(
            @PathVariable Long userId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(
                paymentService.sumByUser(currentUser.userId(), currentUser.isAdmin(), userId, from, to));
    }

    @GetMapping("/summary")
    @PreAuthorize("hasRole('ADMIN')")
    ResponseEntity<BigDecimal> sumAllUsers(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(paymentService.sumAllUsers(from, to));
    }
}
