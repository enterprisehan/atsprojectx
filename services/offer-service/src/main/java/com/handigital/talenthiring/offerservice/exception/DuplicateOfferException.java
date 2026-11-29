package com.handigital.talenthiring.offerservice.exception;

/** The application already has a PENDING offer in this tenant (409). */
public class DuplicateOfferException extends RuntimeException {

    public DuplicateOfferException(String message) {
        super(message);
    }

    public DuplicateOfferException(String message, Throwable cause) {
        super(message, cause);
    }
}
