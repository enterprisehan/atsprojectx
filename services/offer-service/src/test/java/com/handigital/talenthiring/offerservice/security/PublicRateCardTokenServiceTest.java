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

class PublicRateCardTokenServiceTest {

    private static final String SECRET = "unit-test-rate-card-public-token-secret-0123456789";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));

    private final PublicRateCardTokenService service = new PublicRateCardTokenService(SECRET, Duration.ofDays(14));
    private final UUID rateCardId = UUID.randomUUID();
    private final int version = 2;

    @Test
    void issuedToken_verifiesBackToTheSameCardTenantVersionAndJti() {
        PublicRateCardTokenService.IssuedToken issued = service.issue(rateCardId, "tenant-a", version);

        PublicRateCardTokenService.VerifiedToken verified = service.verify(issued.token());

        assertEquals(rateCardId, verified.rateCardId());
        assertEquals("tenant-a", verified.tenantId());
        assertEquals(version, verified.version());
        assertEquals(issued.jti(), verified.jti());
        assertDoesNotThrow(() -> UUID.fromString(issued.jti()));
    }

    @Test
    void everyIssueHasAFreshJti() {
        assertNotEquals(service.issue(rateCardId, "tenant-a", 1).jti(),
                service.issue(rateCardId, "tenant-a", 1).jti());
    }

    @Test
    void expiry_comesFromConfiguration() {
        Instant before = Instant.now();
        PublicRateCardTokenService.IssuedToken issued =
                new PublicRateCardTokenService(SECRET, Duration.ofHours(3)).issue(rateCardId, "tenant-a", 1);

        Duration lifetime = Duration.between(before, issued.expiresAt());
        assertTrue(lifetime.compareTo(Duration.ofHours(3)) >= 0
                && lifetime.compareTo(Duration.ofHours(3).plusSeconds(5)) < 0);
    }

    @Test
    void payload_carriesOnlyIdentifiers_neverCommercialTerms() {
        String token = service.issue(rateCardId, "tenant-a", 1).token();
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);

        assertTrue(header.contains("\"HS256\""), header);
        for (String claim : Set.of("\"jti\"", "\"sub\"", "\"type\"", "\"tenantId\"", "\"version\"", "\"iat\"", "\"exp\"")) {
            assertTrue(payload.contains(claim), payload);
        }
        for (String forbidden : Set.of("\"rate\"", "\"billingType\"", "\"salary\"", "\"currency\"", "\"candidateId\"", "\"role\"", "\"notes\"")) {
            assertFalse(payload.contains(forbidden), payload);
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
        String foreign = new PublicRateCardTokenService("a-completely-different-secret-value-0123456789", Duration.ofDays(1))
                .issue(rateCardId, "tenant-a", 1).token();

        assertThrows(InvalidPublicTokenException.class, () -> service.verify(foreign));
    }

    @Test
    void offerReviewTokenType_isRejectedByRateCardTokenService() {
        Instant now = Instant.now();
        String offerReviewToken = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(rateCardId.toString())
                .claim("type", "offer_review") // wrong type!
                .claim("tenantId", "tenant-a")
                .claim("version", 1)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(3600)))
                .signWith(KEY, Jwts.SIG.HS256)
                .compact();

        assertThrows(InvalidPublicTokenException.class, () -> service.verify(offerReviewToken));
    }

    @Test
    void expiredToken_throwsPublicTokenExpiredException() {
        Instant now = Instant.now();
        String expired = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(rateCardId.toString())
                .claim("type", PublicRateCardTokenService.TOKEN_TYPE)
                .claim(PublicRateCardTokenService.TENANT_CLAIM, "tenant-a")
                .claim(PublicRateCardTokenService.VERSION_CLAIM, 1)
                .issuedAt(Date.from(now.minusSeconds(7200)))
                .expiration(Date.from(now.minusSeconds(3600)))
                .signWith(KEY, Jwts.SIG.HS256)
                .compact();

        assertThrows(PublicTokenExpiredException.class, () -> service.verify(expired));
    }
}
