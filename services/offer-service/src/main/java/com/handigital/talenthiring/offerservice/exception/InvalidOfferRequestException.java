package com.handigital.talenthiring.offerservice.exception;

/** A request value Bean Validation cannot express, e.g. an unknown employmentType or status filter (400). */
public class InvalidOfferRequestException extends RuntimeException {

    public InvalidOfferRequestException(String message) {
        super(message);
    }
}
