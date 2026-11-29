package com.handigital.talenthiring.interviewservice.client;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A detached copy of an outbox row claimed for delivery, so the HTTP call runs
 * with no database transaction or row lock held. {@code id} is the event ID;
 * {@code payload} is the stored event body, sent unchanged. {@code claimedAt} is
 * this worker's fencing token: see InterviewOutboxStore.record.
 */
public record ClaimedOutboxEvent(
        UUID id,
        String tenantId,
        UUID interviewId,
        UUID applicationId,
        String eventType,
        String payload,
        int attempts,
        OffsetDateTime claimedAt
) {
}
