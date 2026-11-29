package com.handigital.talenthiring.offerservice.exception;

/**
 * The public offer request carried no token (400).
 */
public class PublicTokenMissingException extends RuntimeException {

    public PublicTokenMissingException(String message) {
        super(message);
    }
}
