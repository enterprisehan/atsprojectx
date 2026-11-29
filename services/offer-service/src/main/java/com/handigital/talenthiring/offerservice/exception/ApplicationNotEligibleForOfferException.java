package com.handigital.talenthiring.offerservice.exception;

/**
 * The application exists but is not at a pipeline stage that can receive an
 * offer (409 — the request is fine, the application's current state is not).
 */
public class ApplicationNotEligibleForOfferException extends RuntimeException {

    public ApplicationNotEligibleForOfferException(String message) {
        super(message);
    }
}
