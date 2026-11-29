package com.handigital.talenthiring.offerservice.exception;

/** The downstream service rejected the caller's forwarded JWT (downstream 401). */
public class ExternalServiceAuthenticationException extends ExternalServiceException {

    public ExternalServiceAuthenticationException(String serviceName, String message, Throwable cause) {
        super(serviceName, message, cause);
    }
}
