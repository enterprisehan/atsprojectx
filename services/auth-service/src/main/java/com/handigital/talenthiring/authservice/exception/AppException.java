package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/**
 * Base type for expected, handled application errors.
 * Mirrors the Python reference's {@code AppError} hierarchy (app/core/exceptions.py):
 * each subclass owns a fixed HTTP status and a stable error code so
 * {@link GlobalExceptionHandler} never needs a type-by-type switch.
 */
public abstract class AppException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    protected AppException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
