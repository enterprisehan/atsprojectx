package com.handigital.talenthiring.authservice.entity;

/** Relay state of one candidate_activation_outbox row. */
public enum NotificationOutboxStatus {
    /** Waiting for (another) delivery attempt to Notification Service. */
    PENDING,
    /** Notification Service accepted it (202) or already had it (200). Never sent again. */
    DELIVERED,
    /** Will not be retried: a permanent rejection, or attempts exhausted. Needs a person. */
    FAILED
}
