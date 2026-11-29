package com.handigital.talenthiring.offerservice.exception;

/**
 * The rate-card terms or query parameters are invalid on their own (400).
 */
public class InvalidRateCardRequestException extends RuntimeException {

    public InvalidRateCardRequestException(String message) {
        super(message);
    }
}
