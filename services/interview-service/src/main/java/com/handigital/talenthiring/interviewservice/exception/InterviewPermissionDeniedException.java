package com.handigital.talenthiring.interviewservice.exception;

/**
 * The caller can see the interview but is not allowed to change it (403).
 */
public class InterviewPermissionDeniedException extends RuntimeException {

    public InterviewPermissionDeniedException(String message) {
        super(message);
    }
}
