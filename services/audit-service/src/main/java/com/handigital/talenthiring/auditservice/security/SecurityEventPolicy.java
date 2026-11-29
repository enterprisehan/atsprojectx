package com.handigital.talenthiring.auditservice.security;

import java.util.Collections;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Centralized classification and security filtering policy for audit events.
 * Identifies actions and modules belonging strictly to authentication, credentials,
 * sessions, and security forensic auditing, ensuring they are excluded from ordinary
 * business audit views.
 */
public final class SecurityEventPolicy {

    private SecurityEventPolicy() {
    }

    /**
     * Set of exact action strings classified as security events.
     */
    public static final Set<String> SECURITY_ACTIONS = Set.of(
            "USER_LOGIN",
            "LOGIN_FAILED",
            "LOGOUT",
            "REFRESH_TOKEN_ROTATED",
            "REFRESH_TOKEN_EXPIRED",
            "ACCOUNT_ACTIVATED",
            "ACCOUNT_DEACTIVATED",
            "PASSWORD_CHANGED",
            "PASSWORD_RESET_REQUESTED",
            "PASSWORD_RESET_COMPLETED",
            "OTP_GENERATED",
            "OTP_VERIFIED",
            "OTP_FAILED",
            "TOKEN_REVOCATION",
            "TOKEN_REVOKED",
            "SESSION_EXPIRED",
            "AUTHENTICATION_FAILED",
            "ACCESS_DENIED",
            "AUTHORIZATION_FAILED"
    );

    /**
     * Pattern matching any action name associated with security or authentication operations.
     */
    private static final Pattern SECURITY_ACTION_PATTERN =
            Pattern.compile(".*(LOGIN|LOGOUT|PASSWORD|OTP|REFRESH_TOKEN|TOKEN_|TOKEN$|AUTH_|AUTHENTICATION|SESSION_).*", Pattern.CASE_INSENSITIVE);

    /**
     * Check if an action string is classified as a security event.
     *
     * @param action the action name
     * @return true if classified as a security event, false otherwise
     */
    public static boolean isSecurityAction(String action) {
        if (action == null || action.isBlank()) {
            return false;
        }
        String upper = action.trim().toUpperCase();
        if (SECURITY_ACTIONS.contains(upper)) {
            return true;
        }
        return SECURITY_ACTION_PATTERN.matcher(upper).matches();
    }
}

