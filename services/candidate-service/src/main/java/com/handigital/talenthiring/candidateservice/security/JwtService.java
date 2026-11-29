package com.handigital.talenthiring.candidateservice.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SecurityException;
import com.handigital.talenthiring.candidateservice.config.BundledKeyPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.nio.file.Files;
import java.nio.file.Path;

@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);

    private final PublicKey publicKey;

    public JwtService() {
        this("keys/public_key.pem");
    }

    public JwtService(PublicKey publicKey) {
        this.publicKey = publicKey;
    }

    /** Outside Spring (unit tests): never a production profile. */
    public JwtService(String publicKeyLocation) {
        this(publicKeyLocation, null);
    }

    @Autowired
    public JwtService(
            @Value("${auth.jwt.public-key:keys/public_key.pem}") String publicKeyLocation,
            Environment environment
    ) {
        this.publicKey = loadPublicKey(publicKeyLocation, environment);
    }

    public AuthenticatedUser validateAndExtractUser(String token) {
        try {
            Jws<Claims> parsed = Jwts.parser()
                    .verifyWith(publicKey)
                    .build()
                    .parseSignedClaims(token);

            Claims claims = parsed.getPayload();

            String type = claims.get("type", String.class);

            if (!"access".equals(type)) {
                throw new SecurityException("Invalid token type");
            }

            String subject = claims.getSubject();
            String username = claims.get("username", String.class);
            String userType = claims.get("userType", String.class);
            String tenantId = claims.get("tenantId", String.class);

            if (subject == null
                    || username == null
                    || userType == null
                    || tenantId == null) {

                throw new SecurityException(
                        "Required JWT claims are missing"
                );
            }

            Integer userId;

            try {
                userId = Integer.valueOf(subject);
            } catch (NumberFormatException ex) {
                throw new SecurityException(
                        "Invalid user ID in JWT"
                );
            }

            return new AuthenticatedUser(
                    userId,
                    username,
                    userType,
                    tenantId,
                    extractPermissions(claims)
            );

        } catch (SecurityException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new SecurityException(
                    "Invalid JWT",
                    ex
            );
        }
    }

    /**
     * Reads the {@code permissions} claim exactly as issued by auth-service
     * (dot-lowercase strings, e.g. {@code candidate.view}) — same parsing
     * used by job-service/application-service. Missing/null is an empty set,
     * never a default/broad grant.
     */
    private Set<String> extractPermissions(Claims claims) {
        Object permissionsClaim = claims.get("permissions");

        if (!(permissionsClaim instanceof Collection<?> collection)) {
            return Set.of();
        }

        Set<String> permissions = new LinkedHashSet<>();
        for (Object permission : collection) {
            if (permission == null) {
                continue;
            }
            String value = permission.toString().trim();
            if (!value.isBlank()) {
                permissions.add(value);
            }
        }
        return Set.copyOf(permissions);
    }

    private PublicKey loadPublicKey(String location, Environment environment) {
        try {
            String pem;
            if (location != null && location.contains("-----BEGIN")) {
                pem = location;
            } else {
                String path = location;
                if (path == null || path.isBlank()) {
                    path = "keys/public_key.pem";
                }
                if (path.startsWith("classpath:")) {
                    path = path.substring("classpath:".length()).trim();
                }
                ClassPathResource resource = new ClassPathResource(path);
                if (resource.exists()) {
                    // A classpath key is the bundled dev key: the public half of a
                    // key in the Git history. Production must supply its own.
                    BundledKeyPolicy.rejectBundledInProduction(environment, "AUTH_JWT_PUBLIC_KEY",
                            "classpath:" + path);
                    log.warn("Verifying access tokens with the bundled DEV/TEST-ONLY public key (classpath:{}). "
                            + "Set AUTH_JWT_PUBLIC_KEY in any real environment.", path);
                    try (InputStream inputStream = resource.getInputStream()) {
                        pem = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
                    }
                } else {
                    Path fsPath = Path.of(path);
                    if (Files.exists(fsPath)) {
                        pem = Files.readString(fsPath, StandardCharsets.UTF_8);
                    } else {
                        throw new IllegalStateException("JWT public key not found at: " + location);
                    }
                }
            }

            String encoded = pem
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");

            byte[] decoded =
                    Base64.getDecoder().decode(encoded);

            X509EncodedKeySpec keySpec =
                    new X509EncodedKeySpec(decoded);

            KeyFactory keyFactory =
                    KeyFactory.getInstance("RSA");

            return keyFactory.generatePublic(keySpec);

        } catch (IOException | java.security.GeneralSecurityException ex) {
            throw new IllegalStateException(
                    "Unable to load JWT public key from: " + location,
                    ex
            );
        }
    }
}