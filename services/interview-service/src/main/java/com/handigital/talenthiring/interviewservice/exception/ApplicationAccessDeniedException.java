package com.handigital.talenthiring.interviewservice.exception;

/**
 * application-service refused the caller's own JWT for the referenced
 * application (403 there, 403 here).
 */
public class ApplicationAccessDeniedException extends RuntimeException {

    public ApplicationAccessDeniedException(String message) {
        super(message);
    }
}
