package com.handigital.talenthiring.offerservice.client;

/**
 * What one delivery attempt of a notification event achieved.
 * {@code safeError} is fixed diagnostic text built by the client — HTTP
 * status, a well-formed error code, an exception type — never a token,
 * header, request or response body.
 */
public record NotificationDeliveryResult(Kind kind, String safeError) {

    public enum Kind {
        /** Notification Service accepted the event (202) or already had it (200). Never send again. */
        DELIVERED,
        /** Worth trying again later: unreachable, timeout, 5xx, or an auth failure (401/403). */
        RETRY,
        /** Will never succeed as is (400, 409, 404, 415, a corrupt event); needs a person. */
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
