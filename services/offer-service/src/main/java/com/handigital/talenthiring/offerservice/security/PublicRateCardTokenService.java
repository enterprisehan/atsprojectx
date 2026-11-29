package com.handigital.talenthiring.offerservice.security;

import com.handigital.talenthiring.offerservice.exception.InvalidPublicTokenException;
import com.handigital.talenthiring.offerservice.exception.PublicTokenExpiredException;
import com.handigital.talenthiring.offerservice.exception.PublicTokenMissingException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and verifies candidate-facing rate-card review tokens.
 *
 * Dedicated HS256 secret ({@code offer.rate-card-public-token.secret}) with
 * fallback to {@code offer.public-token.secret}. Carries a dedicated {@code type}
 * claim ({@code rate_card_review}) so staff JWTs and salaried offer tokens
 * cannot pass as rate card review tokens.
 */
@Service
public class PublicRateCardTokenService {

    public static final String TOKEN_TYPE = "rate_card_review";
    public static final String TENANT_CLAIM = "tenantId";
    public static final String VERSION_CLAIM = "version";

    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final Duration expiry;

    public PublicRateCardTokenService(
            @Value("${offer.rate-card-public-token.secret:${offer.public-token.secret}}") String secret,
            @Value("${offer.rate-card-public-token.expiry:${offer.public-token.expiry:14d}}") Duration expiry) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "offer.rate-card-public-token.secret must be at least " + MIN_SECRET_BYTES + " bytes");
        }
        if (expiry == null || expiry.isNegative() || expiry.isZero()) {
            throw new IllegalStateException(
                    "offer.rate-card-public-token.expiry must be a positive duration");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expiry = expiry;
    }

    public record IssuedToken(String token, String jti, Instant expiresAt) {
    }

    public record VerifiedToken(UUID rateCardId, String tenantId, int version, String jti) {
    }

    public IssuedToken issue(UUID rateCardId, String tenantId, int version) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(expiry);
        String jti = UUID.randomUUID().toString();
        String token = Jwts.builder()
                .id(jti)
                .subject(rateCardId.toString())
                .claim("type", TOKEN_TYPE)
                .claim(TENANT_CLAIM, tenantId)
                .claim(VERSION_CLAIM, version)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        return new IssuedToken(token, jti, expiresAt);
    }

    public VerifiedToken verify(String token) {
        if (token == null || token.isBlank()) {
            throw new PublicTokenMissingException("This rate card link is missing its access token.");
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token.trim())
                    .getPayload();

            String jti = claims.getId();
            String tenantId = claims.get(TENANT_CLAIM, String.class);
            Integer version = claims.get(VERSION_CLAIM, Integer.class);
            if (!TOKEN_TYPE.equals(claims.get("type", String.class))
                    || jti == null || jti.isBlank()
                    || tenantId == null || tenantId.isBlank()
                    || version == null || version < 1
                    || claims.getSubject() == null) {
                throw invalid();
            }
            return new VerifiedToken(UUID.fromString(claims.getSubject()), tenantId, version, jti);
        } catch (ExpiredJwtException exception) {
            throw new PublicTokenExpiredException("This rate card link has expired. Please request a new one.");
        } catch (JwtException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static InvalidPublicTokenException invalid() {
        return new InvalidPublicTokenException("This rate card link is invalid or has been replaced.");
    }
}

