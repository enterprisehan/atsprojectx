package com.handigital.talenthiring.applicationservice.exception;

/**
 * A candidate-facing public token (logistics or JD-confirmation link) is
 * missing, malformed, expired, or of the wrong type. Deliberately vague to
 * the caller — never distinguishes "expired" from "forged" in the response,
 * so a probing attacker learns nothing about why a guessed token failed.
 */
public class InvalidPublicTokenException extends RuntimeException {

    public InvalidPublicTokenException(String message) {
        super(message);
    }
}
