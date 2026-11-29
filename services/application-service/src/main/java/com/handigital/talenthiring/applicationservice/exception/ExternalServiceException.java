package com.handigital.talenthiring.applicationservice.exception;

/**
 * candidate-service or job-service could not be reached, or returned an
 * unexpected error, while validating a candidateId/jobId reference. Distinct
 * from "not found" (404, the referenced id genuinely doesn't exist) — this is
 * "we could not find out" (the dependency itself is unavailable/erroring).
 */
public class ExternalServiceException extends RuntimeException {

    public ExternalServiceException(String message) {
        super(message);
    }

    public ExternalServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
