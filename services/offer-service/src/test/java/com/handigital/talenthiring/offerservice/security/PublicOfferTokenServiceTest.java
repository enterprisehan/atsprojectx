package com.handigital.talenthiring.offerservice.security;

import com.handigital.talenthiring.offerservice.exception.InvalidPublicTokenException;
import com.handigital.talenthiring.offerservice.exception.PublicTokenExpiredException;
import com.handigital.talenthiring.offerservice.exception.PublicTokenMissingException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PublicOfferTokenServiceTest {

    private static final String SECRET = "unit-test-offer-public-token-secret-0123456789";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));

    private final PublicOfferTokenService service = new PublicOfferTokenService(SECRET, Duration.ofDays(14));
    private final UUID offerId = UUID.randomUUID();

    @Test
    void issuedToken_verifiesBackToTheSameOfferTenantAndJti() {
        PublicOfferTokenService.IssuedToken issued = service.issue(offerId, "tenant-a");

        PublicOfferTokenService.VerifiedToken verified = service.verify(issued.token());

        assertEquals(offerId, verified.offerId());
        assertEquals("tenant-a", verified.tenantId());
        assertEquals(issued.jti(), verified.jti());
        assertDoesNotThrow(() -> UUID.fromString(issued.jti()));
    }

    @Test
    void everyIssueHasAFreshJti() {
        assertNotEquals(service.issue(offerId, "tenant-a").jti(), service.issue(offerId, "tenant-a").jti());
    }

    @Test
    void expiry_comesFromConfiguration() {
        Instant before = Instant.now();
        PublicOfferTokenService.IssuedToken issued =
                new PublicOfferTokenService(SECRET, Duration.ofHours(2)).issue(offerId, "tenant-a");

        Duration lifetime = Duration.between(before, issued.expiresAt());
        assertTrue(lifetime.compareTo(Duration.ofHours(2)) >= 0 && lifetime.compareTo(Duration.ofHours(2).plusSeconds(5)) < 0);
    }

    @Test
    void payload_carriesOnlyIdentifiers_neverOfferData() {
        String token = service.issue(offerId, "tenant-a").token();
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);

        assertTrue(header.contains("\"HS256\""), header);
        for (String claim : Set.of("\"jti\"", "\"sub\"", "\"type\"", "\"tenantId\"", "\"iat\"", "\"exp\"")) {
            assertTrue(payload.contains(claim), payload);
        }
        for (String forbidden : Set.of("salary", "currency", "candidate", "job", "name", "creator", "status")) {
            assertFalse(payload.toLowerCase().contains(forbidden), payload);
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingToken_isMissing(String token) {
        assertThrows(PublicTokenMissingException.class, () -> service.verify(token));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-token", "a.b.c", "eyJhbGciOiJIUzI1NiJ9..", "....."})
    void malformedToken_isInvalid(String token) {
        assertThrows(InvalidPublicTokenException.class, () -> service.verify(token));
    }

    @Test
    void tokenSignedWithAnotherSecret_isInvalid() {
        String foreign = new PublicOfferTokenService("a-completely-different-secret-value-0123456789", Duration.ofDays(1))
                .issue(offerId, "tenant-a").token();

        assertThrows(InvalidPublicTokenException.class, () -> service.verify(foreign));
    }

    @Test
    void tamperedPayload_isInvalid() {
        String[] parts = service.issue(offerId, "tenant-a").token().split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"jti\":\"x\",\"sub\":\"" + UUID.randomUUID() + "\",\"type\":\"offer_review\",\"tenantId\":\"tenant-b\","
                        + "\"exp\":" + (Instant.now().getEpochSecond() + 3600) + "}").getBytes(StandardCharsets.UTF_8));

        assertThrows(InvalidPublicTokenException.class,
                () -> service.verify(parts[0] + "." + forgedPayload + "." + parts[2]));
    }

    @Test
    void unsignedToken_isInvalid() {
        String unsigned = Jwts.builder().id("jti").subject(offerId.toString())
                .claim("type", "offer_review").claim("tenantId", "tenant-a")
                .expiration(Date.from(Instant.now().plusSeconds(3600))).compact();

        assertThrows(InvalidPublicTokenException.class, () -> service.verify(unsigned));
    }

    @Test
    void expiredToken_isExpired() {
        String expired = Jwts.builder().id(UUID.randomUUID().toString()).subject(offerId.toString())
                .claim("type", "offer_review").claim("tenantId", "tenant-a")
                .issuedAt(Date.from(Instant.now().minusSeconds(7200)))
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(KEY).compact();

        assertThrows(PublicTokenExpiredException.class, () -> service.verify(expired));
    }

    @Test
    void wrongTypeOrMissingClaims_areInvalid() {
        Date exp = Date.from(Instant.now().plusSeconds(3600));
        String staffType = Jwts.builder().id("j").subject(offerId.toString()).claim("type", "access")
                .claim("tenantId", "tenant-a").expiration(exp).signWith(KEY).compact();
        String noJti = Jwts.builder().subject(offerId.toString()).claim("type", "offer_review")
                .claim("tenantId", "tenant-a").expiration(exp).signWith(KEY).compact();
        String noTenant = Jwts.builder().id("j").subject(offerId.toString()).claim("type", "offer_review")
                .expiration(exp).signWith(KEY).compact();
        String badSubject = Jwts.builder().id("j").subject("42").claim("type", "offer_review")
                .claim("tenantId", "tenant-a").expiration(exp).signWith(KEY).compact();

        for (String token : new String[]{staffType, noJti, noTenant, badSubject}) {
            assertThrows(InvalidPublicTokenException.class, () -> service.verify(token));
        }
    }

    @Test
    void staffAccessJwt_isNeverAPublicToken() {
        String staff = TestJwtIssuer.accessToken(1, "hr", "HR_MANAGER", "tenant-a", Set.of("offer.manage"));

        assertThrows(InvalidPublicTokenException.class, () -> service.verify(staff));
    }

    @Test
    void weakSecretOrNonPositiveExpiry_failsAtStartupWithoutEchoingTheSecret() {
        IllegalStateException weak = assertThrows(IllegalStateException.class,
                () -> new PublicOfferTokenService("too-short-secret", Duration.ofDays(1)));
        assertFalse(weak.getMessage().contains("too-short-secret"));
        assertThrows(IllegalStateException.class, () -> new PublicOfferTokenService("", Duration.ofDays(1)));
        assertThrows(IllegalStateException.class, () -> new PublicOfferTokenService(null, Duration.ofDays(1)));
        assertThrows(IllegalStateException.class, () -> new PublicOfferTokenService(SECRET, Duration.ZERO));
        assertThrows(IllegalStateException.class, () -> new PublicOfferTokenService(SECRET, Duration.ofDays(-1)));
    }
}
