package com.handigital.talenthiring.interviewservice.client;

import java.util.UUID;

/**
 * What one delivery attempt of a panel outcome achieved.
 * {@code safeError} is fixed diagnostic text built by the client (HTTP status,
 * error code, exception type), never a token, header or body.
 * {@code confirmedEventId} and {@code confirmedApplicationId} are the identifiers
 * Application Service named in its answer, and are set only for CONFIRMED.
 */
public record OutcomeDeliveryResult(Kind kind, String safeError, UUID confirmedEventId, UUID confirmedApplicationId) {

    public enum Kind {
        /** Application Service applied this exact event ID, now or on an earlier delivery. Never send again. */
        CONFIRMED,
        /** The application is already past this step, and this event ID is not what took it there. Never send again. */
        SATISFIED_OTHERWISE,
        /** Worth trying again later (unreachable, timeout, 5xx, 401/403, an answer about another event). */
        RETRY,
        /** Will never succeed as is (400/404, most 409s, or a corrupt event); needs a person. */
        PERMANENT
    }

    public static OutcomeDeliveryResult confirmed(UUID eventId, UUID applicationId) {
        return new OutcomeDeliveryResult(Kind.CONFIRMED, null, eventId, applicationId);
    }

    public static OutcomeDeliveryResult satisfiedOtherwise() {
        return new OutcomeDeliveryResult(Kind.SATISFIED_OTHERWISE, null, null, null);
    }

    public static OutcomeDeliveryResult retry(String safeError) {
        return new OutcomeDeliveryResult(Kind.RETRY, safeError, null, null);
    }

    public static OutcomeDeliveryResult permanent(String safeError) {
        return new OutcomeDeliveryResult(Kind.PERMANENT, safeError, null, null);
    }
}
