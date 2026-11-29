package com.handigital.talenthiring.offerservice.exception;

/**
 * The public offer token was genuine but its lifetime has passed (400).
 */
public class PublicTokenExpiredException extends RuntimeException {

    public PublicTokenExpiredException(String message) {
        super(message);
    }
}
