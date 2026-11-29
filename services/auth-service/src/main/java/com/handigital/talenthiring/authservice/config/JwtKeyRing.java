package com.handigital.talenthiring.authservice.config;

import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The access/refresh/verification-token keys: one signing key plus every public key
 * that may still verify a token (the current one first, then
 * {@code AUTH_JWT_PREVIOUS_PUBLIC_KEYS} during a rotation window).
 *
 * <p>Each key is identified by a {@code kid} derived from its public-key fingerprint
 * ({@code rsa-} + the first 16 hex characters of the SHA-256 of the SubjectPublicKeyInfo),
 * so signer and verifiers agree on it without any extra configuration.
 */
public final class JwtKeyRing {

    private final PrivateKey signingKey;
    private final String signingKeyId;
    private final PublicKey currentPublicKey;
    private final Map<String, PublicKey> verificationKeys;

    private JwtKeyRing(PrivateKey signingKey, PublicKey currentPublicKey, List<PublicKey> previousPublicKeys) {
        this.signingKey = signingKey;
        this.currentPublicKey = currentPublicKey;
        this.signingKeyId = keyId(currentPublicKey);
        Map<String, PublicKey> keys = new LinkedHashMap<>();
        keys.put(signingKeyId, currentPublicKey);
        for (PublicKey previous : previousPublicKeys) {
            keys.putIfAbsent(keyId(previous), previous);
        }
        this.verificationKeys = Collections.unmodifiableMap(keys);
    }

    /** No key-pair check: callers ({@link JwtConfig}) validate before building a ring. */
    public static JwtKeyRing of(PrivateKey signingKey, PublicKey currentPublicKey, List<PublicKey> previousPublicKeys) {
        return new JwtKeyRing(signingKey, currentPublicKey, previousPublicKeys == null ? List.of() : previousPublicKeys);
    }

    public static String keyId(PublicKey publicKey) {
        return "rsa-" + KeyMaterial.fingerprint(publicKey).substring(0, 16);
    }

    public PrivateKey signingKey() {
        return signingKey;
    }

    public String signingKeyId() {
        return signingKeyId;
    }

    public PublicKey currentPublicKey() {
        return currentPublicKey;
    }

    public Optional<PublicKey> verificationKey(String keyId) {
        return Optional.ofNullable(verificationKeys.get(keyId));
    }

    /** Keys other than the current one, oldest configuration order preserved. */
    public List<PublicKey> previousPublicKeys() {
        List<PublicKey> previous = new ArrayList<>(verificationKeys.values());
        previous.remove(0);
        return previous;
    }

    public List<String> verificationKeyIds() {
        return List.copyOf(verificationKeys.keySet());
    }

    @Override
    public String toString() {
        return "JwtKeyRing[signing=" + signingKeyId + ", verification=" + verificationKeys.keySet() + "]";
    }
}
