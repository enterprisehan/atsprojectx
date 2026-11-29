package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/**
 * Generic malformed/invalid request that isn't a bean-validation failure — e.g.
 * "New password cannot be the same as the old password", "All fields are
 * required". Mirrors Python's base {@code AppError} (its default status is 400).
 */
public class BadRequestException extends AppException {

    public BadRequestException(String message) {
        super(HttpStatus.BAD_REQUEST, "BAD_REQUEST", message);
    }
}
