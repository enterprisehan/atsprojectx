package com.handigital.talenthiring.offerservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * Offer Service's own RS256 private key, used only to sign the service tokens
 * sent to Application Service's /internal/** boundary. Same resolution rules
 * as JwtConfig: inline PEM or file path from
 * {@code offer-service.jwt.private-key}, else the bundled DEV/TEST-only
 * {@code classpath:keys/offer_service_private_key.pem} (with a warning).
 *
 * Wrapped in its own type so it can never be injected anywhere a PublicKey or
 * another key is expected. The key material is never logged.
 */
@Configuration
public class ServiceTokenKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenKeyConfig.class);
    static final String DEV_RESOURCE = "keys/offer_service_private_key.pem";

    public record ServiceTokenSigningKey(PrivateKey key) {

        @Override
        public String toString() {
            return "ServiceTokenSigningKey[RSA, redacted]";
        }
    }

    public ServiceTokenSigningKey serviceTokenSigningKey(String override) throws Exception {
        return serviceTokenSigningKey(override, null);
    }

    @Bean
    public ServiceTokenSigningKey serviceTokenSigningKey(
            @Value("${offer-service.jwt.private-key:}") String override,
            Environment environment) throws Exception {
        String pem;
        if (override != null && !override.isBlank()) {
            pem = resolve(override);
        } else {
            // The bundled key is in the Git history: never sign with it in production.
            BundledKeyPolicy.rejectBundledInProduction(environment, "OFFER_SERVICE_JWT_PRIVATE_KEY", DEV_RESOURCE);
            pem = readClasspath();
            log.warn("Signing Offer Service service tokens with the bundled DEV/TEST-ONLY key ({}). "
                    + "Set OFFER_SERVICE_JWT_PRIVATE_KEY in any real environment.", DEV_RESOURCE);
        }
        String body = pem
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
        throw new IllegalStateException("Configured Offer Service private key path does not exist: " + override);
    }

    private String readClasspath() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(DEV_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Offer Service private key not found: " + DEV_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
