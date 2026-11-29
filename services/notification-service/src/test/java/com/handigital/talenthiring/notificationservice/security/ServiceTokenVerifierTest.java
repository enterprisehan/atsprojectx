package com.handigital.talenthiring.notificationservice.security;

import com.handigital.talenthiring.notificationservice.config.OfferServiceKeyConfig.OfferServiceVerificationKey;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.SCOPE;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.TENANT;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every rule of the Notification service-token contract, one at a time,
 * against the verifier alone (no Spring context).
 */
class ServiceTokenVerifierTest {

    private static final KeyPair OFFER_KEYS = rsa(2048);
    private static final KeyPair OTHER_KEYS = rsa(2048);

    private final ServiceTokenVerifier verifier =
            new ServiceTokenVerifier(new OfferServiceVerificationKey(OFFER_KEYS.getPublic()));
    private final UUID eventId = UUID.randomUUID();

    // ================================================================== VALID

    @Test
    void validToken_yieldsPrincipalBoundToIssuerTenantEventAndScopes() {
        ServicePrincipal principal = verifier.verify(sign(validClaims(eventId), OFFER_KEYS.getPrivate())).orElseThrow();

        assertEquals("offer-service", principal.serviceName());
        assertEquals(TENANT, principal.tenantId());
        assertEquals(eventId, principal.eventId());
        assertEquals(Set.of(SCOPE), principal.scopes());
    }

    @Test
    void spaceSeparatedScopes_areAllReturned() {
        Map<String, Object> claims = validClaims(eventId);
        claims.put("scope", "  other.thing:read " + SCOPE + "  ");

        assertEquals(Set.of("other.thing:read", SCOPE),
                verifier.verify(sign(claims, OFFER_KEYS.getPrivate())).orElseThrow().scopes());
    }

    @Test
    void scopeIsNotEnforcedHere_missingScopeStillAuthenticatesWithNoScopes() {
        // URL authorization refuses it with 403 — see InternalSecurityBoundaryIntegrationTest.
        Map<String, Object> claims = validClaims(eventId);
        claims.remove("scope");

        assertEquals(Set.of(), verifier.verify(sign(claims, OFFER_KEYS.getPrivate())).orElseThrow().scopes());
    }

    // ======================================================== CLAIM REJECTIONS

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "sub", "type", "tenantId", "eventId", "jti", "iat", "exp"})
    void missingRequiredClaim_isRejected(String claim) {
        Map<String, Object> claims = validClaims(eventId);
        claims.remove(claim);

        assertRejected(sign(claims, OFFER_KEYS.getPrivate()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "sub", "type"})
    void wrongIssuerAudienceSubjectOrType_isRejected(String claim) {
        Map<String, Object> claims = validClaims(eventId);
        claims.put(claim, switch (claim) {
            case "iss" -> "application-service";
            case "aud" -> "application-service";
            case "sub" -> "someone-else";
            default -> "access";
        });

        assertRejected(sign(claims, OFFER_KEYS.getPrivate()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankTenantOrJti_isRejected(String blank) {
        Map<String, Object> blankTenant = validClaims(eventId);
        blankTenant.put("tenantId", blank);
        Map<String, Object> blankJti = validClaims(eventId);
        blankJti.put("jti", blank);

        assertRejected(sign(blankTenant, OFFER_KEYS.getPrivate()));
        assertRejected(sign(blankJti, OFFER_KEYS.getPrivate()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "12345", ""})
    void invalidEventId_isRejected(String value) {
        Map<String, Object> claims = validClaims(eventId);
        claims.put("eventId", value);

        assertRejected(sign(claims, OFFER_KEYS.getPrivate()));
    }

    // =============================================================== LIFETIME

    @Test
    void expiredToken_isRejected() {
        assertRejected(sign(window(-300, -60), OFFER_KEYS.getPrivate()));
    }

    @Test
    void expiredWithinClockSkew_isAccepted_butNotBeyondIt() {
        assertTrue(verifier.verify(sign(window(-80, -20), OFFER_KEYS.getPrivate())).isPresent());
        assertRejected(sign(window(-100, -40), OFFER_KEYS.getPrivate()));
    }

    @Test
    void lifetimeOfExactlyFiveMinutes_isAccepted_butLongerIsRejected() {
        assertTrue(verifier.verify(sign(window(0, 300), OFFER_KEYS.getPrivate())).isPresent());
        assertRejected(sign(window(0, 301), OFFER_KEYS.getPrivate()));
        assertRejected(sign(window(0, 3600), OFFER_KEYS.getPrivate()));
    }

    @Test
    void expiryNotAfterIssuedAt_isRejected() {
        assertRejected(sign(window(10, 10), OFFER_KEYS.getPrivate()));
        assertRejected(sign(window(20, 10), OFFER_KEYS.getPrivate()));
    }

    @Test
    void futureIssuedAt_isAcceptedWithinSkew_butNotBeyondIt() {
        // A far-future iat would otherwise stretch the usable window past the 5-minute cap.
        assertTrue(verifier.verify(sign(window(20, 80), OFFER_KEYS.getPrivate())).isPresent());
        assertRejected(sign(window(3600, 3660), OFFER_KEYS.getPrivate()));
    }

    // ================================================== SIGNATURE / ALGORITHM

    @Test
    void wrongSigningKey_isRejected() {
        assertRejected(sign(validClaims(eventId), OTHER_KEYS.getPrivate()));
    }

    @Test
    void otherRsaAlgorithmsWithTheTrustedKey_areRejected() {
        assertRejected(sign(validClaims(eventId), OFFER_KEYS.getPrivate(), Jwts.SIG.RS384));
        assertRejected(sign(validClaims(eventId), OFFER_KEYS.getPrivate(), Jwts.SIG.RS512));
        assertRejected(sign(validClaims(eventId), OFFER_KEYS.getPrivate(), Jwts.SIG.PS256));
    }

    @Test
    void largerTrustedKey_stillOnlyAcceptsRs256() {
        // jjwt would pick RS512 for a 4096-bit key if the algorithm were not pinned.
        KeyPair large = rsa(4096);
        ServiceTokenVerifier largeKeyVerifier = new ServiceTokenVerifier(new OfferServiceVerificationKey(large.getPublic()));
        String autoSelected = Jwts.builder().claims(validClaims(eventId)).signWith(large.getPrivate()).compact();

        assertTrue(largeKeyVerifier.verify(sign(validClaims(eventId), large.getPrivate())).isPresent());
        assertEquals(Optional.empty(), largeKeyVerifier.verify(autoSelected));
    }

    @Test
    void hmacTokenKeyedWithTheRsaPublicKey_isRejected() {
        // Classic RS256 -> HS256 algorithm confusion.
        String confused = Jwts.builder().claims(validClaims(eventId))
                .signWith(Keys.hmacShaKeyFor(OFFER_KEYS.getPublic().getEncoded()), Jwts.SIG.HS256)
                .compact();

        assertRejected(confused);
    }

    @Test
    void unsignedToken_isRejected() {
        assertRejected(Jwts.builder().claims(validClaims(eventId)).compact());
    }

    @Test
    void offerPublicReviewToken_isRejected() {
        // Offer's candidate-facing HS256 token, even when shaped like a service token.
        String publicToken = Jwts.builder().claims(validClaims(eventId))
                .signWith(Keys.hmacShaKeyFor("local-development-offer-public-token-secret-change-me"
                        .getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();

        assertRejected(publicToken);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not.a.jwt", "a.b.c", "Zm9vYmFy"})
    void malformedOrOpaqueTokens_areRejected(String token) {
        assertRejected(token);
    }

    @Test
    void nullToken_isRejected() {
        assertEquals(Optional.empty(), verifier.verify(null));
    }

    @Test
    void noConfiguredKey_rejectsEvenAPerfectToken() {
        ServiceTokenVerifier closed = new ServiceTokenVerifier(new OfferServiceVerificationKey(null));

        assertEquals(Optional.empty(), closed.verify(sign(validClaims(eventId), OFFER_KEYS.getPrivate())));
    }

    // ================================================================ helpers

    private Map<String, Object> window(long issuedAtOffsetSeconds, long expiresAtOffsetSeconds) {
        Instant now = Instant.now();
        Map<String, Object> claims = validClaims(eventId);
        claims.put("iat", Date.from(now.plusSeconds(issuedAtOffsetSeconds)));
        claims.put("exp", Date.from(now.plusSeconds(expiresAtOffsetSeconds)));
        return claims;
    }

    private void assertRejected(String token) {
        assertEquals(Optional.empty(), verifier.verify(token));
    }
}
