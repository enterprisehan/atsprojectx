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
 * Issues and verifies the candidate-facing offer-review tokens.
 *
 * Same design as application-service's PublicTokenService: HS256 with a
 * dedicated secret ({@code OFFER_PUBLIC_TOKEN_SECRET}) that is neither
 * auth-service's RS256 keypair nor shared with any other token, plus a
 * {@code type} claim — so a staff JWT can never pass as a public token, or
 * the other way round.
 *
 * The token carries only identifiers (offer ID as subject, tenant, JTI) —
 * never salary, names or job data. It proves nothing on its own: the JTI must
 * still be the offer's stored {@code public_token_jti} in that tenant, so
 * issuing a new link revokes the old one. Raw tokens and the secret are never
 * logged.
 */
@Service
public class PublicOfferTokenService {

    static final String TOKEN_TYPE = "offer_review";
    static final String TENANT_CLAIM = "tenantId";

    /** HS256 needs a 256-bit key; jjwt refuses anything shorter. */
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final Duration expiry;

    public PublicOfferTokenService(
            @Value("${offer.public-token.secret}") String secret,
            @Value("${offer.public-token.expiry}") Duration expiry) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            // Never echo the configured value.
            throw new IllegalStateException(
                    "offer.public-token.secret (OFFER_PUBLIC_TOKEN_SECRET) must be at least "
                            + MIN_SECRET_BYTES + " bytes");
        }
        if (expiry == null || expiry.isNegative() || expiry.isZero()) {
            throw new IllegalStateException(
                    "offer.public-token.expiry (OFFER_PUBLIC_TOKEN_EXPIRY) must be a positive duration");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expiry = expiry;
    }

    /** A freshly signed token; only {@code jti} is ever persisted. */
    public record IssuedToken(String token, String jti, Instant expiresAt) {
    }

    /** What a genuine, unexpired token says. Still to be matched against the stored JTI. */
    public record VerifiedToken(UUID offerId, String tenantId, String jti) {
    }

    public IssuedToken issue(UUID offerId, String tenantId) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(expiry);
        String jti = UUID.randomUUID().toString();
        String token = Jwts.builder()
                .id(jti)
                .subject(offerId.toString())
                .claim("type", TOKEN_TYPE)
                .claim(TENANT_CLAIM, tenantId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        return new IssuedToken(token, jti, expiresAt);
    }

    public VerifiedToken verify(String token) {
        if (token == null || token.isBlank()) {
            throw new PublicTokenMissingException("This offer link is missing its access token.");
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token.trim())
                    .getPayload();

            String jti = claims.getId();
            String tenantId = claims.get(TENANT_CLAIM, String.class);
            if (!TOKEN_TYPE.equals(claims.get("type", String.class))
                    || jti == null || jti.isBlank()
                    || tenantId == null || tenantId.isBlank()
                    || claims.getSubject() == null) {
                throw invalid();
            }
            return new VerifiedToken(UUID.fromString(claims.getSubject()), tenantId, jti);
        } catch (ExpiredJwtException exception) {
            throw new PublicTokenExpiredException("This offer link has expired. Please ask us for a new one.");
        } catch (JwtException | IllegalArgumentException exception) {
            // Signature, format, algorithm, claim type — deliberately indistinguishable to the caller.
            throw invalid();
        }
    }

    private static InvalidPublicTokenException invalid() {
        return new InvalidPublicTokenException("This offer link is invalid or has been replaced.");
    }
}
