package com.handigital.talenthiring.applicationservice.config;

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
 * Application Service's own RS256 SERVICE-token private key (Candidate
 * Lifecycle Step 4), used only to sign the tokens the provisioning relay
 * presents to auth-service and candidate-service. Inline PEM or file path from
 * {@code application-service.service-token.private-key}, else the bundled
 * DEV/TEST-only {@code classpath:keys/application_service_token_private_key.pem}
 * with a warning — offer-service's ServiceTokenKeyConfig convention. Wrapped
 * in its own type; never logged.
 */
@Configuration
public class ServiceTokenKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenKeyConfig.class);
    static final String DEV_RESOURCE = "keys/application_service_token_private_key.pem";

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
            @Value("${application-service.service-token.private-key:}") String override,
            Environment environment) throws Exception {
        String pem;
        if (override != null && !override.isBlank()) {
            pem = resolve(override);
        } else {
            // The bundled key is in the Git history: never sign with it in production.
            BundledKeyPolicy.rejectBundledInProduction(environment, "APPLICATION_SERVICE_TOKEN_PRIVATE_KEY", DEV_RESOURCE);
            pem = readClasspath();
            log.warn("Signing Application Service service tokens with the bundled DEV/TEST-ONLY key ({}). "
                    + "Set APPLICATION_SERVICE_TOKEN_PRIVATE_KEY in any real environment.", DEV_RESOURCE);
        }
        String body = pem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        return new ServiceTokenSigningKey(KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body))));
    }

    private static String resolve(String override) throws Exception {
        if (override.contains("-----BEGIN")) {
            return override;
        }
        Path path = Path.of(override);
        if (Files.exists(path)) {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("Configured Application Service private key path does not exist: " + override);
    }

    private String readClasspath() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(DEV_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Application Service private key not found: " + DEV_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
