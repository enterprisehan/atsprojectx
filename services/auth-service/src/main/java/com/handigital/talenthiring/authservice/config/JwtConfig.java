package com.handigital.talenthiring.authservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads the RS256 access/refresh-token keys from {@code AUTH_JWT_PRIVATE_KEY} /
 * {@code AUTH_JWT_PUBLIC_KEY} (inline PEM or a file path) and validates them at startup
 * ({@link KeyMaterial}): RSA of at least 2048 bits, the right PEM type, the public key
 * matching the private key, and never a key committed to this repository.
 *
 * <p><b>Fail closed.</b> With no key configured the service does not start, whatever its
 * profiles are called. The bundled DEV/TEST keypair ({@code keys/*.pem}, on the test
 * classpath only: pom.xml keeps it out of the jar) is used only with
 * {@code AUTH_INSECURE_DEVELOPMENT_MODE=true} ({@link BundledKeyPolicy}).
 *
 * <p>When only the private key is configured, the public key is derived from it, so a
 * half-configured deployment can never pair a real private key with the bundled public key.
 *
 * <p><b>Rotation.</b> {@code AUTH_JWT_PREVIOUS_PUBLIC_KEYS} (comma-separated inline PEMs or
 * file paths) keeps tokens signed by a retired key verifiable for the rotation window; see
 * {@link JwtKeyRing} and the rotation runbook in AUTH_SERVICE_STAGE_A1_SIGNING_KEY_REMEDIATION.md.
 */
@Configuration
public class JwtConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtConfig.class);

    static final String PRIVATE_SETTING = "AUTH_JWT_PRIVATE_KEY";
    static final String PUBLIC_SETTING = "AUTH_JWT_PUBLIC_KEY";
    static final String PREVIOUS_SETTING = "AUTH_JWT_PREVIOUS_PUBLIC_KEYS";
    static final String DEV_PRIVATE_RESOURCE = "keys/private_key.pem";
    static final String DEV_PUBLIC_RESOURCE = "keys/public_key.pem";

    private final String privateKeyOverride;
    private final String publicKeyOverride;
    private final String previousPublicKeys;
    private final Environment environment;

    public JwtConfig(String privateKeyOverride, String publicKeyOverride, Environment environment) {
        this(privateKeyOverride, publicKeyOverride, "", environment);
    }

    @Autowired
    public JwtConfig(
            @Value("${auth.jwt.private-key:}") String privateKeyOverride,
            @Value("${auth.jwt.public-key:}") String publicKeyOverride,
            @Value("${auth.jwt.previous-public-keys:}") String previousPublicKeys,
            Environment environment) {
        this.privateKeyOverride = privateKeyOverride;
        this.publicKeyOverride = publicKeyOverride;
        this.previousPublicKeys = previousPublicKeys;
        this.environment = environment;
    }

    @Bean
    public PrivateKey jwtPrivateKey() throws Exception {
        PrivateKey key = KeyMaterial.parsePrivateKey(
                resolvePem(privateKeyOverride, DEV_PRIVATE_RESOURCE, PRIVATE_SETTING), PRIVATE_SETTING);
        KeyMaterial.rejectExposedKey(KeyMaterial.publicKeyOf(key, PRIVATE_SETTING), PRIVATE_SETTING, environment);
        return key;
    }

    @Bean
    public PublicKey jwtPublicKey() throws Exception {
        if (isBlank(publicKeyOverride) && !isBlank(privateKeyOverride)) {
            return KeyMaterial.publicKeyOf(jwtPrivateKey(), PRIVATE_SETTING);
        }
        PublicKey key = KeyMaterial.parsePublicKey(
                resolvePem(publicKeyOverride, DEV_PUBLIC_RESOURCE, PUBLIC_SETTING), PUBLIC_SETTING);
        KeyMaterial.rejectExposedKey(key, PUBLIC_SETTING, environment);
        return key;
    }

    @Bean
    public JwtKeyRing jwtKeyRing(PrivateKey jwtPrivateKey, PublicKey jwtPublicKey) {
        KeyMaterial.requireMatchingPair(jwtPrivateKey, jwtPublicKey, PRIVATE_SETTING, PUBLIC_SETTING);
        List<PublicKey> previous = new ArrayList<>();
        if (!isBlank(previousPublicKeys)) {
            int index = 0;
            for (String entry : previousPublicKeys.split(",")) {
                index++;
                if (entry.isBlank()) {
                    continue;
                }
                String setting = PREVIOUS_SETTING + "[" + index + "]";
                PublicKey key = KeyMaterial.parsePublicKey(KeyMaterial.resolvePem(entry, setting), setting);
                KeyMaterial.rejectExposedKey(key, setting, environment);
                previous.add(key);
            }
        }
        JwtKeyRing ring = JwtKeyRing.of(jwtPrivateKey, jwtPublicKey, previous);
        log.info("Access-token keys loaded: signing kid={}, verification kids={}",
                ring.signingKeyId(), ring.verificationKeyIds());
        return ring;
    }

    /**
     * The configured value (inline PEM or file path), or the bundled development key, which
     * {@link BundledKeyPolicy} allows only in explicit development mode.
     */
    private String resolvePem(String override, String devResourcePath, String setting) throws Exception {
        if (!isBlank(override)) {
            return KeyMaterial.resolvePem(override, setting);
        }
        BundledKeyPolicy.requireDevelopmentModeForBundledKey(environment, setting, devResourcePath);
        log.warn("Using the bundled DEV/TEST-ONLY JWT key ({}) because {}=true. Set {} in any real environment.",
                devResourcePath, BundledKeyPolicy.DEVELOPMENT_MODE_ENV, setting);
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(devResourcePath)) {
            if (in == null) {
                throw new IllegalStateException(setting + " is not configured and the development key "
                        + devResourcePath + " is not on the classpath (it is never packaged into the jar). "
                        + "Point " + setting + " at services/auth-service/src/main/resources/" + devResourcePath
                        + " for local development.");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
