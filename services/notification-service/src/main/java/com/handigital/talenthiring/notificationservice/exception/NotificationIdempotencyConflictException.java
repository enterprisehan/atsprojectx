package com.handigital.talenthiring.notificationservice.exception;

/**
 * A notification with the same idempotency identity already exists but with
 * different content (409). The existing row is never modified.
 */
public class NotificationIdempotencyConflictException extends RuntimeException {

    public NotificationIdempotencyConflictException() {
        super("A notification for this event, type and recipient was already accepted with different content.");
    }
}
