package com.handigital.talenthiring.documentservice.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Verifies the service token Application Service presents on Document
 * Service's /internal/** boundary — the same contract as job-service's and
 * candidate-service's verifiers:
 *
 *   RS256 only, signed with Application Service's OWN service-token key
 *   (never auth-service's access-token key, so no staff or candidate JWT can
 *   pass); iss = sub = application-service; aud = document-service;
 *   type = service; jti; iat and exp at most 60 seconds apart; a tenantId.
 *
 * Owner binding: for the application-resume scope the token's eventId IS the
 * application the resume belongs to. Application Service issues the token
 * only for an application it has itself persisted in that tenant, so the
 * owner is never taken from the request. eventId must be a canonical
 * lower-case UUID; anything else rejects the whole token.
 *
 * Only the application-resume scope is ever granted, whatever else the token
 * claims. The key comes from {@code application-service.service-token.public-key}
 * (inline PEM or file path) and is held privately here, never exposed as a
 * {@code PublicKey} bean (that type is the Auth Service access-token key).
 * Nothing is bundled; with no key the boundary is CLOSED. Never logs the token.
 */
@Component
public class ApplicationServiceTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(ApplicationServiceTokenVerifier.class);

    public static final String TRUSTED_ISSUER = "application-service";
    public static final String AUDIENCE = "document-service";
    public static final String APPLICATION_RESUME_SCOPE = "document.application-resume:write";

    static final Duration MAX_LIFETIME = Duration.ofSeconds(60);
    static final long CLOCK_SKEW_SECONDS = 30;

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    /** The switch for the internal resume upload; off unless explicitly enabled. */
    public static final String ENABLED_PROPERTY = "document.internal-resume-upload.enabled";
    static final String KEY_SETTING = "APPLICATION_SERVICE_TOKEN_PUBLIC_KEY (application-service.service-token.public-key)";

    private final PublicKey key;

    /** Outside Spring (unit tests): the feature switch is off, so a missing key only closes the boundary. */
    public ApplicationServiceTokenVerifier(String configured) {
        this(configured, false);
    }

    /**
     * With the internal resume upload ENABLED, a missing or unusable key fails
     * startup in every profile — never a silently closed boundary that only
     * shows up as 401s at runtime. With it disabled, a missing key just keeps
     * the boundary closed; a configured key must still be valid. Error
     * messages never contain the configured value (inline PEM or path).
     */
    @Autowired
    public ApplicationServiceTokenVerifier(
            @Value("${application-service.service-token.public-key:}") String configured,
            @Value("${" + ENABLED_PROPERTY + ":false}") boolean enabled) {
        this.key = parse(configured);
        if (key == null && enabled) {
            throw new IllegalStateException(ENABLED_PROPERTY + "=true requires " + KEY_SETTING
                    + " to be configured with Application Service's service-token public key.");
        }
        if (key == null) {
            log.warn("No Application Service public key configured ({}); /internal/** will reject every service token.",
                    KEY_SETTING);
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
            UUID applicationId = canonicalUuid(claims.get("eventId", String.class));
            if (applicationId == null) {
                return Optional.empty();
            }
            Set<String> scopes = scopes(claims.get("scope", String.class));
            scopes.retainAll(Set.of(APPLICATION_RESUME_SCOPE));
            return Optional.of(new ServicePrincipal(TRUSTED_ISSUER, scopes, tenantId, applicationId));
        } catch (Exception exception) {
            return Optional.empty();
        }
    }

    /** {@code UUID.fromString} also accepts forms like "1-1-1-1-1"; only the canonical form is an owner id. */
    static UUID canonicalUuid(String value) {
        if (value == null || !CANONICAL_UUID.matcher(value).matches()) {
            return null;
        }
        return UUID.fromString(value);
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

    /**
     * Null when nothing is configured; otherwise the RSA public key, or an
     * IllegalStateException that names the setting but never its value and
     * never chains the parser's exception (whose message may quote it).
     */
    static PublicKey parse(String configured) {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        String pem = configured;
        if (!configured.contains("-----BEGIN")) {
            Path path;
            try {
                path = Path.of(configured);
            } catch (RuntimeException invalidPath) {
                throw new IllegalStateException("Configured " + KEY_SETTING + " is neither a PEM nor a valid file path.");
            }
            if (!Files.isRegularFile(path)) {
                throw new IllegalStateException("Configured " + KEY_SETTING + " file does not exist.");
            }
            try {
                pem = Files.readString(path, StandardCharsets.UTF_8);
            } catch (Exception unreadable) {
                throw new IllegalStateException("Configured " + KEY_SETTING + " file cannot be read.");
            }
        }
        if (pem.contains("PRIVATE KEY")) {
            throw new IllegalStateException("Configured " + KEY_SETTING + " holds a private key; only the public key belongs here.");
        }
        String body = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        try {
            PublicKey parsed = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
            if (parsed instanceof java.security.interfaces.RSAPublicKey rsa && rsa.getModulus().bitLength() < 2048) {
                throw new IllegalStateException("Configured " + KEY_SETTING + " is shorter than 2048 bits.");
            }
            return parsed;
        } catch (IllegalStateException tooShort) {
            throw tooShort;
        } catch (Exception malformed) {
            throw new IllegalStateException("Configured " + KEY_SETTING + " is not a valid RSA public key (X.509 PEM).");
        }
    }
}
