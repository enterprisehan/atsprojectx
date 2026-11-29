package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferOutboxEvent;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Builds the outbox event for a candidate's answer (Phase 10A contract,
 * version 1). Everything comes from the offer row as just updated — tenant,
 * application, candidate, job — never from the request.
 */
@Component
public class OfferOutcomeEvents {

    public static final int EVENT_VERSION = 1;
    public static final String OFFER_ACCEPTED = "OfferAccepted";
    public static final String OFFER_DECLINED = "OfferDeclined";
    static final String ACTOR_CANDIDATE = "CANDIDATE";

    /**
     * The exact body Application Service receives. A fixed record, so nothing
     * else — no public token or JTI, salary, names or documents — can leak in.
     */
    record OfferOutcomePayload(
            UUID eventId,
            String eventType,
            int eventVersion,
            UUID offerId,
            UUID applicationId,
            Integer candidateId,
            UUID jobId,
            String outcome,
            String reason,
            String actorType,
            String occurredAt
    ) {
    }

    private final JsonMapper jsonMapper;

    public OfferOutcomeEvents(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    /**
     * The outbox event for an offer that has just moved to ACCEPTED or
     * DECLINED at {@code occurredAt}. The candidate's decline reason is not
     * collected yet, so reason is null.
     */
    public OfferOutboxEvent outcomeOf(Offer offer, OffsetDateTime occurredAt) {
        boolean accepted = switch (offer.getStatus()) {
            case ACCEPTED -> true;
            case DECLINED -> false;
            default -> throw new IllegalStateException("No outcome event for an offer in status " + offer.getStatus());
        };
        UUID eventId = UUID.randomUUID();
        String eventType = accepted ? OFFER_ACCEPTED : OFFER_DECLINED;

        OfferOutcomePayload payload = new OfferOutcomePayload(
                eventId,
                eventType,
                EVENT_VERSION,
                offer.getId(),
                offer.getApplicationId(),
                offer.getCandidateId(),
                offer.getJobId(),
                (accepted ? OfferStatus.ACCEPTED : OfferStatus.DECLINED).name(),
                accepted ? null : offer.getDeclineReason(),
                ACTOR_CANDIDATE,
                occurredAt.toString()
        );

        return OfferOutboxEvent.pending(eventId, offer.getTenantId(), offer.getId(), offer.getApplicationId(),
                eventType, EVENT_VERSION, jsonMapper.writeValueAsString(payload), occurredAt);
    }
}
