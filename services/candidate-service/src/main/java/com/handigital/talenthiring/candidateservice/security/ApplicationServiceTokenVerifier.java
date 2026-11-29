package com.handigital.talenthiring.candidateservice.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Verifies the service token Application Service presents on Candidate
 * Service's /internal/** boundary (Candidate Lifecycle Step 4) — the same
 * contract shape as the other internal boundaries in this system:
 *
 *   RS256 only, signed with Application Service's OWN service-token key
 *   (never auth-service's access-token key, so no staff or candidate JWT can
 *   pass); iss = sub = application-service; aud = candidate-service;
 *   type = service; jti; iat and exp at most 5 minutes apart; a tenantId.
 *
 * Only the account-contact scope is ever granted, whatever else the token
 * claims. The key comes from {@code application-service.service-token.public-key}
 * (inline PEM or file path); nothing is bundled, and with no key the boundary
 * is CLOSED. Never logs the token.
 */
@Component
public class ApplicationServiceTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(ApplicationServiceTokenVerifier.class);

    public static final String TRUSTED_ISSUER = "application-service";
    public static final String AUDIENCE = "candidate-service";
    public static final String ACCOUNT_CONTACT_SCOPE = "candidate.account-contact:read";

    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    static final long CLOCK_SKEW_SECONDS = 30;

    private final PublicKey key;

    public ApplicationServiceTokenVerifier(
            @Value("${application-service.service-token.public-key:}") String configured) throws Exception {
        this.key = parse(configured);
        if (key == null) {
            log.warn("No Application Service public key configured (application-service.service-token.public-key); "
                    + "/internal/** will reject every service token.");
        }
    }

    /** The verified principal, or empty for any invalid token. Never throws. */
    public Optional<ServicePrincipal> verify(String token) {
        if (token == null || token.isBlank() || key == null) {
            return Optional.empty();
        }
        try {
            Jws<Claims> jws = Jwts.parser()
                    .sig().clear().add(Jwts.SIG.RS256).and()
                    .verifyWith(key)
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
            if (!"service".equals(claims.get("type", String.class)) || isBlank(claims.getId())) {
                return Optional.empty();
            }
            if (!hasValidLifetime(claims.getIssuedAt(), claims.getExpiration())) {
                return Optional.empty();
            }
            String tenantId = claims.get("tenantId", String.class);
            if (isBlank(tenantId)) {
                return Optional.empty();
            }
            Set<String> scopes = scopes(claims.get("scope", String.class));
            scopes.retainAll(Set.of(ACCOUNT_CONTACT_SCOPE));
            return Optional.of(new ServicePrincipal(TRUSTED_ISSUER, scopes, tenantId));
        } catch (Exception exception) {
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

    static PublicKey parse(String configured) throws Exception {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        String pem = configured;
        if (!configured.contains("-----BEGIN")) {
            Path path = Path.of(configured);
            if (!Files.exists(path)) {
                throw new IllegalStateException("Configured Application Service public key path does not exist: " + configured);
            }
            pem = Files.readString(path, StandardCharsets.UTF_8);
        }
        String body = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
    }
}
