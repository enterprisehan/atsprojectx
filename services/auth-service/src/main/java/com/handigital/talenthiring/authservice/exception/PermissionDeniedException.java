package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/**
 * The caller is authenticated but lacks the permission/role required. Maps to
 * 403 — never 401, per ticket §13: an authenticated user who simply lacks
 * permission must not be told they are unauthenticated. Mirrors Python's
 * {@code PermissionDeniedError}.
 */
public class PermissionDeniedException extends AppException {

    public PermissionDeniedException(String message) {
        super(HttpStatus.FORBIDDEN, "PERMISSION_DENIED", message);
    }

    public PermissionDeniedException() {
        this("You do not have permission to perform this action.");
    }
}
