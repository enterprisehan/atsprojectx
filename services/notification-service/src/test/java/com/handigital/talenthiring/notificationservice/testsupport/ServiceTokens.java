package com.handigital.talenthiring.notificationservice.testsupport;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SignatureAlgorithm;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Test-only builders for Offer Service style service tokens. Key pairs are
 * generated at runtime — no private key is ever written to src/test/resources.
 * Every token names its algorithm explicitly; nothing relies on jjwt choosing
 * one from the key size.
 */
public final class ServiceTokens {

    public static final String TENANT = "tenant-a";
    public static final String SCOPE = "notification.notifications:write";

    private ServiceTokens() {
    }

    public static KeyPair rsa(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static String publicKeyPem(KeyPair keyPair) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keyPair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }

    /** A complete, valid claim set; tests remove or replace entries to break one rule at a time. */
    public static Map<String, Object> validClaims(UUID eventId) {
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "offer-service");
        claims.put("aud", "notification-service");
        claims.put("sub", "offer-service");
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("type", "service");
        claims.put("scope", SCOPE);
        claims.put("tenantId", TENANT);
        claims.put("eventId", eventId.toString());
        claims.put("iat", Date.from(now));
        claims.put("exp", Date.from(now.plusSeconds(60)));
        return claims;
    }

    public static String sign(Map<String, Object> claims, PrivateKey key) {
        return sign(claims, key, Jwts.SIG.RS256);
    }

    public static String sign(Map<String, Object> claims, PrivateKey key, SignatureAlgorithm algorithm) {
        return Jwts.builder().claims(claims).signWith(key, algorithm).compact();
    }
}
