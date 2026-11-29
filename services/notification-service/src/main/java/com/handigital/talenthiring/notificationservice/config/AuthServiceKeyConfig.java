package com.handigital.talenthiring.notificationservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Auth Service's RS256 SERVICE-token public key (Candidate Lifecycle Step 3),
 * used to verify the service tokens Auth presents on /internal/** when it
 * queues CANDIDATE_ACTIVATION notifications. This is Auth's dedicated
 * service-token key — NOT its access-token key — so no staff or candidate
 * access JWT can ever pass. Inline PEM or file path from
 * {@code auth-service.service-token.public-key}; nothing is bundled.
 *
 * Unconfigured → absent: tokens claiming to come from auth-service are all
 * rejected (Offer Service tokens are unaffected). Wrapped in its own type so
 * it can never be injected where another key is expected.
 */
@Configuration
public class AuthServiceKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceKeyConfig.class);

    public record AuthServiceVerificationKey(java.security.PublicKey key) {
    }

    @Bean
    public AuthServiceVerificationKey authServiceVerificationKey(
            @Value("${auth-service.service-token.public-key:}") String configured) throws Exception {
        if (configured == null || configured.isBlank()) {
            log.warn("No Auth Service service-token public key configured (auth-service.service-token.public-key); "
                    + "candidate activation notifications from auth-service will be rejected.");
            return new AuthServiceVerificationKey(null);
        }
        String pem = configured.trim();
        if (!pem.contains("-----BEGIN")) {
            Path path = Path.of(pem);
            if (!Files.exists(path)) {
                throw new IllegalStateException("Configured Auth Service public key path does not exist: " + configured);
            }
            pem = Files.readString(path, StandardCharsets.UTF_8);
        }
        return new AuthServiceVerificationKey(OfferServiceKeyConfig.parse(pem));
    }
}
