package com.handigital.talenthiring.authservice.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class SecurityEventLoggerTest {

    private SecurityEventLogger securityEventLogger;

    @BeforeEach
    void setUp() {
        securityEventLogger = new SecurityEventLogger();
    }

    @Test
    void loginSucceeded_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.loginSucceeded(42, "alice", "tenant-alpha", "1.2.3.4")
        );
    }

    @Test
    void loginFailed_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.loginFailed("bob", "INVALID_CREDENTIALS", "5.6.7.8")
        );
    }

    @Test
    void logout_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.logout(42, "tenant-alpha")
        );
    }

    @Test
    void passwordChanged_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.passwordChanged(42, "tenant-alpha")
        );
    }

    @Test
    void passwordReset_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.passwordReset(42, "tenant-alpha")
        );
    }

    @Test
    void otpVerified_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.otpVerified(42, "tenant-alpha")
        );
    }

    @Test
    void refreshTokenRotated_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.refreshTokenRotated(42, "tenant-alpha")
        );
    }

    @Test
    void refreshTokenReuseDetected_logsEventWithoutException() {
        assertDoesNotThrow(() ->
                securityEventLogger.refreshTokenReuseDetected(42, "tenant-alpha")
        );
    }
}
