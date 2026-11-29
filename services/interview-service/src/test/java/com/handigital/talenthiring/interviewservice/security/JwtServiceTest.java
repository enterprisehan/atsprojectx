package com.handigital.talenthiring.interviewservice.security;

import com.handigital.talenthiring.interviewservice.config.JwtConfig;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit-level checks for interview-service's own token verification, using the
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
        String token = TestJwtIssuer.accessToken(7, "panel.user", "INTERVIEW_PANELIST", "tenant-a",
                Set.of("interview.feedback"));

        Claims claims = jwtService.validateAccessToken(token);

        assertEquals("7", claims.getSubject());
        assertEquals("panel.user", claims.get("username", String.class));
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
                Set.of("interview.schedule", "candidate.view"));

        Claims claims = jwtService.validateAccessToken(token);

        @SuppressWarnings("unchecked")
        List<String> permissions = claims.get("permissions", List.class);
        assertEquals(Set.of("interview.schedule", "candidate.view"), Set.copyOf(permissions));
    }

    @Test
    void validateAccessToken_shouldRejectARefreshToken() {
        String refresh = TestJwtIssuer.refreshToken(1, "tenant-a");

        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(refresh));
    }

    @Test
    void validateAccessToken_shouldRejectAnExpiredToken() {
        String expired = TestJwtIssuer.expiredAccessToken(1, "user", "RECRUITER", "tenant-a", Set.of());

        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(expired));
    }

    @Test
    void validateAccessToken_shouldRejectAMalformedToken() {
        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken("not-a-jwt"));
    }

    @Test
    void validateAccessToken_shouldRejectATamperedToken() {
        String token = TestJwtIssuer.accessToken(1, "user", "RECRUITER", "tenant-a", Set.of("interview.schedule"));
        String tampered = token.substring(0, token.length() - 4) + "abcd";

        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(tampered));
    }
}
