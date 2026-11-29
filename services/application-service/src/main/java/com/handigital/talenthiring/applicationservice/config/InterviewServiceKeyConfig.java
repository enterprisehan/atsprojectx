package com.handigital.talenthiring.applicationservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Interview Service's public key, used to verify the service tokens it presents
 * on /internal/**. Inline PEM or file path from
 * {@code interview-service.jwt.public-key}. No key is bundled: unset, the key is
 * absent and every Interview Service token is rejected. Offer Service's tokens
 * are not affected.
 *
 * Wrapped in its own type, like OfferServiceVerificationKey, so it can never be
 * injected where another service's key is expected.
 */
@Configuration
public class InterviewServiceKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(InterviewServiceKeyConfig.class);

    public record InterviewServiceVerificationKey(PublicKey key) {
    }

    @Bean
    public InterviewServiceVerificationKey interviewServiceVerificationKey(
            @Value("${interview-service.jwt.public-key:}") String override) throws Exception {
        if (override == null || override.isBlank()) {
            log.warn("No Interview Service public key configured (interview-service.jwt.public-key); "
                    + "/internal/** will reject every Interview Service token.");
            return new InterviewServiceVerificationKey(null);
        }
        String pem = resolvePem(override);
        String body = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        PublicKey key = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
        return new InterviewServiceVerificationKey(key);
    }

    private static String resolvePem(String override) throws Exception {
        if (override.contains("-----BEGIN")) {
            return override;
        }
        Path path = Path.of(override);
        if (Files.exists(path)) {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("Configured Interview Service public key path does not exist: " + override);
    }
}
