package com.handigital.talenthiring.offerservice.entity;

/** What happened to a rate card, recorded in {@code rate_card_events}. */
public enum RateCardEventAction {
    CREATED,
    UPDATED,
    SENT,
    /** A card returned for revision, sent again as version n+1. */
    REISSUED,
    WITHDRAWN,
    ACCEPTED_ON_BEHALF,
    REVISION_REQUESTED_ON_BEHALF
}
