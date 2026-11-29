package com.handigital.talenthiring.offerservice.exception;

/**
 * The named offer cannot carry a rate card: not visible to the caller, a
 * different candidate's, or not ACCEPTED (422). One message shape for all, so
 * another tenant's offer is indistinguishable from a missing one.
 */
public class RateCardOfferNotEligibleException extends RuntimeException {

    public RateCardOfferNotEligibleException(String message) {
        super(message);
    }
}
