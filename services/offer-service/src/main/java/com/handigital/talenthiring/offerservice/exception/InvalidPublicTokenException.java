package com.handigital.talenthiring.offerservice.exception;

/**
 * The public offer token is malformed, wrongly signed, of the wrong type, or no
 * longer the offer's current link. One generic answer for all of them, so a
 * caller learns nothing about which check failed or whether an offer exists (400).
 */
public class InvalidPublicTokenException extends RuntimeException {

    public InvalidPublicTokenException(String message) {
        super(message);
    }
}
