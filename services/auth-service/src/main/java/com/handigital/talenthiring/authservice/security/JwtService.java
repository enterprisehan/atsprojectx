package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.config.JwtKeyRing;
import com.handigital.talenthiring.authservice.exception.AuthException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.SignatureException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.Key;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;

/**
 * Access / refresh / email-verification JWT issuance and validation.
 *
 * Access tokens contain:
 * - sub
 * - type
 * - iat
 * - exp
 * - username
 * - userType
 * - tenantId
 * - permissions
 * - candidateId (CANDIDATE accounts bound to a candidate only)
 *
 * Permissions are calculated by AuthService and embedded into
 * the access token.
 *
 * Downstream services can validate the JWT locally using the
 * public key and authorize using the permissions claim without
 * making a synchronous call to Auth Service for every request.
 *
 * Key rotation: every token carries a {@code kid} header naming the signing key
 * ({@link JwtKeyRing#keyId}); validation picks the verification key by {@code kid},
 * so tokens signed by a key listed in AUTH_JWT_PREVIOUS_PUBLIC_KEYS stay valid during
 * a rotation window. Tokens without a {@code kid} (issued before key ids existed) are
 * tried against the current key, then the previous keys. The signature algorithm is
 * unchanged (chosen from the key size), so downstream verifiers are unaffected.
 */
@Service
public class JwtService {

        public static final String CANDIDATE_ID_CLAIM = "candidateId";
        private static final String CANDIDATE_USER_TYPE = "CANDIDATE";

        private final PrivateKey privateKey;
        private final JwtKeyRing keyRing;

        private final long accessTokenExpirationSeconds;
        private final long refreshTokenExpirationSeconds;
        private final long verificationTokenExpirationSeconds;

        /** A single key pair, no previous keys (tests and direct construction). */
        public JwtService(
                        PrivateKey privateKey,
                        PublicKey publicKey,
                        long accessTokenExpirationMinutes,
                        long refreshTokenExpirationDays,
                        long verificationTokenExpirationMinutes) {
                this(JwtKeyRing.of(privateKey, publicKey, List.of()), accessTokenExpirationMinutes,
                                refreshTokenExpirationDays, verificationTokenExpirationMinutes);
        }

        @Autowired
        public JwtService(
                        JwtKeyRing keyRing,
                        @Value("${auth.jwt.access-token-expiration-minutes:60}") long accessTokenExpirationMinutes,
                        @Value("${auth.refresh-token.expiration-days:7}") long refreshTokenExpirationDays,
                        @Value("${auth.jwt.verification-token-expiration-minutes:1440}") long verificationTokenExpirationMinutes) {

                this.keyRing = keyRing;
                this.privateKey = keyRing.signingKey();

                this.accessTokenExpirationSeconds = accessTokenExpirationMinutes * 60L;

                this.refreshTokenExpirationSeconds = refreshTokenExpirationDays * 24L * 60L * 60L;

                this.verificationTokenExpirationSeconds = verificationTokenExpirationMinutes * 60L;
        }

        /**
         * Generates an access token with permissions.
         *
         * This is the primary production method.
         */
        public String generateAccessToken(
                        Integer userId,
                        String username,
                        String userType,
                        String tenantId,
                        Set<String> permissions) {

                return generateAccessToken(userId, username, userType, tenantId, permissions, null);
        }

        /**
         * Access token for any account. {@code candidateId} (the account's
         * users.candidate_id) becomes the {@value #CANDIDATE_ID_CLAIM} claim
         * only for a CANDIDATE account that is bound to a candidate; staff
         * tokens never carry it.
         */
        public String generateAccessToken(
                        Integer userId,
                        String username,
                        String userType,
                        String tenantId,
                        Set<String> permissions,
                        Integer candidateId,
                        String email) {

                io.jsonwebtoken.JwtBuilder builder = build(
                                String.valueOf(userId),
                                accessTokenExpirationSeconds,
                                "access")
                                .claim("username", username)
                                .claim("userType", userType)
                                .claim("tenantId", tenantId)
                                .claim(
                                                "permissions",
                                                permissions == null
                                                                ? Set.of()
                                                                : permissions);

                if (email != null && !email.isBlank()) {
                        builder.claim("email", email.trim().toLowerCase(java.util.Locale.ROOT));
                }

                if (candidateId != null && CANDIDATE_USER_TYPE.equals(userType)) {
                        builder.claim(CANDIDATE_ID_CLAIM, candidateId);
                }

                return builder.signWith(privateKey).compact();
        }

        public String generateAccessToken(
                        Integer userId,
                        String username,
                        String userType,
                        String tenantId,
                        Set<String> permissions,
                        Integer candidateId) {

                return generateAccessToken(userId, username, userType, tenantId, permissions, candidateId, null);
        }

        /**
         * Backward-compatible access-token generator.
         *
         * Existing tests and legacy callers can continue using
         * the previous 4-argument method.
         *
         * Production login and refresh flows should use the
         * 5-argument method so permissions are embedded.
         */
        public String generateAccessToken(
                        Integer userId,
                        String username,
                        String userType,
                        String tenantId) {

                return generateAccessToken(
                                userId,
                                username,
                                userType,
                                tenantId,
                                Set.of());
        }

        /**
         * Generates a refresh token.
         *
         * Refresh tokens intentionally contain only the minimum
         * identity information required for refresh-token handling.
         */
        public String generateRefreshToken(
                        Integer userId,
                        String tenantId) {

                return build(
                                String.valueOf(userId),
                                refreshTokenExpirationSeconds,
                                "refresh")
                                .claim("tenantId", tenantId)
                                .signWith(privateKey)
                                .compact();
        }

        /**
         * Generates an email-verification token.
         *
         * The token type is intentionally "email_verify" so it
         * cannot be replayed as an access or refresh token.
         */
        public String generateVerificationToken(
                        Integer userId) {

                return build(
                                String.valueOf(userId),
                                verificationTokenExpirationSeconds,
                                "email_verify")
                                .signWith(privateKey)
                                .compact();
        }

        /**
         * Creates the common JWT builder.
         */
        private io.jsonwebtoken.JwtBuilder build(
                        String subject,
                        long expiresInSeconds,
                        String type) {

                Instant now = Instant.now();

                return Jwts.builder()
                                .header().keyId(keyRing.signingKeyId()).and()
                                .subject(subject)
                                .claim("type", type)
                                .issuedAt(Date.from(now))
                                .expiration(
                                                Date.from(
                                                                now.plusSeconds(expiresInSeconds)));
        }

        /**
         * Validates a token's signature and expiry only.
         *
         * No token-type validation is performed here.
         */
        public Claims validateToken(
                        String token) {

                try {

                        return parse(token);

                } catch (ExpiredJwtException exception) {

                        throw new AuthException(
                                        "Token has expired.",
                                        "TOKEN_EXPIRED");

                } catch (JwtException | IllegalArgumentException exception) {

                        throw new AuthException(
                                        "Invalid authentication token.",
                                        "TOKEN_INVALID");
                }
        }

        /**
         * Validates:
         * - JWT signature
         * - JWT expiry
         * - expected token type
         *
         * Example:
         *
         * validateToken(token, "access")
         * validateToken(token, "refresh")
         * validateToken(token, "email_verify")
         */
        public Claims validateToken(
                        String token,
                        String expectedType) {

                Claims claims = validateToken(token);

                String actualType = claims.get(
                                "type",
                                String.class);

                if (!expectedType.equals(actualType)) {

                        throw new AuthException(
                                        "Invalid token type.",
                                        "TOKEN_TYPE_MISMATCH");
                }

                return claims;
        }

        /**
         * Verifies with the key named by the token's {@code kid}; an unknown {@code kid} is
         * invalid. Without a {@code kid} the current key is tried, then each previous key.
         */
        private Claims parse(String token) {
                boolean[] hadKeyId = {false};
                try {
                        return Jwts.parser()
                                        .keyLocator(header -> {
                                                String keyId = header instanceof JwsHeader jws ? jws.getKeyId() : null;
                                                if (keyId == null) {
                                                        return keyRing.currentPublicKey();
                                                }
                                                hadKeyId[0] = true;
                                                return keyRing.verificationKey(keyId)
                                                                .<Key>map(key -> key)
                                                                .orElseThrow(() -> new UnsupportedJwtException("Unknown signing key id."));
                                        })
                                        .build()
                                        .parseSignedClaims(token)
                                        .getPayload();
                } catch (SignatureException signatureException) {
                        if (hadKeyId[0]) {
                                throw signatureException;
                        }
                        for (PublicKey previous : keyRing.previousPublicKeys()) {
                                try {
                                        return Jwts.parser().verifyWith(previous).build()
                                                        .parseSignedClaims(token).getPayload();
                                } catch (SignatureException ignored) {
                                        // try the next previous key
                                }
                        }
                        throw signatureException;
                }
        }
}