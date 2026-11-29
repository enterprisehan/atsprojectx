package com.handigital.talenthiring.offerservice.exception;

/**
 * The card is no longer in DRAFT or REVISION_REQUESTED, so its terms are fixed (409).
 */
public class RateCardNotEditableException extends RuntimeException {

    public RateCardNotEditableException(String message) {
        super(message);
    }
}
