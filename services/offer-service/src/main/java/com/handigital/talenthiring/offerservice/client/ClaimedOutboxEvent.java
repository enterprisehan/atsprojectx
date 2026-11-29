package com.handigital.talenthiring.offerservice.client;

import java.util.UUID;

/**
 * A detached copy of an outbox row claimed for delivery, so the HTTP call
 * runs with no database transaction or row lock held. {@code id} is the
 * event ID; {@code payload} is the stored event body, sent unchanged.
 */
public record ClaimedOutboxEvent(
        UUID id,
        String tenantId,
        UUID offerId,
        UUID applicationId,
        String eventType,
        String payload,
        int attempts
) {
}
