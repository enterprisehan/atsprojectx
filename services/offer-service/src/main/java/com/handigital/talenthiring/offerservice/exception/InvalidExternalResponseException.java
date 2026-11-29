package com.handigital.talenthiring.offerservice.exception;

/**
 * The downstream service answered 2xx but the body was unreadable, not the
 * expected envelope, or missing a field Offer Service relies on.
 */
public class InvalidExternalResponseException extends ExternalServiceException {

    public InvalidExternalResponseException(String serviceName, String message, Throwable cause) {
        super(serviceName, message, cause);
    }
}
