package com.handigital.talenthiring.offerservice.entity;

/**
 * Delivery state of an outbox event. Only PENDING is written today; the relay
 * (a later step) moves rows to DELIVERED or, for permanent failures, FAILED.
 */
public enum OfferOutboxStatus {
    PENDING,
    DELIVERED,
    FAILED
}
