package com.handigital.talenthiring.interviewservice.exception;

/**
 * A request that passes bean validation but breaks an interview rule, e.g. an
 * unknown mode or a location on an ONLINE interview (400).
 */
public class InvalidInterviewRequestException extends RuntimeException {

    public InvalidInterviewRequestException(String message) {
        super(message);
    }
}
