package com.handigital.talenthiring.authservice.client;

/**
 * What one hand-off of an outbox event to Notification Service achieved.
 * {@code safeError} is fixed diagnostic text built by the client — HTTP status,
 * a well-formed error code, an exception type — never a token, header or body.
 */
public record NotificationDeliveryResult(Kind kind, String safeError) {

    public enum Kind {
        /** Notification Service accepted the event (202) or already had it (200). Never send again. */
        DELIVERED,
        /** Worth trying again later: unreachable, timeout, 5xx, or an auth failure (401/403). */
        RETRY,
        /** Will never succeed as is (400, 404, 409, 415, a corrupt event); needs a person. */
        PERMANENT
    }

    public static NotificationDeliveryResult delivered() {
        return new NotificationDeliveryResult(Kind.DELIVERED, null);
    }

    public static NotificationDeliveryResult retry(String safeError) {
        return new NotificationDeliveryResult(Kind.RETRY, safeError);
    }

    public static NotificationDeliveryResult permanent(String safeError) {
        return new NotificationDeliveryResult(Kind.PERMANENT, safeError);
    }
}
