package com.handigital.talenthiring.notificationservice.entity;

/**
 * Matches the ck_notifications_status constraint (V2).
 *
 * QUEUED is set by intake. The dispatcher moves a notification QUEUED →
 * PROCESSING by an atomic conditional update (the claim), then PROCESSING →
 * SENT on provider SUCCESS, PROCESSING → QUEUED (with a later next_attempt_at)
 * on a retryable failure with attempts left, or PROCESSING → FAILED on a
 * permanent failure or when attempts are used up (V3). A PROCESSING row whose
 * claim has outlived the claim timeout may be claimed again.
 */
public enum NotificationStatus {
    QUEUED,
    PROCESSING,
    SENT,
    FAILED
}
