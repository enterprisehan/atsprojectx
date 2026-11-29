package com.handigital.talenthiring.offerservice.exception;

/**
 * The downstream service authenticated the caller's JWT but refused the
 * lookup (downstream 403) — the caller lacks the permission it requires.
 */
public class ExternalServiceAccessDeniedException extends ExternalServiceException {

    public ExternalServiceAccessDeniedException(String serviceName, String message, Throwable cause) {
        super(serviceName, message, cause);
    }
}
