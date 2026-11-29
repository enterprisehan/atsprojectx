package com.handigital.talenthiring.jobservice.security;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit-level checks for job-service's own token verification, independent of
 * the full MockMvc/security-filter-chain coverage in {@code JobControllerTest}.
 */
class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() throws Exception {
        jwtService = new JwtService(loadPublicKey());
    }

    @Test
    void validateAccessToken_shouldAcceptAValidAccessToken() {
        String token = TestJwtIssuer.accessToken(1, "recruiter-user", "recruiter", "tenant-a",
                Set.of("candidate.view"));

        Claims claims = jwtService.validateAccessToken(token);

        assertEquals("1", claims.getSubject());
        assertEquals("tenant-a", claims.get("tenantId", String.class));
        assertEquals("recruiter", claims.get("userType", String.class));
    }

    @Test
    void validateAccessToken_shouldExposeThePermissionsClaimVerbatim() {
        String token = TestJwtIssuer.accessToken(1, "admin-user", "management", "tenant-a",
                Set.of("job.manage", "job.approve"));

        Claims claims = jwtService.validateAccessToken(token);

        @SuppressWarnings("unchecked")
        List<String> permissions = claims.get("permissions", List.class);
        assertEquals(Set.of("job.manage", "job.approve"), Set.copyOf(permissions));
    }

    @Test
    void validateAccessToken_shouldRejectARefreshToken() {
        String refresh = TestJwtIssuer.refreshToken(1, "tenant-a");

        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(refresh));
    }

    @Test
    void validateAccessToken_shouldRejectAnExpiredToken() {
        String expired = TestJwtIssuer.expiredAccessToken(1, "admin-user", "management", "tenant-a", Set.of());

        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(expired));
    }

    @Test
    void validateAccessToken_shouldRejectAMalformedToken() {
        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken("not-a-jwt"));
    }

    @Test
    void validateAccessToken_shouldRejectATamperedToken() {
        String token = TestJwtIssuer.accessToken(1, "admin-user", "management", "tenant-a", Set.of("job.manage"));
        String tampered = token.substring(0, token.length() - 4) + "abcd";

        assertThrows(IllegalArgumentException.class, () -> jwtService.validateAccessToken(tampered));
    }

    private PublicKey loadPublicKey() throws Exception {
        try (InputStream inputStream =
                     getClass().getClassLoader().getResourceAsStream("keys/public_key.pem")) {
            String pem = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] decoded = Base64.getDecoder().decode(pem);
            X509EncodedKeySpec keySpec = new X509EncodedKeySpec(decoded);
            return KeyFactory.getInstance("RSA").generatePublic(keySpec);
        }
    }
}
