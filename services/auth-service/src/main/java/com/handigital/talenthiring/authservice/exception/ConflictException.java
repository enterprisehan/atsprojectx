package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/** Resource already exists / duplicate. Mirrors Python's {@code ConflictError}. */
public class ConflictException extends AppException {

    public ConflictException(String message) {
        super(HttpStatus.CONFLICT, "CONFLICT", message);
    }

    /** A conflict with a specific, machine-readable error code. */
    public ConflictException(String errorCode, String message) {
        super(HttpStatus.CONFLICT, errorCode, message);
    }
}
