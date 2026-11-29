package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commits OTP attempt-tracking writes in their own, immediately-committed
 * transaction, for the same reason as {@link com.handigital.talenthiring.authservice.security.RefreshTokenRevoker}:
 * {@code AuthService.resetPassword} records a failed attempt (or clears the OTP
 * on expiry/lockout) and then throws — and it is itself {@code @Transactional}.
 * Without this separate bean, Spring's default rollback-on-exception would
 * silently undo the attempt count the instant the method throws, so the
 * "max 3 attempts" lockout (ticket §5) would never actually engage: every
 * "wrong OTP" request would correctly return 400, but {@code otp_attempts}
 * would reset to whatever it was before the request on every call.
 *
 * Found and fixed during the Python→Java port: Python has the identical bug
 * (its FastAPI {@code get_db} dependency rolls back the whole session on any
 * exception — see {@code app/database/session.py}), so the 3-attempt lockout
 * is silently a no-op in the reference implementation too. This is a
 * deliberate, documented divergence: the ticket asks for OTP "retry/attempt
 * limits" to work, not for this specific defect to be reproduced.
 */
@Service
public class OtpAttemptTracker {

    private final UserRepository userRepository;

    public OtpAttemptTracker(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailedAttempt(Integer userId, int newAttemptCount) {
        userRepository.findById(userId).ifPresent(user -> {
            user.setOtpAttempts(newAttemptCount);
            userRepository.save(user);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clearOtp(Integer userId) {
        userRepository.findById(userId).ifPresent(this::clear);
    }

    private void clear(User user) {
        user.setOtp(null);
        user.setOtpCreatedAt(null);
        user.setOtpAttempts(0);
        userRepository.save(user);
    }
}
