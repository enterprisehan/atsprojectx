package com.handigital.talenthiring.offerservice.entity;

/**
 * Rate-card lifecycle, as legacy {@code domain/rate_cards}. ACCEPTED and
 * WITHDRAWN are terminal; which edges exist is decided by RateCardRules.
 */
public enum RateCardStatus {
    DRAFT,
    SENT,
    ACCEPTED,
    REVISION_REQUESTED,
    WITHDRAWN
}
