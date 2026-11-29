package com.handigital.talenthiring.interviewservice.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Where an interview's panel outcome stands, for the staff who may act on it.
 *
 * {@code state} is PENDING, DELIVERED, ALREADY_SATISFIED or FAILED for an interview
 * with an event; otherwise NOT_APPLICABLE (its round reports no application status),
 * OPEN (no event yet) or LEGACY_SYNCHRONIZED (its panel moved the application before
 * the outbox existed). {@code appliedByThisEvent} is true for DELIVERED, false for
 * ALREADY_SATISFIED (the application got there another way) and null otherwise.
 * {@code inFlight} separates a PENDING event being delivered now from one waiting to
 * retry. {@code lastError} is fixed diagnostic text.
 */
public record PanelOutcomeResponse(
        UUID interviewId,
        String state,
        Boolean appliedByThisEvent,
        UUID eventId,
        Integer attempts,
        boolean inFlight,
        OffsetDateTime nextAttemptAt,
        OffsetDateTime deliveredAt,
        OffsetDateTime satisfiedAt,
        String lastError
) {

    public static PanelOutcomeResponse withoutEvent(UUID interviewId, String state) {
        return new PanelOutcomeResponse(interviewId, state, null, null, null, false, null, null, null, null);
    }
}
