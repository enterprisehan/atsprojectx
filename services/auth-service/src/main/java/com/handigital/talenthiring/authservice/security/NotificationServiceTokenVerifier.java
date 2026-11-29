package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.config.NotificationServiceKeyConfig.NotificationServiceVerificationKey;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Verifies the service token Notification Service presents on Auth's
 * /internal/** boundary — the same contract shape Notification Service and
 * Application Service use for their own producers:
 *
 *   RS256 only, signed with Notification Service's OWN key (never Auth's
 *   access-token key, so no staff/candidate JWT can pass); iss = sub =
 *   notification-service; aud = auth-service; type = service; jti; iat and
 *   exp at most 5 minutes apart; a tenantId.
 *
 * Scope is returned, not enforced, here: URL authorization refuses a valid
 * token without the resolve scope (403).
 */
@Component
public class NotificationServiceTokenVerifier implements ServiceTokenVerifier {

    public static final String TRUSTED_ISSUER = "notification-service";
    public static final String AUDIENCE = "auth-service";
    public static final String TOKEN_TYPE = "service";
    public static final String RESOLVE_SCOPE = "auth.candidate-activation-links:resolve";

    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    static final long CLOCK_SKEW_SECONDS = 30;

    private final NotificationServiceVerificationKey verificationKey;

    public NotificationServiceTokenVerifier(NotificationServiceVerificationKey verificationKey) {
        this.verificationKey = verificationKey;
    }

    /** The verified principal, or empty for any invalid token. Never throws, never logs the token. */
    @Override
    public Optional<ServicePrincipal> verify(String token) {
        if (token == null || token.isBlank() || verificationKey.key() == null) {
            return Optional.empty();
        }
        try {
            Jws<Claims> jws = Jwts.parser()
                    .sig().clear().add(Jwts.SIG.RS256).and()
                    .verifyWith(verificationKey.key())
                    .requireIssuer(TRUSTED_ISSUER)
                    .requireAudience(AUDIENCE)
                    .requireSubject(TRUSTED_ISSUER)
                    .clockSkewSeconds(CLOCK_SKEW_SECONDS)
                    .build()
                    .parseSignedClaims(token);

            if (!"RS256".equals(jws.getHeader().getAlgorithm())) {
                return Optional.empty();
            }
            Claims claims = jws.getPayload();
            if (!TOKEN_TYPE.equals(claims.get("type", String.class)) || isBlank(claims.getId())) {
                return Optional.empty();
            }
            if (!hasValidLifetime(claims.getIssuedAt(), claims.getExpiration())) {
                return Optional.empty();
            }
            String tenantId = claims.get("tenantId", String.class);
            if (isBlank(tenantId)) {
                return Optional.empty();
            }
            // Only the resolve scope is ever granted to Notification Service.
            Set<String> scopes = scopes(claims.get("scope", String.class));
            scopes.retainAll(Set.of(RESOLVE_SCOPE));
            return Optional.of(new ServicePrincipal(TRUSTED_ISSUER, scopes, tenantId));
        } catch (Exception exception) {
            // Signature, algorithm, issuer, audience, subject, expiry, format — indistinguishable to the caller.
            return Optional.empty();
        }
    }

    private static boolean hasValidLifetime(Date issuedAt, Date expiresAt) {
        if (issuedAt == null || expiresAt == null) {
            return false;
        }
        Duration lifetime = Duration.between(issuedAt.toInstant(), expiresAt.toInstant());
        if (lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAX_LIFETIME) > 0) {
            return false;
        }
        return !issuedAt.toInstant().isAfter(Instant.now().plusSeconds(CLOCK_SKEW_SECONDS));
    }

    private static Set<String> scopes(String scopeClaim) {
        if (isBlank(scopeClaim)) {
            return new LinkedHashSet<>();
        }
        return new LinkedHashSet<>(Arrays.asList(scopeClaim.trim().split("\\s+")));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
