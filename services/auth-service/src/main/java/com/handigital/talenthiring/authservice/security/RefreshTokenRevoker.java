package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.entity.RefreshToken;
import com.handigital.talenthiring.authservice.repository.RefreshTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Commits session revocation in its own, immediately-committed transaction.
 *
 * {@link RefreshTokenService#rotateRefreshToken} detects token reuse, revokes
 * every active session for the user, then throws — and {@code rotateRefreshToken}
 * is itself {@code @Transactional}. If the revocation ran inside that same
 * transaction, Spring's default rollback-on-unchecked-exception would silently
 * undo it the instant the method throws, defeating the whole point of reuse
 * detection (ticket §7: "reuse of a revoked refresh token must be handled
 * securely"). This is a distinct bean specifically so the call goes through a
 * separate Spring AOP proxy — a method calling another method on {@code this}
 * does NOT get a new transaction, {@code @Transactional(REQUIRES_NEW)} only
 * takes effect on a call through the proxy of a DIFFERENT bean.
 *
 * Found and fixed during the Python→Java port: Python has the identical bug
 * (its FastAPI {@code get_db} dependency also rolls back the whole session on
 * any exception — see {@code app/database/session.py}), so the reuse-detection
 * cascade is silently a no-op in the reference implementation too. This is a
 * deliberate, documented divergence: the ticket asks for reuse to be "handled
 * securely," not for this specific defect to be reproduced.
 */
@Service
public class RefreshTokenRevoker {

    private final RefreshTokenRepository refreshTokenRepository;

    public RefreshTokenRevoker(RefreshTokenRepository refreshTokenRepository) {
        this.refreshTokenRepository = refreshTokenRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeAllForUser(Integer userId) {
        List<RefreshToken> active = refreshTokenRepository.findByUserIdAndRevokedAtIsNull(userId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        for (RefreshToken token : active) {
            token.setRevokedAt(now);
        }
        refreshTokenRepository.saveAll(active);
    }
}
