package com.handigital.talenthiring.notificationservice.exception;

import java.util.List;

/** The request is well-formed JSON but breaks an intake rule (400 VALIDATION_FAILED). */
public class InvalidNotificationRequestException extends RuntimeException {

    private final List<String> details;

    public InvalidNotificationRequestException(List<String> details) {
        super("Validation failed");
        this.details = List.copyOf(details);
    }

    public List<String> getDetails() {
        return details;
    }
}
