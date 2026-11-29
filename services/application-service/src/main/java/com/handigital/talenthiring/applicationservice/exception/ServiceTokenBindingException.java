package com.handigital.talenthiring.applicationservice.exception;

/** The service token is valid but bound to a different application or event (403). */
public class ServiceTokenBindingException extends RuntimeException {

    public ServiceTokenBindingException(String message) {
        super(message);
    }
}
