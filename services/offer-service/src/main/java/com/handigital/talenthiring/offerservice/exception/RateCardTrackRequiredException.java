package com.handigital.talenthiring.offerservice.exception;

/**
 * A salaried offer was requested for a FREELANCER requisition while
 * offer.offers.freelancer-requires-rate-card is on: freelancers are engaged
 * through a Rate Card instead (P0 decision D3) (409).
 */
public class RateCardTrackRequiredException extends RuntimeException {

    public RateCardTrackRequiredException(String message) {
        super(message);
    }
}
