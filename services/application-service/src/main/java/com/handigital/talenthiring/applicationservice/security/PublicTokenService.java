package com.handigital.talenthiring.applicationservice.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import com.handigital.talenthiring.applicationservice.exception.InvalidPublicTokenException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and validates the candidate-facing public tokens used by the
 * logistics endpoint.
 *
 * Deliberately signed with a dedicated HS256 secret that is NOT auth-service's
 * RS256 keypair and NOT shared with any other token type in this service —
 * per the migration audit's Problem #14, the Python reference signs its
 * public candidate tokens (offer/logistics/jd_confirm) with the very same
 * secret as staff access/refresh tokens, distinguished only by a {@code type}
 * claim; if that one check is ever skipped or refactored incorrectly, a valid
 * staff JWT would double as a valid public token. Using an entirely separate
 * key makes that class of bug structurally impossible here, matching the
 * pattern the audit recommends (and the one Python's own rate-card token
 * already independently uses).
 *
 * application-service both issues AND verifies these tokens (unlike staff
 * JWTs, which it only ever verifies) — no other service needs this key.
 */
@Service
public class PublicTokenService {

    private static final String TYPE_LOGISTICS = "logistics";

    /** Matches the Python reference's 14-day window for these candidate links. */
    private static final long EXPIRY_MINUTES = 20_160;

    private final SecretKey key;

    public PublicTokenService(
            @Value("${application.public-token.secret}") String secret) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String issueLogisticsToken(UUID applicationId) {
        return issue(applicationId, TYPE_LOGISTICS);
    }

    public UUID validateLogisticsToken(String token) {
        return validate(token, TYPE_LOGISTICS);
    }

    private String issue(UUID applicationId, String type) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(applicationId.toString())
                .claim("type", type)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(EXPIRY_MINUTES * 60)))
                .signWith(key)
                .compact();
    }

    private UUID validate(String token, String expectedType) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            if (!expectedType.equals(claims.get("type", String.class))) {
                throw new InvalidPublicTokenException("This link is not valid for this action.");
            }

            return UUID.fromString(claims.getSubject());
        } catch (ExpiredJwtException exception) {
            throw new InvalidPublicTokenException("This link has expired.");
        } catch (JwtException | IllegalArgumentException exception) {
            throw new InvalidPublicTokenException("This link is invalid or has expired.");
        }
    }
}
