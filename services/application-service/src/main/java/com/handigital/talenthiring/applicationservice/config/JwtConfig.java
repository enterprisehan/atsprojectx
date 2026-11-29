package com.handigital.talenthiring.applicationservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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

@Configuration
public class JwtConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtConfig.class);

    private final String publicKeyOverride;
    private final Environment environment;

    /** Outside Spring (unit tests): never a production profile. */
    public JwtConfig(String publicKeyOverride) {
        this(publicKeyOverride, null);
    }

    @Autowired
    public JwtConfig(@Value("${auth.jwt.public-key:}") String publicKeyOverride, Environment environment) {
        this.publicKeyOverride = publicKeyOverride;
        this.environment = environment;
    }

    @Bean
    public PublicKey jwtPublicKey() throws Exception {

        String pem = resolvePem(
                publicKeyOverride,
                "keys/public_key.pem"
        );

        String key = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");

        byte[] decoded = Base64.getDecoder().decode(key);

        X509EncodedKeySpec keySpec =
                new X509EncodedKeySpec(decoded);

        return KeyFactory
                .getInstance("RSA")
                .generatePublic(keySpec);
    }

    private String resolvePem(
            String override,
            String devResourcePath) throws Exception {

        if (override != null && !override.isBlank()) {

            if (override.contains("-----BEGIN")) {
                return override;
            }

            Path path = Path.of(override);

            if (Files.exists(path)) {
                return Files.readString(
                        path,
                        StandardCharsets.UTF_8
                );
            }

            throw new IllegalStateException(
                    "Configured JWT public key path does not exist: "
                            + override
            );
        }

        // The bundled key is the public half of a key in the Git history.

        BundledKeyPolicy.rejectBundledInProduction(environment, "AUTH_JWT_PUBLIC_KEY", devResourcePath);

        log.warn("Verifying access tokens with the bundled DEV/TEST-ONLY public key ({}). "

                + "Set AUTH_JWT_PUBLIC_KEY in any real environment.", devResourcePath);

        return readClasspathResource(devResourcePath);
    }

    private String readClasspathResource(
            String path) throws Exception {

        try (InputStream inputStream =
                     getClass()
                             .getClassLoader()
                             .getResourceAsStream(path)) {

            if (inputStream == null) {
                throw new IllegalStateException(
                        "JWT public key not found: " + path
                );
            }

            return new String(
                    inputStream.readAllBytes(),
                    StandardCharsets.UTF_8
            );
        }
    }
}