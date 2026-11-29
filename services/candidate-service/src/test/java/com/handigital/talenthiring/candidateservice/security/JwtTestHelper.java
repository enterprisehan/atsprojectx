package com.handigital.talenthiring.candidateservice.security;

import io.jsonwebtoken.Jwts;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

public class JwtTestHelper {

    /**
     * Mirrors what Auth Service's PermissionService/Modules would actually
     * compute for the built-in "management" role (admin=true -> every
     * permission in Perm.ALL) — see auth-service's Perm.java.
     */
    private static final List<String> MANAGEMENT_PERMISSIONS = List.of(
            "job.manage", "job.approve", "candidate.create", "candidate.edit", "candidate.delete",
            "candidate.move", "candidate.view", "offer.view", "offer.manage",
            "ratecard.view", "ratecard.manage", "candidate.hm_review",
            "candidate.screen", "candidate.negotiate", "interview.schedule", "interview.feedback",
            "user.manage", "analytics.view", "audit.view", "bulk.manage"
    );

    /**
     * Mirrors what Auth Service would compute for the built-in "recruiter"
     * role's default modules (RECRUITER_MODULES in auth-service's
     * DefaultRoles.java) via Modules.derivePermissions.
     */
    private static final List<String> RECRUITER_PERMISSIONS = List.of(
            "candidate.view", "candidate.move", "candidate.create", "candidate.edit", "bulk.manage",
            "candidate.screen", "candidate.hm_review", "ratecard.view", "ratecard.manage",
            "offer.view", "offer.manage", "candidate.negotiate", "analytics.view"
    );

    /**
     * "employee" is not one of Auth Service's seeded roles for any tenant,
     * so PermissionService.permissionsFor would return an empty set for it
     * — never a default/broad grant.
     */
    private static final List<String> EMPLOYEE_PERMISSIONS = List.of();

    private static final PrivateKey PRIVATE_KEY;
    private static final KeyPair OTHER_KEY_PAIR;

    static {
        try {
            ClassPathResource resource = new ClassPathResource("keys/private_key.pem");
            String pem;
            try (InputStream is = resource.getInputStream()) {
                pem = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            String key = pem
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] decoded = Base64.getDecoder().decode(key);
            PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(decoded);
            PRIVATE_KEY = KeyFactory.getInstance("RSA").generatePrivate(keySpec);

            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            OTHER_KEY_PAIR = gen.generateKeyPair();
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize JwtTestHelper", e);
        }
    }

    public static String createToken(
            String subject,
            String username,
            String userType,
            String tenantId,
            String type,
            long expiresInSeconds,
            PrivateKey signingKey,
            List<String> permissions
    ) {
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expiresInSeconds)))
                .signWith(signingKey);

        if (subject != null) builder.subject(subject);
        if (username != null) builder.claim("username", username);
        if (userType != null) builder.claim("userType", userType);
        if (tenantId != null) builder.claim("tenantId", tenantId);
        if (type != null) builder.claim("type", type);
        if (permissions != null) builder.claim("permissions", permissions);

        return builder.compact();
    }

    public static String createToken(
            String subject,
            String username,
            String userType,
            String tenantId,
            String type,
            long expiresInSeconds,
            PrivateKey signingKey
    ) {
        return createToken(subject, username, userType, tenantId, type, expiresInSeconds, signingKey, null);
    }

    public static String createManagementToken(String tenantId, String username) {
        return createToken("1", username, "management", tenantId, "access", 3600, PRIVATE_KEY, MANAGEMENT_PERMISSIONS);
    }

    public static String createRecruiterToken(String tenantId, String username) {
        return createToken("2", username, "recruiter", tenantId, "access", 3600, PRIVATE_KEY, RECRUITER_PERMISSIONS);
    }

    public static String createEmployeeToken(String tenantId, String username) {
        return createToken("3", username, "employee", tenantId, "access", 3600, PRIVATE_KEY, EMPLOYEE_PERMISSIONS);
    }

    public static String createExpiredToken(String tenantId) {
        return createToken("1", "manager1", "management", tenantId, "access", -3600, PRIVATE_KEY, MANAGEMENT_PERMISSIONS);
    }

    public static String createInvalidSignatureToken(String tenantId) {
        return createToken("1", "manager1", "management", tenantId, "access", 3600, OTHER_KEY_PAIR.getPrivate(), MANAGEMENT_PERMISSIONS);
    }

    public static String createRefreshToken(String tenantId) {
        return createToken("1", "manager1", "management", tenantId, "refresh", 3600, PRIVATE_KEY, MANAGEMENT_PERMISSIONS);
    }

    public static String createMissingClaimToken(String subject, String username, String userType, String tenantId) {
        return createToken(subject, username, userType, tenantId, "access", 3600, PRIVATE_KEY, MANAGEMENT_PERMISSIONS);
    }
}
