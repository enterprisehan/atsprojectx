package com.handigital.talenthiring.offerservice.exception;

/**
 * A rate card was requested directly for an application that cannot take one:
 * its job is not FREELANCER (those hires take an offer), it is not at an
 * offer-stage status, or it does not belong to the stated candidate (422).
 */
public class RateCardApplicationNotEligibleException extends RuntimeException {

    public RateCardApplicationNotEligibleException(String message) {
        super(message);
    }
}
