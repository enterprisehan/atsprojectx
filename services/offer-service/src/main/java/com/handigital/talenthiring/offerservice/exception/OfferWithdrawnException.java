package com.handigital.talenthiring.offerservice.exception;

/**
 * The offer behind a public link has been withdrawn by the company (410).
 */
public class OfferWithdrawnException extends RuntimeException {

    public OfferWithdrawnException(String message) {
        super(message);
    }
}
