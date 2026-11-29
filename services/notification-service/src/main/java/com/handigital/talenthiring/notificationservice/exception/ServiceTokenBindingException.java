package com.handigital.talenthiring.notificationservice.exception;

/** The service token is valid but bound to a different event or producer (403). */
public class ServiceTokenBindingException extends RuntimeException {

    public ServiceTokenBindingException(String message) {
        super(message);
    }
}
