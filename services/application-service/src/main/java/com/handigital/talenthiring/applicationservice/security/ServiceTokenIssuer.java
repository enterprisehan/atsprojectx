package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.applicationservice.entity.Application;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues the short-lived RS256 service tokens Application Service presents to
 * other services' /internal/** boundaries (Candidate Lifecycle Step 4) — the
 * contract every internal boundary in this system uses:
 * iss = sub = application-service, aud = the callee, type = service, one
 * scope, tenantId, eventId, jti, iat, exp (at most 60 s).
 *
 * Signed with Application Service's dedicated service-token key; never a
 * staff, candidate or caller token. Tokens are never logged.
 */
@Component
public class ServiceTokenIssuer {

    public static final String ISSUER = "application-service";
    public static final String AUTH_AUDIENCE = "auth-service";
    public static final String AUTH_PROVISION_SCOPE = "auth.candidate-accounts:provision";
    public static final String CANDIDATE_AUDIENCE = "candidate-service";
    public static final String CANDIDATE_CONTACT_SCOPE = "candidate.account-contact:read";
    public static final String NOTIFICATION_AUDIENCE = "notification-service";
    public static final String NOTIFICATION_WRITE_SCOPE = "notification.notifications:write";
    public static final String JOB_AUDIENCE = "job-service";
    public static final String JOB_CANDIDATE_VIEW_SCOPE = "job.candidate-view:read";
    public static final String DOCUMENT_AUDIENCE = "document-service";
    public static final String DOCUMENT_APPLICATION_RESUME_SCOPE = "document.application-resume:write";

    static final Duration MAX_LIFETIME = Duration.ofSeconds(60);

    private final ServiceTokenSigningKey signingKey;
    private final String keyId;
    private final Duration lifetime;

    public ServiceTokenIssuer(ServiceTokenSigningKey signingKey,
                              @Value("${application-service.service-token.key-id:application-service-v1}") String keyId,
                              @Value("${application-service.service-token.token-lifetime:60s}") Duration lifetime) {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("application-service.service-token.key-id must not be blank");
        }
        if (lifetime == null || lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAX_LIFETIME) > 0) {
            throw new IllegalStateException("application-service.service-token.token-lifetime must be between 1s and 60s");
        }
        this.signingKey = signingKey;
        this.keyId = keyId;
        this.lifetime = lifetime;
    }

    /** For auth-service POST /internal/v1/candidate-accounts/provision. */
    public String issueAuthProvisionToken(String tenantId, UUID eventId) {
        return issue(AUTH_AUDIENCE, AUTH_PROVISION_SCOPE, tenantId, eventId);
    }

    /** For candidate-service GET /internal/v1/candidates/{id}/account-contact. */
    public String issueCandidateContactToken(String tenantId, UUID eventId) {
        return issue(CANDIDATE_AUDIENCE, CANDIDATE_CONTACT_SCOPE, tenantId, eventId);
    }

    /** For notification-service POST /internal/v1/notifications. */
    public String issueNotificationToken(String tenantId, UUID eventId) {
        return issue(NOTIFICATION_AUDIENCE, NOTIFICATION_WRITE_SCOPE, tenantId, eventId);
    }

    /**
     * For job-service GET /internal/v1/jobs/{id}/candidate-view. Issued only
     * after the caller's ownership of {@code applicationId} has been checked;
     * the application id is the token's eventId (correlation only).
     */
    public String issueJobCandidateViewToken(String tenantId, UUID applicationId) {
        return issue(JOB_AUDIENCE, JOB_CANDIDATE_VIEW_SCOPE, tenantId, applicationId);
    }

    /**
     * For document-service POST /internal/v1/applications/{id}/resume.
     *
     * Claim semantics: the token's eventId IS the application the resume will
     * belong to, and its tenantId the application's tenant. Document Service
     * takes the owner from these claims alone and accepts exactly one resume
     * per application. So this takes the APPLICATION ENTITY — loaded from this
     * service's database by the resume upload relay after the creating
     * transaction committed — never loose ids from a request. Its only caller
     * is ApplicationResumeUploadClient (pinned by ResumeUploadIssuanceScopeTest).
     */
    public String issueDocumentApplicationResumeToken(Application application) {
        if (application == null || application.getId() == null
                || application.getTenantId() == null || application.getTenantId().isBlank()) {
            throw new IllegalArgumentException("A persisted application with a tenant is required");
        }
        return issue(DOCUMENT_AUDIENCE, DOCUMENT_APPLICATION_RESUME_SCOPE, application.getTenantId(), application.getId());
    }

    private String issue(String audience, String scope, String tenantId, UUID eventId) {
        if (tenantId == null || tenantId.isBlank() || eventId == null) {
            throw new IllegalArgumentException("tenantId and eventId are required");
        }
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId(keyId).and()
                .issuer(ISSUER)
                .subject(ISSUER)
                .audience().add(audience).and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service")
                .claim("scope", scope)
                .claim("tenantId", tenantId)
                .claim("eventId", eventId.toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(lifetime)))
                .signWith(signingKey.key(), Jwts.SIG.RS256)
                .compact();
    }
}
