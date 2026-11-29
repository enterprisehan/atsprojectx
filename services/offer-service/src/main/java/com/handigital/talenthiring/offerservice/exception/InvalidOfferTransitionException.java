package com.handigital.talenthiring.offerservice.exception;

/** The offer's current status does not allow the requested transition (409). */
public class InvalidOfferTransitionException extends RuntimeException {

    public InvalidOfferTransitionException(String message) {
        super(message);
    }
}
