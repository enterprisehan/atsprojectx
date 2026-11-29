package com.handigital.talenthiring.offerservice.security;

import com.handigital.talenthiring.offerservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues the short-lived RS256 service tokens Offer Service presents to
 * Application Service's /internal/** boundary (Phase 10A contract).
 *
 * Not the auth-service access JWT, not the candidate's HS256 public token,
 * and never a caller's token: a fresh token, signed with Offer Service's own
 * private key, bound to exactly one tenant, application and event. Tokens are
 * never logged.
 */
@Component
public class ServiceTokenIssuer {

    public static final String ISSUER = "offer-service";
    public static final String AUDIENCE = "application-service";
    public static final String SUBJECT = "offer-service";
    public static final String TOKEN_TYPE = "service";
    public static final String OFFER_OUTCOME_SCOPE = "application.offer-outcome:write";
    /** Rate-card milestones (Batch 3): Application Service's hiring-outcome endpoint only. */
    public static final String HIRING_OUTCOME_SCOPE = "application.hiring-outcome:write";

    /** Notification Service's internal boundary (Phase 11B 10B contract; no caller yet — the relay is later). */
    public static final String NOTIFICATION_AUDIENCE = "notification-service";
    public static final String NOTIFICATION_WRITE_SCOPE = "notification.notifications:write";

    /** Phase 10A: a service token lives at most 60 seconds. */
    static final Duration MAX_LIFETIME = Duration.ofSeconds(60);

    private final ServiceTokenSigningKey signingKey;
    private final String keyId;
    private final Duration lifetime;

    public ServiceTokenIssuer(ServiceTokenSigningKey signingKey,
                              @Value("${offer-service.jwt.key-id}") String keyId,
                              @Value("${offer-service.jwt.token-lifetime}") Duration lifetime) {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("offer-service.jwt.key-id must not be blank");
        }
        if (lifetime == null || lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAX_LIFETIME) > 0) {
            throw new IllegalStateException("offer-service.jwt.token-lifetime must be between 1s and 60s");
        }
        this.signingKey = signingKey;
        this.keyId = keyId;
        this.lifetime = lifetime;
    }

    /**
     * A token for POST /internal/v1/notifications, valid only for this tenant
     * and this notification event — Notification Service's verifier contract:
     * RS256, iss = sub = offer-service, aud = notification-service,
     * type = service, scope = notification.notifications:write, tenantId,
     * eventId, jti, iat, exp (≤ 60 s). Notification takes the tenant from
     * here, never from the request body. Defined now; first used by the relay.
     */
    public String issueNotificationToken(String tenantId, UUID eventId) {
        if (tenantId == null || tenantId.isBlank() || eventId == null) {
            throw new IllegalArgumentException("tenantId and eventId are required");
        }
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId(keyId).and()
                .issuer(ISSUER)
                .audience().add(NOTIFICATION_AUDIENCE).and()
                .subject(SUBJECT)
                .id(UUID.randomUUID().toString())
                .claim("type", TOKEN_TYPE)
                .claim("scope", NOTIFICATION_WRITE_SCOPE)
                .claim("tenantId", tenantId)
                .claim("eventId", eventId.toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(lifetime)))
                .signWith(signingKey.key(), Jwts.SIG.RS256)
                .compact();
    }

    /** A token valid only for this tenant, application and event. */
    public String issueOfferOutcomeToken(String tenantId, UUID applicationId, UUID eventId) {
        return applicationEventToken(OFFER_OUTCOME_SCOPE, tenantId, applicationId, eventId);
    }

    /** As issueOfferOutcomeToken, for a rate-card milestone on the hiring-outcome endpoint. */
    public String issueHiringOutcomeToken(String tenantId, UUID applicationId, UUID eventId) {
        return applicationEventToken(HIRING_OUTCOME_SCOPE, tenantId, applicationId, eventId);
    }

    private String applicationEventToken(String scope, String tenantId, UUID applicationId, UUID eventId) {
        if (tenantId == null || tenantId.isBlank() || applicationId == null || eventId == null) {
            throw new IllegalArgumentException("tenantId, applicationId and eventId are required");
        }
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId(keyId).and()
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .subject(SUBJECT)
                .id(UUID.randomUUID().toString())
                .claim("type", TOKEN_TYPE)
                .claim("scope", scope)
                .claim("tenantId", tenantId)
                .claim("applicationId", applicationId.toString())
                .claim("eventId", eventId.toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(lifetime)))
                .signWith(signingKey.key(), Jwts.SIG.RS256)
                .compact();
    }
}
