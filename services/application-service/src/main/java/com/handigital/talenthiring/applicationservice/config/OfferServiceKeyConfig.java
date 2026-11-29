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
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Offer Service's public key, used to verify the service tokens Offer Service
 * presents on /internal/**. Same resolution rules as JwtConfig: inline PEM or
 * file path from {@code offer-service.jwt.public-key}, else the bundled
 * {@code classpath:keys/offer_service_public_key.pem} (DEV/TEST only, with a
 * warning; refused under a production profile, see {@link BundledKeyPolicy}).
 *
 * If neither exists the key is absent and the internal boundary is CLOSED —
 * every service token is rejected. It is wrapped in its own type, not a bare
 * PublicKey bean, so it can never be injected where auth-service's staff key
 * is expected (or the other way round).
 */
@Configuration
public class OfferServiceKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(OfferServiceKeyConfig.class);
    static final String DEV_RESOURCE = "keys/offer_service_public_key.pem";

    public record OfferServiceVerificationKey(PublicKey key) {
    }

    @Bean
    public OfferServiceVerificationKey offerServiceVerificationKey(
            @Value("${offer-service.jwt.public-key:}") String override,
            Environment environment) throws Exception {
        String pem = resolvePem(override, environment);
        if (pem == null) {
            log.warn("No Offer Service public key configured (offer-service.jwt.public-key); "
                    + "/internal/** will reject every service token.");
            return new OfferServiceVerificationKey(null);
        }
        String body = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        PublicKey key = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
        return new OfferServiceVerificationKey(key);
    }

    private String resolvePem(String override, Environment environment) throws Exception {
        if (override != null && !override.isBlank()) {
            if (override.contains("-----BEGIN")) {
                return override;
            }
            Path path = Path.of(override);
            if (Files.exists(path)) {
                return Files.readString(path, StandardCharsets.UTF_8);
            }
            throw new IllegalStateException("Configured Offer Service public key path does not exist: " + override);
        }
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(DEV_RESOURCE)) {
            if (in == null) {
                return null;
            }
            // Its private half is in the Git history: trusting it in production
            // would let anyone mint Offer Service tokens.
            BundledKeyPolicy.rejectBundledInProduction(environment, "OFFER_SERVICE_JWT_PUBLIC_KEY", DEV_RESOURCE);
            log.warn("Verifying Offer Service tokens with the bundled DEV/TEST-ONLY public key ({}). "
                    + "Set OFFER_SERVICE_JWT_PUBLIC_KEY in any real environment.", DEV_RESOURCE);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
