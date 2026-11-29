package com.handigital.talenthiring.interviewservice.exception;

/**
 * The requested start/end do not form a valid time range (400).
 */
public class InvalidScheduleException extends RuntimeException {

    public InvalidScheduleException(String message) {
        super(message);
    }
}
