package com.handigital.talenthiring.offerservice.security;

import com.handigital.talenthiring.offerservice.config.JwtConfig;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit-level checks for offer-service's own token verification, using the
 * real {@link JwtConfig} fallback to the bundled {@code keys/public_key.pem} —
 * so a key mismatch with auth-service's dev keypair fails here.
 */
class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() throws Exception {
        jwtService = new JwtService(new JwtConfig("").jwtPublicKey());
    }

    @Test
    void validateAccessToken_shouldAcceptAValidAccessToken() {
        String token = TestJwtIssuer.accessToken(7, "hr.user", "HR_MANAGER", "tenant-a", Set.of("offer.view"));

        Claims claims = jwtService.validateAccessToken(token);

        assertEquals("7", claims.getSubject());
        assertEquals("hr.user", claims.get("username", String.class));
        assertEquals("tenant-a", claims.get("tenantId", String.class));
    }

    @Test
    void validateAccessToken_shouldPreserveCanonicalUppercaseUserType() {
        for (String role : List.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER", "RECRUITER",
                "HIRING_MANAGER", "INTERVIEW_PANELIST")) {
            String token = TestJwtIssuer.accessToken(1, "user", role, "tenant-a", Set.of());

            assertEquals(role, jwtService.validateAccessToken(token).get("userType", String.class));
        }
    }

    @Test
    void validateAccessToken_shouldExposeThePermissionsClaimVerbatim() {
        String token = TestJwtIssuer.accessToken(1, "recruiter.user", "RECRUITER", "tenant-a",
                Set.of("offer.create", "offer.view"));

        @SuppressWarnings("unchecked")
        List<String> permissions = jwtService.validateAccessToken(token).get("permissions", List.class);

        assertEquals(Set.of("offer.create", "offer.view"), Set.copyOf(permissions));
    }

    @Test
    void validateAccessToken_shouldRejectNonAccessTokenTypes() {
        assertThrows(IllegalArgumentException.class,
                () -> jwtService.validateAccessToken(TestJwtIssuer.refreshToken(1, "tenant-a")));
        assertThrows(IllegalArgumentException.class,
                () -> jwtService.validateAccessToken(TestJwtIssuer.tokenOfType("offer_public", 1, "tenant-a")));
        assertThrows(IllegalArgumentException.class,
                () -> jwtService.validateAccessToken(TestJwtIssuer.tokenOfType(null, 1, "tenant-a")));
    }

    @Test
    void validateAccessToken_shouldRejectExpiredMalformedAndForeignSignedTokens() {
        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(
                TestJwtIssuer.expiredAccessToken(1, "user", "RECRUITER", "tenant-a", Set.of())));
        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken("not-a-jwt"));
        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(
                TestJwtIssuer.accessTokenSignedWithUntrustedKey(1, "tenant-a")));
    }
}
