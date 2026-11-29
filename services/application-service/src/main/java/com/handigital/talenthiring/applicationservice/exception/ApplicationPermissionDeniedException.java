package com.handigital.talenthiring.applicationservice.exception;

public class ApplicationPermissionDeniedException
        extends RuntimeException {

    public ApplicationPermissionDeniedException(String message) {
        super(message);
    }
}