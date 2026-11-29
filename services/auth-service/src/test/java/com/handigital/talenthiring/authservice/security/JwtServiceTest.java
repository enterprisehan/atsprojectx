package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.config.JwtConfig;
import com.handigital.talenthiring.authservice.exception.AuthException;
import com.handigital.talenthiring.authservice.permissions.Perm;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    /** The bundled DEV/TEST keypair, which Stage A1 only allows in explicit development mode. */
    private static JwtConfig developmentJwtConfig() {
        return new JwtConfig("", "", new org.springframework.mock.env.MockEnvironment()
                .withProperty("auth.insecure-development-mode", "true"));
    }

    private JwtService jwtService;

    @BeforeEach
    void setUp() throws Exception {

        JwtConfig jwtConfig = developmentJwtConfig();

        PrivateKey privateKey = jwtConfig.jwtPrivateKey();
        PublicKey publicKey = jwtConfig.jwtPublicKey();

        jwtService = new JwtService(privateKey, publicKey, 60, 7, 1440);
    }

    @Test
    void generateAccessToken_shouldCreateValidToken() {

        String token = jwtService.generateAccessToken(1, "testuser01", "FREELANCER", "tenant-a");

        assertNotNull(token);
        assertFalse(token.isBlank());

        Claims claims = jwtService.validateToken(token);

        assertEquals("1", claims.getSubject());
        assertEquals("testuser01", claims.get("username", String.class));
        assertEquals("FREELANCER", claims.get("userType", String.class));
        assertEquals("tenant-a", claims.get("tenantId", String.class));
        assertEquals("access", claims.get("type", String.class));
    }

    @Test
    void validateToken_withExpectedType_shouldAcceptMatchingType() {
        String token = jwtService.generateRefreshToken(1, "tenant-a");
        Claims claims = jwtService.validateToken(token, "refresh");
        assertEquals("refresh", claims.get("type", String.class));
    }

    @Test
    void validateToken_withExpectedType_shouldRejectMismatchedType() {
        // An access token presented where a refresh token is expected must be
        // rejected — this is the isolation that stops one token type from being
        // replayed as another (ticket §6/§7).
        String accessToken = jwtService.generateAccessToken(1, "testuser01", "FREELANCER", "tenant-a");

        AuthException exception = assertThrows(AuthException.class,
                () -> jwtService.validateToken(accessToken, "refresh"));
        assertEquals("TOKEN_TYPE_MISMATCH", exception.getErrorCode());
    }

    @Test
    void verificationToken_isNamespaced_andCannotBeUsedAsAccessToken() {
        String verifyToken = jwtService.generateVerificationToken(42);

        Claims claims = jwtService.validateToken(verifyToken, "email_verify");
        assertEquals("42", claims.getSubject());

        assertThrows(AuthException.class, () -> jwtService.validateToken(verifyToken, "access"));
    }

    @Test
    void validateToken_shouldRejectInvalidToken() {
        AuthException exception = assertThrows(AuthException.class,
                () -> jwtService.validateToken("invalid.jwt.token"));
        assertEquals("TOKEN_INVALID", exception.getErrorCode());
    }

    @Test
    void validateToken_shouldRejectModifiedToken() {

        String token = jwtService.generateAccessToken(1, "testuser01", "FREELANCER", "tenant-a");
        String modifiedToken = token.substring(0, token.length() - 2) + "XX";

        assertThrows(AuthException.class, () -> jwtService.validateToken(modifiedToken));
    }

    @Test
    void validateToken_shouldRejectExpiredToken() throws Exception {
        JwtConfig jwtConfig = developmentJwtConfig();
        JwtService shortLived = new JwtService(jwtConfig.jwtPrivateKey(), jwtConfig.jwtPublicKey(), 0, 0, 0);

        String token = shortLived.generateAccessToken(1, "testuser01", "FREELANCER", "tenant-a");
        // 0-minute expiry: the token is already expired by the time we validate it.
        Thread.sleep(1000);

        AuthException exception = assertThrows(AuthException.class, () -> shortLived.validateToken(token));
        assertEquals("TOKEN_EXPIRED", exception.getErrorCode());
    }

    @Test
    void validateToken_shouldRejectTokenSignedWithADifferentKey() throws Exception {
        // Not a bit-flip of a valid token (see validateToken_shouldRejectModifiedToken)
        // but a structurally well-formed, validly-signed token from a completely
        // different RSA keypair — the class of forgery signature verification exists
        // to catch.
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair otherKeyPair = generator.generateKeyPair();
        JwtService otherIssuer = new JwtService(otherKeyPair.getPrivate(), otherKeyPair.getPublic(), 60, 7, 1440);

        String tokenFromOtherIssuer = otherIssuer.generateAccessToken(1, "testuser01", "FREELANCER", "tenant-a");

        AuthException exception = assertThrows(AuthException.class,
                () -> jwtService.validateToken(tokenFromOtherIssuer));
        assertEquals("TOKEN_INVALID", exception.getErrorCode());
    }

    // ------------------------------------------------------- permissions claim

    @Test
    void generateAccessToken_withPermissions_embedsCanonicalDotLowercaseStrings() {
        Set<String> permissions = Set.of(Perm.CAND_SCREEN, Perm.INTERVIEW_FEEDBACK, Perm.USER_MANAGE);

        String token = jwtService.generateAccessToken(1, "testuser01", "RECRUITER", "tenant-a", permissions);
        Claims claims = jwtService.validateToken(token, "access");

        List<String> claimPermissions = claims.get("permissions", List.class);
        assertNotNull(claimPermissions);
        assertEquals(permissions, Set.copyOf(claimPermissions));

        // Guard against ever regressing into a second permission-naming convention
        // (e.g. "CAND_SCREEN"/"INTERVIEW_FEEDBACK") — downstream services key their
        // authorization checks off this exact dot-lowercase string.
        for (String permission : claimPermissions) {
            assertEquals(permission.toLowerCase(), permission,
                    "permission claim must be lowercase: " + permission);
            assertFalse(permission.contains("_"),
                    "permission claim must not use the legacy UPPER_SNAKE convention: " + permission);
            assertTrue(permission.contains("."),
                    "permission claim must use the dot-namespaced form (e.g. candidate.screen): " + permission);
        }
    }

    @Test
    void generateAccessToken_withNullPermissions_embedsEmptyPermissionsClaim() {
        String token = jwtService.generateAccessToken(1, "testuser01", "RECRUITER", "tenant-a", null);
        Claims claims = jwtService.validateToken(token, "access");

        List<String> claimPermissions = claims.get("permissions", List.class);
        assertNotNull(claimPermissions);
        assertTrue(claimPermissions.isEmpty());
    }

    // ------------------------------------------------ candidateId claim

    @Test
    void candidateAccessToken_carriesCandidateIdAndExistingClaims() {
        String token = jwtService.generateAccessToken(
                42, "asha@example.com", "CANDIDATE", "tenant-a", Set.of(Perm.CAND_PORTAL_VIEW), 501);

        Claims claims = jwtService.validateToken(token, "access");

        assertEquals("42", claims.getSubject());
        assertEquals(501, claims.get(JwtService.CANDIDATE_ID_CLAIM, Integer.class));
        assertEquals("tenant-a", claims.get("tenantId", String.class));
        assertEquals("CANDIDATE", claims.get("userType", String.class));
        assertEquals("asha@example.com", claims.get("username", String.class));
        assertEquals(List.of(Perm.CAND_PORTAL_VIEW), claims.get("permissions", List.class));
    }

    @Test
    void staffAccessToken_neverCarriesCandidateId() {
        for (String staffType : List.of("RECRUITER", "SYSTEM_ADMIN", "MANAGEMENT", "candidate")) {
            String token = jwtService.generateAccessToken(
                    7, "staff", staffType, "tenant-a", Set.of("candidate.view"), 501);

            assertNull(jwtService.validateToken(token, "access").get(JwtService.CANDIDATE_ID_CLAIM), staffType);
        }
    }

    @Test
    void unboundCandidateAccessToken_hasNoCandidateId() {
        String token = jwtService.generateAccessToken(
                42, "asha@example.com", "CANDIDATE", "tenant-a", Set.of(Perm.CAND_PORTAL_VIEW), null);

        assertNull(jwtService.validateToken(token, "access").get(JwtService.CANDIDATE_ID_CLAIM));
        // The five-argument form is unchanged and never adds the claim.
        assertNull(jwtService.validateToken(jwtService.generateAccessToken(
                42, "asha@example.com", "CANDIDATE", "tenant-a", Set.of()), "access")
                .get(JwtService.CANDIDATE_ID_CLAIM));
    }
}
