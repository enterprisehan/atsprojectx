package com.handigital.talenthiring.authservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;

/**
 * Auth Service's own RS256 SERVICE-token private key — used only to sign the
 * service tokens Auth presents to Notification Service. Deliberately not the
 * access-token key (JwtConfig), so an access token can never pass as a
 * service token and vice versa.
 *
 * <p>Inline PEM or a file path from {@code AUTH_SERVICE_TOKEN_PRIVATE_KEY}, validated by
 * {@link KeyMaterial}. Fail closed: with nothing configured the service does not start,
 * unless {@code AUTH_INSECURE_DEVELOPMENT_MODE=true}, in which case the bundled DEV/TEST
 * key {@code keys/auth_service_token_private_key.pem} (test classpath only) is used.
 *
 * <p>Rotation: the key id ({@code AUTH_SERVICE_TOKEN_KEY_ID}) travels in the token header;
 * tokens live at most 60 s, so a rotation deploys the new public key to Notification Service
 * first, then the new private key and key id here.
 */
@Configuration
public class ServiceTokenKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenKeyConfig.class);
    static final String DEV_RESOURCE = "keys/auth_service_token_private_key.pem";
    static final String SETTING = "AUTH_SERVICE_TOKEN_PRIVATE_KEY";

    public record ServiceTokenSigningKey(PrivateKey key) {

        @Override
        public String toString() {
            return "ServiceTokenSigningKey[RSA, redacted]";
        }
    }

    @Bean
    public ServiceTokenSigningKey serviceTokenSigningKey(
            @Value("${auth.service-token.private-key:}") String override,
            Environment environment) throws Exception {
        String pem;
        if (override != null && !override.isBlank()) {
            pem = KeyMaterial.resolvePem(override, SETTING);
        } else {
            BundledKeyPolicy.requireDevelopmentModeForBundledKey(environment, SETTING, DEV_RESOURCE);
            pem = readClasspath();
            log.warn("Signing Auth Service service tokens with the bundled DEV/TEST-ONLY key ({}) because {}=true. "
                    + "Set {} in any real environment.", DEV_RESOURCE, BundledKeyPolicy.DEVELOPMENT_MODE_ENV, SETTING);
        }
        PrivateKey key = KeyMaterial.parsePrivateKey(pem, SETTING);
        KeyMaterial.rejectExposedKey(KeyMaterial.publicKeyOf(key, SETTING), SETTING, environment);
        return new ServiceTokenSigningKey(key);
    }

    private String readClasspath() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(DEV_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(SETTING + " is not configured and the development key "
                        + DEV_RESOURCE + " is not on the classpath (it is never packaged into the jar). "
                        + "Point " + SETTING + " at services/auth-service/src/main/resources/" + DEV_RESOURCE
                        + " for local development.");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
