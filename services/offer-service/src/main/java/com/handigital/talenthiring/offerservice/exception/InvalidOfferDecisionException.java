package com.handigital.talenthiring.offerservice.exception;

/**
 * The public response's decision is missing or not ACCEPT / DECLINE (400).
 */
public class InvalidOfferDecisionException extends RuntimeException {

    public InvalidOfferDecisionException(String message) {
        super(message);
    }
}
