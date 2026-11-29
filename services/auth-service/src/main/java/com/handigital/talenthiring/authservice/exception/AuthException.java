package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/**
 * Authentication failed: bad credentials, expired/invalid/revoked token, inactive
 * or unverified account. Maps to 401 — the caller is not (successfully)
 * authenticated, as distinct from {@link PermissionDeniedException} (403), which
 * means they are authenticated but lack the right. Mirrors Python's {@code AuthError}.
 */
public class AuthException extends AppException {

    public AuthException(String message) {
        super(HttpStatus.UNAUTHORIZED, "AUTH_ERROR", message);
    }

    public AuthException(String message, String errorCode) {
        super(HttpStatus.UNAUTHORIZED, errorCode, message);
    }
}
