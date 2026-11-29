package com.handigital.talenthiring.offerservice.exception;

/**
 * The requested move is not an edge of the rate-card lifecycle (409).
 */
public class InvalidRateCardTransitionException extends RuntimeException {

    public InvalidRateCardTransitionException(String message) {
        super(message);
    }
}
