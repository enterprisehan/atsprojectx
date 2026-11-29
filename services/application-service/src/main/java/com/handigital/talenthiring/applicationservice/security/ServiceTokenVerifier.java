package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.config.InterviewServiceKeyConfig.InterviewServiceVerificationKey;
import com.handigital.talenthiring.applicationservice.config.OfferServiceKeyConfig.OfferServiceVerificationKey;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Component;

import java.security.PublicKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Verifies the service tokens Offer Service and Interview Service present on
 * /internal/**.
 *
 * RS256 against the calling service's OWN public key — not auth-service's key,
 * so no staff access JWT can pass, and not an HMAC secret, so the candidate's
 * HS256 public offer token cannot pass either (a symmetric token never
 * verifies against an RSA public key). On top of the signature, the token
 * must name that service as issuer and subject, audience application-service,
 * type "service", carry exp/iat with a short lifetime, and bind tenantId,
 * applicationId and eventId.
 *
 * Each issuer has its own key and its own scopes. A scope outside the issuer's
 * list is dropped, so a token that claims another service's scope is
 * authenticated and then refused by URL authorization (403), like any other
 * wrong scope. The required scope itself is enforced there, not here.
 */
@Component
public class ServiceTokenVerifier {

    public static final String ISSUER = "offer-service";
    public static final String INTERVIEW_SERVICE_ISSUER = "interview-service";
    public static final String AUDIENCE = "application-service";
    public static final String SUBJECT = "offer-service";
    public static final String TOKEN_TYPE = "service";
    public static final String OFFER_OUTCOME_SCOPE = "application.offer-outcome:write";
    /** Rate-card milestones (Batch 3), on their own path; an offer-outcome token cannot use it. */
    public static final String HIRING_OUTCOME_SCOPE = "application.hiring-outcome:write";
    /** Closed interview panels (P1 Part B), from Interview Service only. */
    public static final String INTERVIEW_PANEL_OUTCOME_SCOPE = "application.interview-panel-outcome:write";

    /** The calling service mints a fresh token per call; anything longer-lived is refused. */
    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    static final long CLOCK_SKEW_SECONDS = 30;

    private record TrustedIssuer(String name, PublicKey key, Set<String> allowedScopes) {
    }

    private final List<TrustedIssuer> issuers;

    public ServiceTokenVerifier(OfferServiceVerificationKey offerServiceKey,
                                InterviewServiceVerificationKey interviewServiceKey) {
        List<TrustedIssuer> trusted = new ArrayList<>();
        trusted.add(new TrustedIssuer(ISSUER, offerServiceKey.key(), Set.of(OFFER_OUTCOME_SCOPE, HIRING_OUTCOME_SCOPE)));
        trusted.add(new TrustedIssuer(INTERVIEW_SERVICE_ISSUER, interviewServiceKey.key(),
                Set.of(INTERVIEW_PANEL_OUTCOME_SCOPE)));
        this.issuers = List.copyOf(trusted);
    }

    /** The verified principal, or empty for any invalid token. Never throws, never logs the token. */
    public Optional<ServicePrincipal> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        for (TrustedIssuer issuer : issuers) {
            // An issuer with no key configured = the boundary is closed to it.
            if (issuer.key() != null) {
                Optional<ServicePrincipal> principal = verifyAgainst(issuer, token);
                if (principal.isPresent()) {
                    return principal;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<ServicePrincipal> verifyAgainst(TrustedIssuer issuer, String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(issuer.key())
                    .requireIssuer(issuer.name())
                    .requireAudience(AUDIENCE)
                    .requireSubject(issuer.name())
                    .clockSkewSeconds(CLOCK_SKEW_SECONDS)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            if (!TOKEN_TYPE.equals(claims.get("type", String.class))) {
                return Optional.empty();
            }
            Date issuedAt = claims.getIssuedAt();
            Date expiresAt = claims.getExpiration();
            if (issuedAt == null || expiresAt == null
                    || Duration.between(issuedAt.toInstant(), expiresAt.toInstant()).compareTo(MAX_LIFETIME) > 0) {
                return Optional.empty();
            }

            String tenantId = claims.get("tenantId", String.class);
            UUID applicationId = uuid(claims.get("applicationId", String.class));
            UUID eventId = uuid(claims.get("eventId", String.class));
            if (tenantId == null || tenantId.isBlank() || applicationId == null || eventId == null) {
                return Optional.empty();
            }

            Set<String> scopes = scopes(claims.get("scope", String.class));
            scopes.retainAll(issuer.allowedScopes());
            return Optional.of(new ServicePrincipal(issuer.name(), scopes, tenantId, applicationId, eventId));
        } catch (Exception exception) {
            // Signature, algorithm, issuer, audience, subject, expiry, format —
            // deliberately indistinguishable to the caller.
            return Optional.empty();
        }
    }

    private static Set<String> scopes(String scopeClaim) {
        if (scopeClaim == null || scopeClaim.isBlank()) {
            return new LinkedHashSet<>();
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
}
