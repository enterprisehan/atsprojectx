package com.handigital.talenthiring.authservice.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Structured security-event log lines (LOGIN/LOGOUT/PASSWORD_CHANGED/etc.).
 *
 * Emits dedicated security events to the "security.events" logger.
 * Security events are intentionally separate from the centralized business Audit Service.
 */
@Component
public class SecurityEventLogger {

    private static final Logger log = LoggerFactory.getLogger("security.events");

    public SecurityEventLogger() {
    }

    public void loginSucceeded(Integer userId, String username, String tenantId, String ipAddress) {
        log.info("event=USER_LOGIN userId={} username={} tenantId={} ip={}", userId, username, tenantId, ipAddress);
    }

    public void loginFailed(String username, String reason, String ipAddress) {
        log.warn("event=LOGIN_FAILED username={} reason={} ip={}", username, reason, ipAddress);
    }

    public void logout(Integer userId, String tenantId) {
        log.info("event=USER_LOGOUT userId={} tenantId={}", userId, tenantId);
    }

    public void passwordChanged(Integer userId, String tenantId) {
        log.info("event=PASSWORD_CHANGED userId={} tenantId={}", userId, tenantId);
    }

    public void passwordReset(Integer userId, String tenantId) {
        log.info("event=PASSWORD_RESET userId={} tenantId={}", userId, tenantId);
    }

    public void otpVerified(Integer userId, String tenantId) {
        log.info("event=OTP_VERIFIED userId={} tenantId={}", userId, tenantId);
    }

    public void refreshTokenRotated(Integer userId, String tenantId) {
        log.debug("event=REFRESH_TOKEN_ROTATED userId={} tenantId={}", userId, tenantId);
    }

    public void refreshTokenReuseDetected(Integer userId, String tenantId) {
        log.warn("event=REFRESH_TOKEN_REUSE_DETECTED userId={} tenantId={} allSessionsRevoked=true", userId, tenantId);
    }
}
