package com.handigital.talenthiring.interviewservice.security;

import com.handigital.talenthiring.interviewservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues the short-lived RS256 service tokens Interview Service presents to
 * Application Service's /internal/** boundary.
 *
 * Not the auth-service access JWT and never a caller's token: a fresh token,
 * signed with Interview Service's own private key, bound to exactly one tenant,
 * application and event. Tokens are never logged.
 */
@Component
public class ServiceTokenIssuer {

    public static final String ISSUER = "interview-service";
    public static final String AUDIENCE = "application-service";
    public static final String SUBJECT = "interview-service";
    public static final String TOKEN_TYPE = "service";
    public static final String PANEL_OUTCOME_SCOPE = "application.interview-panel-outcome:write";

    /** A service token lives at most 60 seconds. */
    static final Duration MAX_LIFETIME = Duration.ofSeconds(60);

    private final ServiceTokenSigningKey signingKey;
    private final String keyId;
    private final Duration lifetime;

    public ServiceTokenIssuer(ServiceTokenSigningKey signingKey,
                              @Value("${interview-service.jwt.key-id}") String keyId,
                              @Value("${interview-service.jwt.token-lifetime}") Duration lifetime) {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("interview-service.jwt.key-id must not be blank");
        }
        if (lifetime == null || lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAX_LIFETIME) > 0) {
            throw new IllegalStateException("interview-service.jwt.token-lifetime must be between 1s and 60s");
        }
        this.signingKey = signingKey;
        this.keyId = keyId;
        this.lifetime = lifetime;
    }

    /** False outside production when no key is configured; the relay then stays idle. */
    public boolean canSign() {
        return signingKey.key() != null;
    }

    /** A token valid only for this tenant, application and event. */
    public String issuePanelOutcomeToken(String tenantId, UUID applicationId, UUID eventId) {
        if (tenantId == null || tenantId.isBlank() || applicationId == null || eventId == null) {
            throw new IllegalArgumentException("tenantId, applicationId and eventId are required");
        }
        if (!canSign()) {
            throw new IllegalStateException("No Interview Service signing key is configured");
        }
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId(keyId).and()
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .subject(SUBJECT)
                .id(UUID.randomUUID().toString())
                .claim("type", TOKEN_TYPE)
                .claim("scope", PANEL_OUTCOME_SCOPE)
                .claim("tenantId", tenantId)
                .claim("applicationId", applicationId.toString())
                .claim("eventId", eventId.toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(lifetime)))
                .signWith(signingKey.key(), Jwts.SIG.RS256)
                .compact();
    }
}
