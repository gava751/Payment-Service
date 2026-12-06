package com.innoboard.paymentservice.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("CurrentUser fails closed on tokens without user_id")
class CurrentUserTest {

    private final CurrentUser currentUser = new CurrentUser();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(Jwt jwt, String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(jwt, null, authorities));
    }

    private Jwt jwtWithClaims(Object... keyValuePairs) {
        Jwt.Builder builder = Jwt.withTokenValue("test-token").header("alg", "RS256");
        for (int i = 0; i < keyValuePairs.length; i += 2) {
            builder.claim((String) keyValuePairs[i], keyValuePairs[i + 1]);
        }
        return builder.build();
    }

    @Test
    void returnsUserIdFromTheClaim() {
        authenticate(jwtWithClaims("user_id", 42), "ROLE_USER");

        assertThat(currentUser.userId()).isEqualTo(42L);
    }

    @Test
    void rejectsTokenWithoutUserIdClaim() {
        authenticate(jwtWithClaims("role", "USER"));

        assertThatThrownBy(currentUser::userId)
                .isInstanceOf(InvalidBearerTokenException.class)
                .hasMessage("Missing user_id claim");
    }

    @Test
    void rejectsMissingAuthentication() {
        assertThatThrownBy(currentUser::userId)
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void detectsAdminRole() {
        authenticate(jwtWithClaims("user_id", 1), "ROLE_ADMIN", "ROLE_USER");

        assertThat(currentUser.isAdmin()).isTrue();
    }

    @Test
    void nonAdminIsNotAdmin() {
        authenticate(jwtWithClaims("user_id", 1), "ROLE_USER");

        assertThat(currentUser.isAdmin()).isFalse();
    }
}
