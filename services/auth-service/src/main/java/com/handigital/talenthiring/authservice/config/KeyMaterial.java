package com.handigital.talenthiring.authservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

/**
 * Loads and validates every RSA key Auth Service uses (access-token signing and
 * verification, its service-token signing key, the inbound service-token public keys).
 *
 * <p>Rules, all enforced at startup so a bad key never reaches a request:
 * <ul>
 *   <li>Value is inline PEM or a path to a readable, non-empty PEM file.</li>
 *   <li>Private keys are unencrypted PKCS#8 ({@code BEGIN PRIVATE KEY}); public keys are
 *       X.509 SubjectPublicKeyInfo ({@code BEGIN PUBLIC KEY}). A key of the wrong kind,
 *       PKCS#1, encrypted or non-RSA material is refused with a message saying so.</li>
 *   <li>RSA modulus of at least {@value #MIN_RSA_BITS} bits.</li>
 *   <li>A key on {@link #EXPOSED_KEYS} (committed to this repository, so publicly known) is
 *       refused unless development mode is enabled ({@link BundledKeyPolicy}).</li>
 * </ul>
 * Errors name the setting, never the configured value or any key material.
 *
 * <p>Fingerprint = lowercase hex SHA-256 of the DER SubjectPublicKeyInfo, the same value as
 * {@code openssl pkey -pubin -in key.pem -outform DER | sha256sum} (or {@code -pubout} from
 * the private key).
 */
public final class KeyMaterial {

    private static final Logger log = LoggerFactory.getLogger(KeyMaterial.class);

    public static final int MIN_RSA_BITS = 2048;

    /**
     * Keys whose private half is in this repository's Git history. Values are public-key
     * fingerprints only (safe to publish). See AUTH_SERVICE_STAGE_A1_SIGNING_KEY_REMEDIATION.md.
     */
    static final Map<String, String> EXPOSED_KEYS = Map.of(
            "94d29b9d001e99508465b4322cee3b83d1aa7b0379fe557656cc1153977a5e3e",
            "committed user access/refresh JWT development key",
            "580812aefb0a3020d7a0f1db01cd105196c7ff0f2ebfd83ede47de13fe6c3368",
            "committed Auth Service service-token development key",
            "49d92b89ce684c34832326d8f7533d709c47ca35402b9519f8ebbeb5c0859bc3",
            "committed Application Service service-token development key",
            "62afc24b75fb6fb0518aaf68a33b2ba96a7b01afb668eb980996e18816700e25",
            "committed Offer Service service-token development key",
            "503a437e952b3aeb3b755f5ff9846529cf3026f8f625d6b65bfa52ffd1a1ef83",
            "committed Notification Service service-token development key");

    private static final String PKCS8_HEADER = "-----BEGIN PRIVATE KEY-----";
    private static final String PKCS8_FOOTER = "-----END PRIVATE KEY-----";
    private static final String SPKI_HEADER = "-----BEGIN PUBLIC KEY-----";
    private static final String SPKI_FOOTER = "-----END PUBLIC KEY-----";

    private KeyMaterial() {
    }

    /** Inline PEM as-is, otherwise the contents of the file the value points at. */
    public static String resolvePem(String configured, String setting) {
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException(setting + " is not configured.");
        }
        String value = configured.trim();
        if (value.contains("-----BEGIN")) {
            return value;
        }
        Path path;
        try {
            path = Path.of(value);
        } catch (InvalidPathException e) {
            throw new IllegalStateException(setting + " is neither inline PEM nor a valid file path.");
        }
        if (!Files.isRegularFile(path)) {
            // The value is not echoed: a pasted key body without PEM armour would land here.
            throw new IllegalStateException(setting + " is neither inline PEM nor an existing file.");
        }
        try {
            String pem = Files.readString(path, StandardCharsets.UTF_8);
            if (pem.isBlank()) {
                throw new IllegalStateException(setting + " points at an empty file.");
            }
            return pem;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(setting + " points at a file that cannot be read.");
        }
    }

    public static PrivateKey parsePrivateKey(String pem, String setting) {
        if (pem.contains("BEGIN ENCRYPTED PRIVATE KEY")) {
            throw new IllegalStateException(setting + " is an encrypted private key; supply it unencrypted "
                    + "from the secret store (unencrypted PKCS#8, BEGIN PRIVATE KEY).");
        }
        if (pem.contains("BEGIN RSA PRIVATE KEY")) {
            throw new IllegalStateException(setting + " is a PKCS#1 key (BEGIN RSA PRIVATE KEY); convert it with "
                    + "'openssl pkcs8 -topk8 -nocrypt' to PKCS#8 (BEGIN PRIVATE KEY).");
        }
        if (pem.contains(SPKI_HEADER)) {
            throw new IllegalStateException(setting + " contains a public key where a private key is required.");
        }
        byte[] der = decode(pem, PKCS8_HEADER, PKCS8_FOOTER, setting, "an RSA private key (BEGIN PRIVATE KEY)");
        PrivateKey key;
        try {
            key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IllegalStateException(setting + " is not a valid RSA private key.");
        }
        requireStrength(key, setting);
        return key;
    }

    public static PublicKey parsePublicKey(String pem, String setting) {
        if (pem.contains("PRIVATE KEY-----")) {
            // Never accept, and never keep, private material in a public-key setting.
            throw new IllegalStateException(setting + " contains a private key where a public key is required.");
        }
        byte[] der = decode(pem, SPKI_HEADER, SPKI_FOOTER, setting, "an RSA public key (BEGIN PUBLIC KEY)");
        PublicKey key;
        try {
            key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IllegalStateException(setting + " is not a valid RSA public key.");
        }
        requireStrength(key, setting);
        return key;
    }

    /** The public half of an RSA private key (CRT form, which every PKCS#8 RSA key has). */
    public static PublicKey publicKeyOf(PrivateKey privateKey, String setting) {
        if (!(privateKey instanceof RSAPrivateCrtKey crt)) {
            throw new IllegalStateException(setting + " must be an RSA private key in CRT form.");
        }
        try {
            return KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(setting + " is not a valid RSA private key.");
        }
    }

    /** Fails unless {@code publicKey} verifies what {@code privateKey} signs. */
    public static void requireMatchingPair(PrivateKey privateKey, PublicKey publicKey,
                                           String privateSetting, String publicSetting) {
        byte[] probe = "auth-service key pair check".getBytes(StandardCharsets.UTF_8);
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(probe);
            byte[] signature = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update(probe);
            if (verifier.verify(signature)) {
                return;
            }
        } catch (GeneralSecurityException e) {
            // falls through to the mismatch error
        }
        throw new IllegalStateException(publicSetting + " is not the public half of " + privateSetting
                + ": tokens signed by this service would be rejected. Configure both from the same key pair.");
    }

    /** Lowercase hex SHA-256 of the DER SubjectPublicKeyInfo. */
    public static String fingerprint(PublicKey publicKey) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(publicKey.getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Refuses a key that was committed to this repository unless development mode is
     * enabled, whether it arrived as the bundled fallback or was configured explicitly.
     */
    public static void rejectExposedKey(PublicKey publicKey, String setting, Environment environment) {
        String description = EXPOSED_KEYS.get(fingerprint(publicKey));
        if (description == null) {
            return;
        }
        if (!BundledKeyPolicy.developmentModeEnabled(environment)) {
            throw new IllegalStateException(setting + " is the " + description + ", whose private key is in "
                    + "the Git history and therefore publicly known. Configure a key generated for this "
                    + "environment (it is only accepted with " + BundledKeyPolicy.DEVELOPMENT_MODE_ENV + "=true).");
        }
        log.warn("{} is the {} (publicly known). Accepted only because {}=true.",
                setting, description, BundledKeyPolicy.DEVELOPMENT_MODE_ENV);
    }

    private static byte[] decode(String pem, String header, String footer, String setting, String expected) {
        int start = pem.indexOf(header);
        int end = pem.indexOf(footer);
        if (start < 0 || end < start) {
            throw new IllegalStateException(setting + " is not " + expected + ".");
        }
        String body = pem.substring(start + header.length(), end).replaceAll("\\s+", "");
        try {
            byte[] der = Base64.getDecoder().decode(body);
            if (der.length == 0) {
                throw new IllegalStateException(setting + " is not " + expected + ".");
            }
            return der;
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(setting + " is not " + expected + " (invalid base64).");
        }
    }

    private static void requireStrength(java.security.Key key, String setting) {
        if (!(key instanceof RSAKey rsa) || rsa.getModulus().bitLength() < MIN_RSA_BITS) {
            throw new IllegalStateException(setting + " must be an RSA key of at least " + MIN_RSA_BITS + " bits.");
        }
    }
}
