package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.entity.OfferOutboxEvent;
import com.handigital.talenthiring.offerservice.entity.RateCard;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the offer_outbox rows for rate-card milestones (Batch 3), delivered to
 * Application Service's hiring-outcome endpoint by the offer-outcome relay.
 */
@Component
public class RateCardOutcomeEvents {

    public static final int EVENT_VERSION = 1;
    public static final String RATE_CARD_SENT = "RateCardSent";
    public static final String RATE_CARD_ACCEPTED = "RateCardAccepted";
    public static final Set<String> EVENT_TYPES = Set.of(RATE_CARD_SENT, RATE_CARD_ACCEPTED);

    /** Staff send the card; acceptance is the candidate's answer, even when staff record it. */
    static final String ACTOR_STAFF = "STAFF";
    static final String ACTOR_CANDIDATE = "CANDIDATE";

    /**
     * The exact body Application Service receives. A fixed record, so the
     * commercial terms — rate, currency, notes, revision notes — cannot leak in.
     */
    record RateCardOutcomePayload(
            UUID eventId,
            String eventType,
            int eventVersion,
            UUID offerId,
            UUID applicationId,
            Integer candidateId,
            UUID jobId,
            UUID rateCardId,
            int cardVersion,
            String actorType,
            String occurredAt
    ) {
    }

    private final JsonMapper jsonMapper;

    public RateCardOutcomeEvents(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    /**
     * The card was sent (or reissued) to the candidate at {@code occurredAt}.
     * {@code cardVersion} is the version_number of the rate_card_versions row
     * sent, which the outbox row references (V12).
     */
    public OfferOutboxEvent sent(RateCard card, int cardVersion, OffsetDateTime occurredAt) {
        return event(card, cardVersion, RATE_CARD_SENT, ACTOR_STAFF, occurredAt);
    }

    /** The candidate accepted version {@code cardVersion} of the card at {@code occurredAt}. */
    public OfferOutboxEvent accepted(RateCard card, int cardVersion, OffsetDateTime occurredAt) {
        return event(card, cardVersion, RATE_CARD_ACCEPTED, ACTOR_CANDIDATE, occurredAt);
    }

    private OfferOutboxEvent event(RateCard card, int cardVersion, String eventType, String actorType,
                                   OffsetDateTime occurredAt) {
        UUID eventId = UUID.randomUUID();
        RateCardOutcomePayload payload = new RateCardOutcomePayload(
                eventId,
                eventType,
                EVENT_VERSION,
                card.getOfferId(),
                card.getApplicationId(),
                card.getCandidateId(),
                card.getJobId(),
                card.getId(),
                cardVersion,
                actorType,
                occurredAt.toString()
        );
        return OfferOutboxEvent.pendingForRateCard(eventId, card.getTenantId(), card.getOfferId(),
                card.getApplicationId(), card.getId(), cardVersion, eventType, EVENT_VERSION,
                jsonMapper.writeValueAsString(payload), occurredAt);
    }
}
