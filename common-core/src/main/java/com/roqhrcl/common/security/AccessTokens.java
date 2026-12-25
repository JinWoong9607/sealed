package com.roqhrcl.common.security;

import java.time.Instant;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;

public final class AccessTokens {
    private AccessTokens() {}

    public static final String UNAUTHORIZED =
            "{\"status\":401,\"title\":\"Unauthorized\",\"code\":\"UNAUTHORIZED\"}";

    public static final String JWKS_UNAVAILABLE =
            "{\"status\":503,\"title\":\"Service Unavailable\",\"code\":\"JWKS_UNAVAILABLE\"}";

    public static boolean causedBy(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) return true;
        }
        return false;
    }

    public static OAuth2TokenValidator<Jwt> validator() {
        // sealed-auth is a literal issuer, not a discovery URL.
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefault(), jwt -> {
            if ("sealed-auth".equals(jwt.getClaimAsString("iss"))
                    && jwt.getExpiresAt() != null && jwt.getExpiresAt().isAfter(Instant.now())
                    && validSubject(jwt.getSubject())) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        });
    }

    private static boolean validSubject(String subject) {
        try {
            long id = Long.parseLong(subject);
            return id > 0 && Long.toString(id).equals(subject);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }
}
