package com.handigital.talenthiring.offerservice.exception;

/**
 * Base type for every failure talking to application-, candidate- or
 * job-service. The message is for logs only — GlobalExceptionHandler answers
 * API callers with fixed text, never URLs, hosts or downstream bodies.
 */
public abstract class ExternalServiceException extends RuntimeException {

    private final String serviceName;

    protected ExternalServiceException(String serviceName, String message, Throwable cause) {
        super(message, cause);
        this.serviceName = serviceName;
    }

    public String getServiceName() {
        return serviceName;
    }
}
