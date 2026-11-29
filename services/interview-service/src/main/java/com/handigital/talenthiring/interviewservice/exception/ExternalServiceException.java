package com.handigital.talenthiring.interviewservice.exception;

/**
 * application-service could not be reached, or returned an unexpected error,
 * while resolving an applicationId. Distinct from "not found" — this is "we
 * could not find out" (503).
 */
public class ExternalServiceException extends RuntimeException {

    public ExternalServiceException(String message) {
        super(message);
    }

    public ExternalServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
