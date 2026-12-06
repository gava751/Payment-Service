package com.innoboard.paymentservice.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.core.GrantedAuthority;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("JWT converter and token validator with real Jwt objects")
class SecurityConfigTest {

    private final SecurityConfig securityConfig = new SecurityConfig();

    private static final String TYPE_CLAIM = "type";
    private static final String ACCESS_TOKEN_TYPE = "access";

    private Jwt jwt(String type, Instant expiresAt) {
        Jwt.Builder builder = Jwt.withTokenValue("token").header("alg", "RS256")
                .issuedAt(expiresAt.minusSeconds(600))
                .expiresAt(expiresAt);
        if (type != null) {
            builder.claim(TYPE_CLAIM, type);
        }
        return builder.build();
    }

    @Test
    void validatorAcceptsUnexpiredAccessToken() {
        OAuth2TokenValidatorResult result = SecurityConfig.tokenValidator().validate(
                jwt(ACCESS_TOKEN_TYPE, Instant.now().plusSeconds(600)));

        assertThat(result.getErrors()).isEmpty();
    }

    @Test
    void validatorRejectsExpiredToken() {
        OAuth2TokenValidatorResult result = SecurityConfig.tokenValidator().validate(
                jwt(ACCESS_TOKEN_TYPE, Instant.now().minusSeconds(600)));

        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors()).singleElement().satisfies(error ->
                assertThat(error.getDescription()).contains("Jwt expired"));
    }

    @Test
    void validatorRejectsNonAccessTokenType() {
        OAuth2TokenValidatorResult result = SecurityConfig.tokenValidator().validate(
                jwt("refresh", Instant.now().plusSeconds(600)));

        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors()).singleElement().satisfies(error ->
                assertThat(error.getDescription()).contains("The type claim is not valid"));
    }

    @Test
    void converterMapsRoleClaimToRoleAuthorities() {
        JwtAuthenticationConverter converter = securityConfig.jwtAuthenticationConverter();

        var authentication = converter.convert(
                Jwt.withTokenValue("token").header("alg", "RS256")
                        .claim("role", "ADMIN")
                        .claim("user_id", 7)
                        .build());

        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_ADMIN");
    }

    @Test
    void converterProducesUserRoleForUserToken() {
        JwtAuthenticationConverter converter = securityConfig.jwtAuthenticationConverter();

        var authentication = converter.convert(
                Jwt.withTokenValue("token").header("alg", "RS256")
                        .claim("role", "USER")
                        .build());

        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_USER");
    }
}
