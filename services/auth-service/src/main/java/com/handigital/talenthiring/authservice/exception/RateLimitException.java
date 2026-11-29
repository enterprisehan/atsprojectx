package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/** Too many requests from this caller in the current window. Mirrors Python's
 * {@code RateLimitError} (app/core/ratelimit.py). */
public class RateLimitException extends AppException {

    public RateLimitException() {
        super(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                "Too many requests. Please wait a moment and try again.");
    }
}
