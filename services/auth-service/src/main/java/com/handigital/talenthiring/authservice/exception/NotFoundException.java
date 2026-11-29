package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/** Requested resource does not exist. Mirrors Python's {@code NotFoundError}. */
public class NotFoundException extends AppException {

    public NotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, "NOT_FOUND", message);
    }
}
