package com.handigital.talenthiring.interviewservice.security;

import io.jsonwebtoken.Jwts;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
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
 * packaged into the service's runtime jar — interview-service itself never issues
 * tokens, only auth-service does).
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
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", "access")
                .claim("username", username)
                .claim("userType", userType)
                .claim("tenantId", tenantId)
                .claim("permissions", permissions == null ? Set.of() : permissions)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expiresInMinutes * 60)))
                .signWith(PRIVATE_KEY)
                .compact();
    }

    public static String expiredAccessToken(Integer userId, String username, String userType, String tenantId,
                                             Set<String> permissions) {
        Instant now = Instant.now().minusSeconds(120);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", "access")
                .claim("username", username)
                .claim("userType", userType)
                .claim("tenantId", tenantId)
                .claim("permissions", permissions == null ? Set.of() : permissions)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(60)))
                .signWith(PRIVATE_KEY)
                .compact();
    }

    /** A refresh token (wrong type) — must never authenticate as an access token. */
    public static String refreshToken(Integer userId, String tenantId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", "refresh")
                .claim("tenantId", tenantId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(3600)))
                .signWith(PRIVATE_KEY)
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
