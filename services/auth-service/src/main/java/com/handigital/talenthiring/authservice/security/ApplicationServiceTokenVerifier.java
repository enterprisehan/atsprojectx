package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.config.KeyMaterial;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Verifies the service token Application Service presents on Auth's
 * /internal/** boundary (Candidate Lifecycle Step 4: reliable candidate
 * account provisioning). Same contract shape as NotificationServiceTokenVerifier:
 *
 *   RS256 only, Application Service's OWN service-token key (never Auth's
 *   access-token key, so no staff or candidate JWT can pass); iss = sub =
 *   application-service; aud = auth-service; type = service; jti; iat and exp
 *   at most 5 minutes apart; a tenantId.
 *
 * Grants only the provisioning scope, whatever else the token claims — so an
 * Application Service token can never resolve activation links. Key from
 * {@code application-service.service-token.public-key} (inline PEM or file
 * path); nothing bundled; no key → every Application Service token rejected.
 */
@Component
public class ApplicationServiceTokenVerifier implements ServiceTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(ApplicationServiceTokenVerifier.class);

    public static final String TRUSTED_ISSUER = "application-service";
    public static final String AUDIENCE = "auth-service";
    public static final String PROVISION_SCOPE = "auth.candidate-accounts:provision";

    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    static final long CLOCK_SKEW_SECONDS = 30;

    private final PublicKey key;

    /** Outside Spring: development mode is off, so a key committed to the repository is refused. */
    public ApplicationServiceTokenVerifier(String configured) {
        this(configured, null);
    }

    @Autowired
    public ApplicationServiceTokenVerifier(
            @Value("${application-service.service-token.public-key:}") String configured,
            Environment environment) {
        this.key = parse(configured, environment);
        if (key == null) {
            log.warn("No Application Service public key configured (application-service.service-token.public-key); "
                    + "candidate provisioning over /internal/** is closed.");
        }
    }

    @Override
    public Optional<ServicePrincipal> verify(String token) {
        if (token == null || token.isBlank()) {
            log.warn("ApplicationServiceTokenVerifier: token is null or blank");
            return Optional.empty();
        }
        if (key == null) {
            log.warn("ApplicationServiceTokenVerifier: key is null");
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
                log.warn("ApplicationServiceTokenVerifier: algorithm mismatch: {}", jws.getHeader().getAlgorithm());
                return Optional.empty();
            }
            Claims claims = jws.getPayload();
            if (!"service".equals(claims.get("type", String.class)) || isBlank(claims.getId())) {
                log.warn("ApplicationServiceTokenVerifier: invalid type or id: type={}, id={}", claims.get("type"), claims.getId());
                return Optional.empty();
            }
            if (!hasValidLifetime(claims.getIssuedAt(), claims.getExpiration())) {
                log.warn("ApplicationServiceTokenVerifier: invalid lifetime: iat={}, exp={}", claims.getIssuedAt(), claims.getExpiration());
                return Optional.empty();
            }
            String tenantId = claims.get("tenantId", String.class);
            if (isBlank(tenantId)) {
                log.warn("ApplicationServiceTokenVerifier: tenantId is blank");
                return Optional.empty();
            }
            // Only the provision scope is ever granted to Application Service. A
            // verified token without it still authenticates, with no authority,
            // so the internal chain answers 403 (not 401) — like Notification Service's.
            Set<String> scopes = scopes(claims.get("scope", String.class));
            scopes.retainAll(Set.of(PROVISION_SCOPE));
            log.info("ApplicationServiceTokenVerifier: successfully verified token for tenantId={}", tenantId);
            return Optional.of(new ServicePrincipal(TRUSTED_ISSUER, scopes, tenantId));
        } catch (Exception exception) {
            log.warn("ApplicationServiceTokenVerifier: token parsing failed: {}", exception.getMessage(), exception);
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

    /**
     * Inline PEM or file path, validated by {@link KeyMaterial}: RSA of at least 2048 bits,
     * a public key, and not the Application Service key committed to this repository
     * (accepted only with AUTH_INSECURE_DEVELOPMENT_MODE=true). A bad value fails startup.
     */
    private static PublicKey parse(String configured, Environment environment) {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        String setting = "APPLICATION_SERVICE_TOKEN_PUBLIC_KEY";
        PublicKey parsed = KeyMaterial.parsePublicKey(KeyMaterial.resolvePem(configured, setting), setting);
        KeyMaterial.rejectExposedKey(parsed, setting, environment);
        return parsed;
    }
}
