package com.handigital.talenthiring.authservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Makes a candidate activation token reproducible by Auth — and only Auth —
 * so its link can be built at email-delivery time without the token ever
 * being stored or leaving this service ahead of time.
 *
 *   seed      = 32 random bytes (stored, base64url)
 *   raw token = base64url(HMAC-SHA256(secret, "candidate-activation:v1:" + seed))
 *
 * The raw token keeps its previous shape (43 base64url characters) and is
 * still only ever persisted as its SHA-256 hash. The seed alone is worthless:
 * the secret lives only in Auth's environment
 * (AUTH_CANDIDATE_ACTIVATION_LINK_SECRET), so a database copy can neither
 * produce nor verify a token. Rotating the secret makes every outstanding,
 * unsent link unresolvable (fail closed), never a different token.
 *
 * Also issues the opaque link references ("cact-" + 32 hex digits) that
 * Notification Service stores instead of any link.
 */
@Component
public class ActivationTokenDeriver {

    static final int MIN_SECRET_BYTES = 32;
    private static final int SEED_BYTES = 32;
    private static final String CONTEXT = "candidate-activation:v1:";
    private static final String HMAC = "HmacSHA256";

    /** Exactly the generated shape; also enforced by a CHECK constraint (V8). */
    public static final Pattern LINK_REF = Pattern.compile("cact-[0-9a-f]{32}");

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public ActivationTokenDeriver(@Value("${auth.candidate.activation-link-secret}") String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("auth.candidate.activation-link-secret (AUTH_CANDIDATE_ACTIVATION_LINK_SECRET) "
                    + "must be at least " + MIN_SECRET_BYTES + " bytes");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC);
    }

    public String newSeed() {
        byte[] bytes = new byte[SEED_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String newLinkRef() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return "cact-" + HexFormat.of().formatHex(bytes);
    }

    /** The raw activation token for this seed. Never log or persist the result. */
    public String rawToken(String seed) {
        if (seed == null || seed.isBlank()) {
            throw new IllegalArgumentException("seed is required");
        }
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            byte[] digest = mac.doFinal((CONTEXT + seed).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is not available", exception);
        }
    }

    @Override
    public String toString() {
        return "ActivationTokenDeriver[secret redacted]";
    }
}
