package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.entity.RefreshToken;
import com.handigital.talenthiring.authservice.exception.AuthException;
import com.handigital.talenthiring.authservice.repository.RefreshTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

/**
 * Refresh-token persistence, rotation and revocation. Structurally equivalent
 * to Python's {@code UserSession} + JWT {@code sid} claim (one row instead of
 * two concepts) — see plan §2. Never persists a raw token, only its SHA-256 hash.
 */
@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository refreshTokenRepository;
    private final SecurityEventLogger securityEventLogger;
    private final RefreshTokenRevoker refreshTokenRevoker;
    private final long refreshTokenExpirationDays;
    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            SecurityEventLogger securityEventLogger,
            RefreshTokenRevoker refreshTokenRevoker,
            @Value("${auth.refresh-token.expiration-days:7}")
            long refreshTokenExpirationDays) {

        this.refreshTokenRepository = refreshTokenRepository;
        this.securityEventLogger = securityEventLogger;
        this.refreshTokenRevoker = refreshTokenRevoker;
        this.refreshTokenExpirationDays = refreshTokenExpirationDays;
    }

    @Transactional
    public GeneratedRefreshToken createRefreshToken(Integer userId) {
        return createRefreshToken(userId, null, null);
    }

    @Transactional
    public GeneratedRefreshToken createRefreshToken(Integer userId, String ipAddress, String userAgent) {

        String rawToken = generateRawToken();
        String tokenHash = hashToken(rawToken);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUserId(userId);
        refreshToken.setTokenHash(tokenHash);
        refreshToken.setCreatedAt(now);
        refreshToken.setExpiresAt(now.plusDays(refreshTokenExpirationDays));
        refreshToken.setIpAddress(ipAddress);
        refreshToken.setUserAgent(userAgent);

        RefreshToken savedToken = refreshTokenRepository.save(refreshToken);
        return new GeneratedRefreshToken(rawToken, savedToken);
    }

    /**
     * Exchange a valid refresh token for a fresh one, revoking the old one.
     *
     * Reuse detection (ticket §7): if the presented token hashes to a row that
     * is ALREADY revoked, that is either a replayed/stolen token or a client
     * racing an old cookie — either way, every active session for that user is
     * revoked immediately, matching Python's {@code refresh_tokens} branch in
     * {@code auth_service.py} exactly ("Token reuse detected. All active
     * sessions have been terminated for security.").
     */
    @Transactional
    public GeneratedRefreshToken rotateRefreshToken(String rawToken) {
        return rotateRefreshToken(rawToken, null, null);
    }

    @Transactional
    public GeneratedRefreshToken rotateRefreshToken(String rawToken, String ipAddress, String userAgent) {

        String tokenHash = hashToken(rawToken);

        RefreshToken existingToken = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new AuthException("Invalid refresh token", "REFRESH_TOKEN_INVALID"));

        if (existingToken.getRevokedAt() != null) {
            // Goes through RefreshTokenRevoker (a distinct bean) specifically so
            // this commits in its own transaction, independent of the throw
            // below — see RefreshTokenRevoker's javadoc for why self-invoking
            // this.revokeAllForUser(...) here would silently no-op the cascade.
            refreshTokenRevoker.revokeAllForUser(existingToken.getUserId());
            securityEventLogger.refreshTokenReuseDetected(existingToken.getUserId(), null);
            throw new AuthException(
                    "Token reuse detected. All active sessions have been terminated for security.",
                    "REFRESH_TOKEN_REUSE_DETECTED");
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (!existingToken.getExpiresAt().isAfter(now)) {
            throw new AuthException("Refresh token has expired", "REFRESH_TOKEN_EXPIRED");
        }

        Integer userId = existingToken.getUserId();
        GeneratedRefreshToken newToken = createRefreshToken(userId, ipAddress, userAgent);

        existingToken.setRevokedAt(now);
        existingToken.setReplacedByTokenId(newToken.entity().getId());
        refreshTokenRepository.save(existingToken);

        securityEventLogger.refreshTokenRotated(userId, null);
        return newToken;
    }

    /** Revoke the one session this refresh token belongs to (logout). Silently
     * no-ops for an unknown/already-revoked token — logout must never fail
     * loudly just because the cookie was already stale. */
    @Transactional
    public void revokeByRawToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        refreshTokenRepository.findByTokenHash(hashToken(rawToken)).ifPresent(token -> {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(OffsetDateTime.now(ZoneOffset.UTC));
                refreshTokenRepository.save(token);
            }
        });
    }

    /** Revoke every active session for a user — used on password change/reset
     * and on reuse detection. Mirrors Python's {@code revoke_all_user_sessions}. */
    @Transactional
    public void revokeAllForUser(Integer userId) {
        List<RefreshToken> active = refreshTokenRepository.findByUserIdAndRevokedAtIsNull(userId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        for (RefreshToken token : active) {
            token.setRevokedAt(now);
        }
        refreshTokenRepository.saveAll(active);
    }

    public String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is not available", exception);
        }
    }

    private String generateRawToken() {
        byte[] randomBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    public record GeneratedRefreshToken(String rawToken, RefreshToken entity) {
    }
}
