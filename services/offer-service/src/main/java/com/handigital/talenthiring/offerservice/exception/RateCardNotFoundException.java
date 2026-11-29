package com.handigital.talenthiring.offerservice.exception;

/**
 * No rate card with this ID is visible to the caller: it does not exist, belongs
 * to another tenant, or (for a non-tenant-wide caller) is outside their own
 * offers and cards. All three answer the same 404 so existence is never leaked.
 */
public class RateCardNotFoundException extends RuntimeException {

    public RateCardNotFoundException(String message) {
        super(message);
    }
}
