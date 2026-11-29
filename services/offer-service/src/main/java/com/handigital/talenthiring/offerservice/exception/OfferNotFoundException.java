package com.handigital.talenthiring.offerservice.exception;

/**
 * No offer with this ID is visible to the caller — it does not exist, belongs
 * to another tenant, or (for a non-tenant-wide caller) was raised by someone
 * else. All three answer the same 404 so existence is never leaked.
 */
public class OfferNotFoundException extends RuntimeException {

    public OfferNotFoundException(String message) {
        super(message);
    }
}
