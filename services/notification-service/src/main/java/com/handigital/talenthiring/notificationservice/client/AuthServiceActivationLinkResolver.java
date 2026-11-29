package com.handigital.talenthiring.notificationservice.client;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkResolver;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkRules;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

/**
 * Resolves CANDIDATE_ACTIVATION's "activation" reference by asking Auth —
 * the owner of the activation token — for the current link, just in time for
 * one delivery: {@code POST {auth}/internal/v1/candidate-activation-links/resolve}.
 *
 * Authenticates with a fresh RS256 service token signed by Notification
 * Service's OWN key (iss = sub = notification-service, aud = auth-service,
 * type = service, scope = auth.candidate-activation-links:resolve, the
 * notification's tenantId, jti, ≤ 60 s). Auth takes the tenant from that token
 * and refuses any reference that is not the account's current, unused,
 * unexpired token — so an expired, used or superseded email resolves to
 * nothing rather than to some other token. Notification never sees Auth's
 * database, secret or token storage.
 *
 * Lives outside the securelink package on purpose: that package stays free
 * of HTTP and signing code (SecureLinkIsolationTest); this is the one
 * deployed resolver that talks to another service.
 *
 * Outcomes (the dispatcher retries only the transient ones):
 *   200 with a url      → the link
 *   404                 → LINK_NOT_AVAILABLE: expired, used, superseded,
 *                         unknown or another tenant's — final, never retried
 *   5xx, other statuses → IllegalStateException (transient: retried)
 *   connect/read timeout, I/O → the RestClient's exception (transient: retried)
 *
 * Unconfigured (no Auth base URL or no signing key) → every resolution fails
 * closed. The URL and token are never logged or put in an exception message.
 */
public class AuthServiceActivationLinkResolver implements SecureLinkResolver {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceActivationLinkResolver.class);

    public static final String NAME = SecureLinkRules.AUTH_SERVICE_RESOLVER;
    public static final String PATH = "/internal/v1/candidate-activation-links/resolve";
    public static final String ISSUER = "notification-service";
    public static final String AUDIENCE = "auth-service";
    public static final String SCOPE = "auth.candidate-activation-links:resolve";
    static final Duration TOKEN_LIFETIME = Duration.ofSeconds(60);

    private final RestClient restClient;
    private final PrivateKey signingKey;
    private final boolean configured;

    public AuthServiceActivationLinkResolver(RestClient restClient, PrivateKey signingKey, boolean baseUrlConfigured) {
        this.restClient = restClient;
        this.signingKey = signingKey;
        this.configured = baseUrlConfigured && signingKey != null;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    @SuppressWarnings("unchecked")
    public String resolve(String tenantId, String linkName, String linkRef) {
        if (!configured) {
            log.warn("Activation link not resolved: auth-service resolver is not configured "
                    + "(auth-service.base-url / notification-service.service-token.private-key)");
            return null;
        }
        if (!SecureLinkRules.ACTIVATION_LINK_NAME.equals(linkName)) {
            return null;
        }
        try {
            Map<String, Object> body = restClient.post()
                    .uri(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken(tenantId))
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(Map.of("linkRef", linkRef))
                    .retrieve()
                    .body(Map.class);
            return body != null && body.get("url") instanceof String url ? url : null;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                // Expired, used, superseded, unknown or another tenant's: Auth does not say which.
                log.info("Activation link not available from auth-service (HTTP 404)");
                throw new SecureLinkException(SecureLinkException.Code.LINK_NOT_AVAILABLE,
                        "auth-service reports the activation link is not available");
            }
            log.warn("auth-service refused activation link resolution: HTTP {}", exception.getStatusCode().value());
            throw new IllegalStateException("auth-service returned HTTP " + exception.getStatusCode().value());
        }
    }

    private String serviceToken(String tenantId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(ISSUER)
                .audience().add(AUDIENCE).and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service")
                .claim("scope", SCOPE)
                .claim("tenantId", tenantId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TOKEN_LIFETIME)))
                .signWith(signingKey, Jwts.SIG.RS256)
                .compact();
    }

    @Override
    public String toString() {
        return "AuthServiceActivationLinkResolver[configured=" + configured + ", key redacted]";
    }
}
