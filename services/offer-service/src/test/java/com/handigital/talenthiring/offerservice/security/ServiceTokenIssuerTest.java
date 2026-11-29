package com.handigital.talenthiring.offerservice.security;

import com.handigital.talenthiring.offerservice.config.ServiceTokenKeyConfig;
import com.handigital.talenthiring.offerservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The RS256 service token Offer Service sends to Application Service. Checked
 * here against the same rules Application Service's ServiceTokenVerifier
 * enforces (issuer, audience, subject, type, scope, ≤ 5 min lifetime, bound
 * tenantId/applicationId/eventId), so a contract drift fails in this build.
 */
@ExtendWith(OutputCaptureExtension.class)
class ServiceTokenIssuerTest {

    private static final KeyPair KEYS = generateRsa();
    private static final String TENANT = "tenant-a";

    private final ServiceTokenIssuer issuer =
            new ServiceTokenIssuer(new ServiceTokenSigningKey(KEYS.getPrivate()), "offer-service-1", Duration.ofSeconds(60));
    private final UUID applicationId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    @Test
    void tokenIsRs256SignedByOfferServiceKey_withTheContractClaims() {
        Jws<Claims> jws = verifyLikeApplicationService(issuer.issueOfferOutcomeToken(TENANT, applicationId, eventId),
                KEYS.getPublic());
        Claims claims = jws.getPayload();

        assertEquals("RS256", jws.getHeader().getAlgorithm());
        assertEquals("offer-service-1", jws.getHeader().getKeyId());
        assertEquals("offer-service", claims.getIssuer());
        assertEquals(Set.of("application-service"), claims.getAudience());
        assertEquals("offer-service", claims.getSubject());
        assertEquals("service", claims.get("type", String.class));
        assertEquals("application.offer-outcome:write", claims.get("scope", String.class));
        assertEquals(TENANT, claims.get("tenantId", String.class));
        assertEquals(applicationId.toString(), claims.get("applicationId", String.class));
        assertEquals(eventId.toString(), claims.get("eventId", String.class));
        assertDoesNotThrow(() -> UUID.fromString(claims.getId()));
    }

    @Test
    void lifetimeIsAtMostSixtySeconds() {
        Claims claims = verifyLikeApplicationService(
                issuer.issueOfferOutcomeToken(TENANT, applicationId, eventId), KEYS.getPublic()).getPayload();

        long lifetime = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();
        assertTrue(lifetime > 0 && lifetime <= 60_000, "lifetime " + lifetime + " ms");
    }

    @Test
    void everyTokenHasItsOwnJti() {
        String a = issuer.issueOfferOutcomeToken(TENANT, applicationId, eventId);
        String b = issuer.issueOfferOutcomeToken(TENANT, applicationId, eventId);

        assertNotEquals(verifyLikeApplicationService(a, KEYS.getPublic()).getPayload().getId(),
                verifyLikeApplicationService(b, KEYS.getPublic()).getPayload().getId());
    }

    @Test
    void anotherKeyCannotVerifyIt() {
        String token = issuer.issueOfferOutcomeToken(TENANT, applicationId, eventId);

        assertThrows(Exception.class, () -> verifyLikeApplicationService(token, generateRsa().getPublic()));
    }

    @Test
    void lifetimeOverSixtySecondsOrBlankKeyIdIsRejectedAtStartup() {
        ServiceTokenSigningKey key = new ServiceTokenSigningKey(KEYS.getPrivate());

        assertThrows(IllegalStateException.class, () -> new ServiceTokenIssuer(key, "offer-service-1", Duration.ofSeconds(61)));
        assertThrows(IllegalStateException.class, () -> new ServiceTokenIssuer(key, "offer-service-1", Duration.ZERO));
        assertThrows(IllegalStateException.class, () -> new ServiceTokenIssuer(key, " ", Duration.ofSeconds(30)));
    }

    @Test
    void bindingsAreRequired() {
        assertThrows(IllegalArgumentException.class, () -> issuer.issueOfferOutcomeToken(" ", applicationId, eventId));
        assertThrows(IllegalArgumentException.class, () -> issuer.issueOfferOutcomeToken(TENANT, null, eventId));
        assertThrows(IllegalArgumentException.class, () -> issuer.issueOfferOutcomeToken(TENANT, applicationId, null));
    }

    @Test
    void bundledDevKeyPair_signsAndVerifies_andTheKeyIsNeverLogged(CapturedOutput output) throws Exception {
        ServiceTokenSigningKey devKey = new ServiceTokenKeyConfig().serviceTokenSigningKey("");
        String token = new ServiceTokenIssuer(devKey, "offer-service-1", Duration.ofSeconds(60))
                .issueOfferOutcomeToken(TENANT, applicationId, eventId);

        assertDoesNotThrow(() -> verifyLikeApplicationService(token, bundledDevPublicKey()));
        assertTrue(output.getOut().contains("DEV/TEST-ONLY"), "using the bundled key is announced");
        String privateKeyBody = Base64.getEncoder().encodeToString(devKey.key().getEncoded());
        assertFalse(output.getAll().contains("PRIVATE KEY"));
        assertFalse(output.getAll().contains(privateKeyBody.substring(40, 80)));
        assertFalse(output.getAll().contains(token));
        assertEquals("ServiceTokenSigningKey[RSA, redacted]", devKey.toString());
    }

    /** Mirrors Application Service's ServiceTokenVerifier. */
    private static Jws<Claims> verifyLikeApplicationService(String token, PublicKey key) {
        Jws<Claims> jws = Jwts.parser()
                .verifyWith(key)
                .requireIssuer("offer-service")
                .requireAudience("application-service")
                .requireSubject("offer-service")
                .build()
                .parseSignedClaims(token);
        Claims claims = jws.getPayload();
        if (!"service".equals(claims.get("type", String.class))
                || claims.getIssuedAt() == null || claims.getExpiration() == null
                || Duration.ofMillis(claims.getExpiration().getTime() - claims.getIssuedAt().getTime())
                        .compareTo(Duration.ofMinutes(5)) > 0
                || claims.get("tenantId", String.class) == null
                || claims.get("applicationId", String.class) == null
                || claims.get("eventId", String.class) == null) {
            throw new IllegalStateException("token does not meet Application Service's contract");
        }
        return jws;
    }

    private static PublicKey bundledDevPublicKey() throws Exception {
        try (InputStream in = ServiceTokenIssuerTest.class.getClassLoader()
                .getResourceAsStream("keys/offer_service_public_key.pem")) {
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
        }
    }

    static KeyPair generateRsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
