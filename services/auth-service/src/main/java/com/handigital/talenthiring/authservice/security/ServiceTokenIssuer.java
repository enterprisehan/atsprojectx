package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues the short-lived RS256 service tokens Auth presents to Notification
 * Service's /internal/** boundary — the same contract offer-service uses:
 * iss = sub = auth-service, aud = notification-service, type = service,
 * scope = notification.notifications:write, tenantId, eventId, jti, iat,
 * exp (at most 60 s). Signed with Auth's dedicated service-token key, never
 * the access-token key; never a caller's token. Tokens are never logged.
 */
@Component
public class ServiceTokenIssuer {

    public static final String ISSUER = "auth-service";
    public static final String SUBJECT = "auth-service";
    public static final String NOTIFICATION_AUDIENCE = "notification-service";
    public static final String TOKEN_TYPE = "service";
    public static final String NOTIFICATION_WRITE_SCOPE = "notification.notifications:write";

    static final Duration MAX_LIFETIME = Duration.ofSeconds(60);

    private final ServiceTokenSigningKey signingKey;
    private final String keyId;
    private final Duration lifetime;

    public ServiceTokenIssuer(ServiceTokenSigningKey signingKey,
                              @Value("${auth.service-token.key-id:auth-service-v1}") String keyId,
                              @Value("${auth.service-token.token-lifetime:60s}") Duration lifetime) {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("auth.service-token.key-id must not be blank");
        }
        if (lifetime == null || lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAX_LIFETIME) > 0) {
            throw new IllegalStateException("auth.service-token.token-lifetime must be between 1s and 60s");
        }
        this.signingKey = signingKey;
        this.keyId = keyId;
        this.lifetime = lifetime;
    }

    /** A token for POST /internal/v1/notifications, valid only for this tenant and notification event. */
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
}
