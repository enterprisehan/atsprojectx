package com.handigital.talenthiring.jobservice.exception;

/** A business option (or its category) does not exist in the caller's tenant (404). */
public class JobOptionNotFoundException extends RuntimeException {

    public JobOptionNotFoundException(String message) {
        super(message);
    }
}
