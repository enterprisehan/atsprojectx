package com.handigital.talenthiring.offerservice.client;

import java.util.UUID;

/**
 * A detached copy of an offer_notification_outbox row claimed for delivery,
 * so the HTTP call runs with no database transaction or row lock held.
 * {@code id} is the event ID; {@code payload} is the stored Notification
 * intake body, sent unchanged on every attempt. toString() is redacted.
 */
public record ClaimedNotificationEvent(
        UUID id,
        String tenantId,
        UUID offerId,
        String notificationType,
        String linkRef,
        String payload,
        int attempts
) {

    @Override
    public String toString() {
        return "ClaimedNotificationEvent[id=" + id + ", offerId=" + offerId + ", type=" + notificationType
                + ", attempts=" + attempts + ", tenant, linkRef and payload redacted]";
    }
}
