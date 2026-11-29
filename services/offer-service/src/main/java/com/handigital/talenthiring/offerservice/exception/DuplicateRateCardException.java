package com.handigital.talenthiring.offerservice.exception;

/**
 * The offer already has a live card (DRAFT, SENT, REVISION_REQUESTED or
 * ACCEPTED), or the candidate already has a card under negotiation (DRAFT, SENT
 * or REVISION_REQUESTED) under any offer (409).
 */
public class DuplicateRateCardException extends RuntimeException {

    public DuplicateRateCardException(String message) {
        super(message);
    }

    public DuplicateRateCardException(String message, Throwable cause) {
        super(message, cause);
    }
}
