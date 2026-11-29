package com.handigital.talenthiring.offerservice.entity;

/**
 * Lifecycle of the offer itself — not the application's pipeline status,
 * which application-service owns. Offers are withdrawn, never hard-deleted.
 */
public enum OfferStatus {
    PENDING,
    ACCEPTED,
    DECLINED,
    WITHDRAWN
}
