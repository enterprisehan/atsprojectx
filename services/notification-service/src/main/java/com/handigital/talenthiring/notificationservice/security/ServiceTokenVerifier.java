package com.handigital.talenthiring.notificationservice.security;

import com.handigital.talenthiring.notificationservice.config.AuthServiceKeyConfig.AuthServiceVerificationKey;
import com.handigital.talenthiring.notificationservice.config.OfferServiceKeyConfig.OfferServiceVerificationKey;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Verifies the service token a producer presents on /internal/**.
 *
 * Trusted producers, each only with its OWN RS256 public key:
 *   offer-service (Phase 11B) — Offer Service's service-token key;
 *   auth-service (Candidate Lifecycle Step 3) — Auth's dedicated SERVICE-token
 *     key, never its access-token key, so no staff/candidate JWT can pass.
 * Never an HMAC secret, so neither the candidate's public offer token nor any
 * other symmetric token can pass. The parser accepts RS256 and nothing else.
 * Which types each producer may send is enforced at intake (ProducerContracts).
 *
 * On top of the signature, the token must name issuer and subject = that producer,
 * audience notification-service and type "service"; carry jti, iat and exp with
 * a short lifetime; and bind a tenantId and a UUID eventId.
 *
 * Scope is returned, not enforced, here (same as application-service): an
 * otherwise valid token with the wrong scope is authenticated and then refused
 * by URL authorization (403).
 */
@Component
public class ServiceTokenVerifier {

    public static final String TRUSTED_ISSUER = "offer-service";
    public static final String AUTH_SERVICE_ISSUER = "auth-service";
    public static final String AUDIENCE = "notification-service";
    public static final String TOKEN_TYPE = "service";
    public static final String NOTIFICATION_WRITE_SCOPE = "notification.notifications:write";

    static final String ALGORITHM = "RS256";

    /** Producers mint a fresh token per call; anything longer-lived is refused. */
    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    static final long CLOCK_SKEW_SECONDS = 30;

    /** Issuer name → its verification key; issuers without a configured key are absent. */
    private final Map<String, PublicKey> trustedIssuers;

    /** Offer Service only (kept for callers that predate the Auth producer). */
    public ServiceTokenVerifier(OfferServiceVerificationKey verificationKey) {
        this(verificationKey, new AuthServiceVerificationKey(null));
    }

    @Autowired
    public ServiceTokenVerifier(OfferServiceVerificationKey offerServiceKey,
                                AuthServiceVerificationKey authServiceKey) {
        Map<String, PublicKey> issuers = new LinkedHashMap<>();
        if (offerServiceKey != null && offerServiceKey.key() != null) {
            issuers.put(TRUSTED_ISSUER, offerServiceKey.key());
        }
        if (authServiceKey != null && authServiceKey.key() != null) {
            issuers.put(AUTH_SERVICE_ISSUER, authServiceKey.key());
        }
        this.trustedIssuers = Map.copyOf(issuers);
    }

    /** The verified principal, or empty for any invalid token. Never throws, never logs the token. */
    public Optional<ServicePrincipal> verify(String token) {
        if (token == null || token.isBlank() || trustedIssuers.isEmpty()) {
            // No key configured = the boundary is closed.
            return Optional.empty();
        }
        // Each producer is checked only against its own key and its own name.
        for (Map.Entry<String, PublicKey> issuer : trustedIssuers.entrySet()) {
            Optional<ServicePrincipal> principal = verify(token, issuer.getKey(), issuer.getValue());
            if (principal.isPresent()) {
                return principal;
            }
        }
        return Optional.empty();
    }

    private Optional<ServicePrincipal> verify(String token, String issuerName, PublicKey key) {
        try {
            Jws<Claims> jws = Jwts.parser()
                    .sig().clear().add(Jwts.SIG.RS256).and()
                    .verifyWith(key)
                    .requireIssuer(issuerName)
                    .requireAudience(AUDIENCE)
                    .requireSubject(issuerName)
                    .clockSkewSeconds(CLOCK_SKEW_SECONDS)
                    .build()
                    .parseSignedClaims(token);

            if (!ALGORITHM.equals(jws.getHeader().getAlgorithm())) {
                return Optional.empty();
            }
            Claims claims = jws.getPayload();

            if (!TOKEN_TYPE.equals(claims.get("type", String.class))) {
                return Optional.empty();
            }
            if (isBlank(claims.getId())) {
                return Optional.empty();
            }
            if (!hasValidLifetime(claims.getIssuedAt(), claims.getExpiration())) {
                return Optional.empty();
            }

            String tenantId = claims.get("tenantId", String.class);
            UUID eventId = uuid(claims.get("eventId", String.class));
            if (isBlank(tenantId) || eventId == null) {
                return Optional.empty();
            }

            return Optional.of(new ServicePrincipal(issuerName, scopes(claims.get("scope", String.class)),
                    tenantId, eventId));
        } catch (Exception exception) {
            // Signature, algorithm, issuer, audience, subject, expiry, format —
            // deliberately indistinguishable to the caller.
            return Optional.empty();
        }
    }

    /**
     * iat and exp are both required, exp must follow iat by at most
     * MAX_LIFETIME, and iat may not lie in the future beyond the clock skew —
     * otherwise a future-dated iat would stretch the usable window past the cap.
     */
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
            return Set.of();
        }
        return new LinkedHashSet<>(Arrays.asList(scopeClaim.trim().split("\\s+")));
    }

    private static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
