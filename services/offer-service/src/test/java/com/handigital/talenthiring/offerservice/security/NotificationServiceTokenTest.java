package com.handigital.talenthiring.offerservice.security;

import com.handigital.talenthiring.offerservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The outbound contract for Offer → Notification (Step 10B; no caller yet):
 * the token Offer will present to POST /internal/v1/notifications, checked
 * the way Notification Service's ServiceTokenVerifier checks it — RS256
 * pinned, iss/sub offer-service, aud notification-service, type service,
 * jti/iat/exp, lifetime ≤ 5 min, tenantId and a UUID eventId.
 */
class NotificationServiceTokenTest {

    private static final KeyPair KEYS = rsa();
    private final ServiceTokenIssuer issuer =
            new ServiceTokenIssuer(new ServiceTokenSigningKey(KEYS.getPrivate()), "offer-service-1", Duration.ofSeconds(60));

    @Test
    void notificationToken_meetsNotificationServicesVerifierContract() {
        UUID eventId = UUID.randomUUID();

        Jws<Claims> jws = Jwts.parser()
                .sig().clear().add(Jwts.SIG.RS256).and()
                .verifyWith(KEYS.getPublic())
                .requireIssuer("offer-service")
                .requireAudience("notification-service")
                .requireSubject("offer-service")
                .build()
                .parseSignedClaims(issuer.issueNotificationToken("tenant-a", eventId));
        Claims claims = jws.getPayload();

        assertEquals("RS256", jws.getHeader().getAlgorithm());
        assertEquals("offer-service-1", jws.getHeader().getKeyId());
        assertEquals("service", claims.get("type", String.class));
        assertEquals("notification.notifications:write", claims.get("scope", String.class));
        assertEquals("tenant-a", claims.get("tenantId", String.class));
        assertEquals(eventId.toString(), claims.get("eventId", String.class));
        assertNotNull(claims.getId());
        assertFalse(claims.getId().isBlank());
        assertTrue(claims.getExpiration().getTime() - claims.getIssuedAt().getTime() <= 60_000);
        assertEquals(Set.of("notification-service"), claims.getAudience());
    }

    @Test
    void notificationToken_carriesNoBusinessOrApplicationClaims_andCannotBeUsedForApplicationService() {
        Claims claims = Jwts.parser().verifyWith(KEYS.getPublic()).build()
                .parseSignedClaims(issuer.issueNotificationToken("tenant-a", UUID.randomUUID())).getPayload();

        assertNull(claims.get("applicationId"));
        assertNull(claims.get("offerId"));
        assertFalse(claims.getAudience().contains("application-service"));
        assertNotEquals(ServiceTokenIssuer.OFFER_OUTCOME_SCOPE, claims.get("scope", String.class));
    }

    @Test
    void notificationToken_requiresTenantAndEvent() {
        assertThrows(IllegalArgumentException.class, () -> issuer.issueNotificationToken(" ", UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> issuer.issueNotificationToken("tenant-a", null));
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
