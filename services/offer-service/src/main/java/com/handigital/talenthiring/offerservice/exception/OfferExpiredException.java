package com.handigital.talenthiring.offerservice.exception;

/**
 * The offer's own expiresAt has passed, so it can no longer be accepted or
 * declined, or get a new link (409). There is no EXPIRED status — expiry is
 * read from expires_at.
 */
public class OfferExpiredException extends RuntimeException {

    public OfferExpiredException(String message) {
        super(message);
    }
}
