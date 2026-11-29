package com.handigital.talenthiring.authservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.security.PublicKey;

/**
 * Notification Service's RS256 public key, used only to verify the service
 * token it presents on Auth's /internal/** boundary (activation link
 * resolution). Inline PEM or a file path from
 * {@code notification-service.jwt.public-key}; Auth bundles no copy.
 *
 * <p>If nothing is configured the key is absent and the internal boundary is
 * CLOSED — every call is 401. A configured key is validated by {@link KeyMaterial}
 * (RSA of at least 2048 bits, a public key, not a key committed to this repository).
 * Wrapped in its own type so it can never be injected where the access-token key is expected.
 */
@Configuration
public class NotificationServiceKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(NotificationServiceKeyConfig.class);
    static final String SETTING = "NOTIFICATION_SERVICE_JWT_PUBLIC_KEY";

    public record NotificationServiceVerificationKey(PublicKey key) {
    }

    @Bean
    public NotificationServiceVerificationKey notificationServiceVerificationKey(
            @Value("${notification-service.jwt.public-key:}") String configured,
            Environment environment) {
        if (configured == null || configured.isBlank()) {
            log.warn("No Notification Service public key configured (notification-service.jwt.public-key); "
                    + "/internal/** will reject every service token.");
            return new NotificationServiceVerificationKey(null);
        }
        // A misconfigured path or key fails startup rather than silently closing the boundary.
        PublicKey key = KeyMaterial.parsePublicKey(KeyMaterial.resolvePem(configured, SETTING), SETTING);
        KeyMaterial.rejectExposedKey(key, SETTING, environment);
        return new NotificationServiceVerificationKey(key);
    }

    /** Parses an RSA public-key PEM (validated as in {@link KeyMaterial#parsePublicKey}). */
    public static PublicKey parse(String pem) {
        return KeyMaterial.parsePublicKey(pem, SETTING);
    }
}
