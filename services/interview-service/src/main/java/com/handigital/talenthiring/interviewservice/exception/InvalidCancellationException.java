package com.handigital.talenthiring.interviewservice.exception;

/**
 * The interview cannot be cancelled in its current state, e.g. it is already
 * cancelled (409).
 */
public class InvalidCancellationException extends RuntimeException {

    public InvalidCancellationException(String message) {
        super(message);
    }
}
