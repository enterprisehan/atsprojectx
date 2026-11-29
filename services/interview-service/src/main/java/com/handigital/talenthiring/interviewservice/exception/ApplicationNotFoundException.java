package com.handigital.talenthiring.interviewservice.exception;

/**
 * The applicationId in a create request does not exist in the caller's tenant
 * (400 — a bad reference in the request body, same status application-service
 * uses for its InvalidApplicationReferenceException).
 */
public class ApplicationNotFoundException extends RuntimeException {

    public ApplicationNotFoundException(String message) {
        super(message);
    }
}
