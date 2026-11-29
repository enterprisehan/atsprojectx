package com.handigital.talenthiring.interviewservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * Interview Service's own RS256 private key, used only to sign the service tokens
 * sent to Application Service's /internal/** boundary. Inline PEM or file path
 * from {@code interview-service.jwt.private-key}.
 *
 * No key is bundled with the code. Unset, startup fails under a production
 * profile; anywhere else the key is absent, the relay stays idle and events wait
 * in the outbox as PENDING.
 *
 * Wrapped in its own type so it can never be injected anywhere a PublicKey or
 * another key is expected. The key material is never logged.
 */
@Configuration
public class ServiceTokenKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenKeyConfig.class);

    public record ServiceTokenSigningKey(PrivateKey key) {

        @Override
        public String toString() {
            return "ServiceTokenSigningKey[RSA, redacted]";
        }
    }

    @Bean
    public ServiceTokenSigningKey serviceTokenSigningKey(
            @Value("${interview-service.jwt.private-key:}") String override,
            Environment environment) throws Exception {
        if (override == null || override.isBlank()) {
            if (BundledKeyPolicy.isProduction(environment)) {
                throw new IllegalStateException(
                        "Production mode requires INTERVIEW_SERVICE_JWT_PRIVATE_KEY to be configured.");
            }
            log.warn("No Interview Service signing key configured (INTERVIEW_SERVICE_JWT_PRIVATE_KEY); "
                    + "panel outcomes stay PENDING until one is set.");
            return new ServiceTokenSigningKey(null);
        }
        String body = resolve(override)
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        PrivateKey key = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        return new ServiceTokenSigningKey(key);
    }

    private static String resolve(String override) throws Exception {
        if (override.contains("-----BEGIN")) {
            return override;
        }
        Path path = Path.of(override);
        if (Files.exists(path)) {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        // The configured value is a path, not key material, so it is safe to name.
        throw new IllegalStateException("Configured Interview Service private key path does not exist: " + override);
    }
}
