package com.handigital.talenthiring.interviewservice.exception;

/**
 * No interview with this id is visible to the caller in their tenant (404).
 */
public class InterviewNotFoundException extends RuntimeException {

    public InterviewNotFoundException(String message) {
        super(message);
    }
}
