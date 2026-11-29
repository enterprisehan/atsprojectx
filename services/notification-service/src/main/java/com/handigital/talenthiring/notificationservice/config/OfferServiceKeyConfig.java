package com.handigital.talenthiring.notificationservice.config;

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
 * Offer Service's RS256 public key, used to verify the service tokens Offer
 * Service presents on /internal/**. Inline PEM or a file path from
 * {@code offer-service.jwt.public-key} — same resolution rules as
 * application-service's OfferServiceKeyConfig, minus the classpath fallback:
 * Notification Service ships no producer key at all.
 *
 * If nothing is configured the key is absent and the internal boundary is
 * CLOSED — every service token is rejected. It is wrapped in its own type so
 * it can never be injected where any other key is expected.
 */
@Configuration
public class OfferServiceKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(OfferServiceKeyConfig.class);

    public record OfferServiceVerificationKey(PublicKey key) {
    }

    @Bean
    public OfferServiceVerificationKey offerServiceVerificationKey(
            @Value("${offer-service.jwt.public-key:}") String configured) throws Exception {
        String pem = resolvePem(configured);
        if (pem == null) {
            log.warn("No Offer Service public key configured (offer-service.jwt.public-key); "
                    + "/internal/** will reject every service token.");
            return new OfferServiceVerificationKey(null);
        }
        return new OfferServiceVerificationKey(parse(pem));
    }

    static PublicKey parse(String pem) throws Exception {
        String body = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        return KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
    }

    private static String resolvePem(String configured) throws Exception {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        if (configured.contains("-----BEGIN")) {
            return configured;
        }
        Path path = Path.of(configured);
        if (Files.exists(path)) {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        // A misconfigured path fails startup rather than silently closing the boundary.
        throw new IllegalStateException("Configured Offer Service public key path does not exist: " + configured);
    }
}
