package com.handigital.talenthiring.offerservice.exception;

/**
 * The downstream service could not be reached, timed out, or failed (5xx or
 * another unexpected status). Distinct from "not found" — this is "we could
 * not find out".
 */
public class ExternalServiceUnavailableException extends ExternalServiceException {

    public ExternalServiceUnavailableException(String serviceName, String message, Throwable cause) {
        super(serviceName, message, cause);
    }
}
