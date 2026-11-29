package com.handigital.talenthiring.offerservice.exception;

/**
 * A public link can only be issued for a PENDING offer (409).
 */
public class OfferNotPendingException extends RuntimeException {

    public OfferNotPendingException(String message) {
        super(message);
    }
}
