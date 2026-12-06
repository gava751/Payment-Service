package com.innoboard.paymentservice.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

@Component("currentUser")
public class CurrentUser {

    public static final String USER_ID_CLAIM = "user_id";
    public static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

    /**
     * Fails closed: a token without a usable {@code user_id} claim is rejected
     * instead of degrading authorization to "no owner filter".
     *
     * @throws org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
     *         when the authenticated principal carries no user_id claim
     */
    public Long userId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)
                || !(jwt.getClaim(USER_ID_CLAIM) instanceof Number number)) {
            throw new InvalidBearerTokenException("Missing user_id claim");
        }
        return number.longValue();
    }

    public boolean isAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> ADMIN_AUTHORITY.equals(authority.getAuthority()));
    }
}
