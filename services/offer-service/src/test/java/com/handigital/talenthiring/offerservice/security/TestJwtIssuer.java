package com.handigital.talenthiring.offerservice.security;

import io.jsonwebtoken.Jwts;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Set;

/**
 * Test-only token issuer. Signs with the same dev keypair whose public half
 * is bundled under {@code src/main/resources/keys/public_key.pem} (this
 * private half lives ONLY under {@code src/test/resources} and is never
 * packaged into the service's runtime jar — offer-service itself never issues
 * staff tokens, only auth-service does).
 */
public final class TestJwtIssuer {

    private static final PrivateKey PRIVATE_KEY = loadPrivateKey();

    private TestJwtIssuer() {
    }

    public static String accessToken(Integer userId, String username, String userType, String tenantId,
                                      Set<String> permissions) {
        return accessToken(userId, username, userType, tenantId, permissions, 60);
    }

    public static String accessToken(Integer userId, String username, String userType, String tenantId,
                                      Set<String> permissions, long expiresInMinutes) {
        return token("access", userId, username, userType, tenantId, permissions,
                Instant.now(), expiresInMinutes * 60, PRIVATE_KEY);
    }

    public static String candidateAccessToken(Integer userId, String username, String tenantId, Integer candidateId) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", "access")
                .claim("username", username)
                .claim("userType", "CANDIDATE")
                .claim("tenantId", tenantId)
                .claim("candidateId", candidateId)
                .claim("permissions", Set.of("candidate_portal.view"))
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(3600)))
                .signWith(PRIVATE_KEY)
                .compact();
    }

    public static String unboundCandidateAccessToken(Integer userId, String username, String tenantId) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", "access")
                .claim("username", username)
                .claim("userType", "CANDIDATE")
                .claim("tenantId", tenantId)
                .claim("permissions", Set.of("candidate_portal.view"))
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(3600)))
                .signWith(PRIVATE_KEY)
                .compact();
    }

    public static String expiredAccessToken(Integer userId, String username, String userType, String tenantId,
                                             Set<String> permissions) {
        return token("access", userId, username, userType, tenantId, permissions,
                Instant.now().minusSeconds(120), 60, PRIVATE_KEY);
    }

    /** A refresh token (wrong type) — must never authenticate as an access token. */
    public static String refreshToken(Integer userId, String tenantId) {
        return tokenOfType("refresh", userId, tenantId);
    }

    /** Otherwise-valid token carrying an arbitrary {@code type} claim (null omits it). */
    public static String tokenOfType(String type, Integer userId, String tenantId) {
        return token(type, userId, "user", "RECRUITER", tenantId, Set.of(),
                Instant.now(), 3600, PRIVATE_KEY);
    }

    /** Well-formed access token signed by a key auth-service does not own. */
    public static String accessTokenSignedWithUntrustedKey(Integer userId, String tenantId) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return token("access", userId, "user", "RECRUITER", tenantId, Set.of(),
                    Instant.now(), 3600, generator.generateKeyPair().getPrivate());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate untrusted signing key", e);
        }
    }

    private static String token(String type, Integer userId, String username, String userType, String tenantId,
                                Set<String> permissions, Instant issuedAt, long lifetimeSeconds,
                                PrivateKey signingKey) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", type)
                .claim("username", username)
                .claim("userType", userType)
                .claim("tenantId", tenantId)
                .claim("permissions", permissions == null ? Set.of() : permissions)
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(issuedAt.plusSeconds(lifetimeSeconds)))
                .signWith(signingKey)
                .compact();
    }

    private static PrivateKey loadPrivateKey() {
        try (InputStream inputStream =
                     TestJwtIssuer.class.getClassLoader().getResourceAsStream("keys/private_key.pem")) {
            if (inputStream == null) {
                throw new IllegalStateException("Test private key not found: keys/private_key.pem");
            }
            String pem = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] decoded = Base64.getDecoder().decode(pem);
            PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(decoded);
            return KeyFactory.getInstance("RSA").generatePrivate(keySpec);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load test signing key", e);
        }
    }
}
