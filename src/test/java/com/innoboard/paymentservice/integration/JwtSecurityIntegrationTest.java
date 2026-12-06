package com.innoboard.paymentservice.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("JWT validation with real RS256 tokens against a served JWKS")
class JwtSecurityIntegrationTest extends IntegrationTestBase {

    private static final String CREATE_BODY =
            "{\"orderId\":\"order-sec-1\",\"paymentAmount\":10.00}";

    @Test
    void validUserTokenIsAccepted() throws Exception {
        mockMvc.perform(post("/api/payments").with(userToken(1L))
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isAccepted());
    }

    @Test
    void missingTokenIsRejectedOnEveryEndpoint() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/payments"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/payments/{id}", "pay-1"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/payments/users/{userId}/summary", 1L)
                        .param("from", "2026-01-01T00:00:00Z")
                        .param("to", "2026-02-01T00:00:00Z"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/payments/summary")
                        .param("from", "2026-01-01T00:00:00Z")
                        .param("to", "2026-02-01T00:00:00Z"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(signedIn("USER", 1L, "access", Instant.now().minusSeconds(60)))
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(signedIn("USER", 1L, "refresh", Instant.now().plusSeconds(600)))
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutTypeClaimIsRejected() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(signedIn("USER", 1L, null, Instant.now().plusSeconds(600)))
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutUserIdClaimIsRejected() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(signedIn("USER", null, "access", Instant.now().plusSeconds(600)))
                        .contentType("application/json").content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/payments")
                        .with(signedIn("USER", null, "access", Instant.now().plusSeconds(600))))
                .andExpect(status().isUnauthorized());
    }
}
