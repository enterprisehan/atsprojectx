package com.handigital.talenthiring.offerservice.exception;

/**
 * The candidate already accepted or declined this offer (409).
 */
public class OfferAlreadyRespondedException extends RuntimeException {

    public OfferAlreadyRespondedException(String message) {
        super(message);
    }
}
