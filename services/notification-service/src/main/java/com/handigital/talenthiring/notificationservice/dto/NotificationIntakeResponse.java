package com.handigital.talenthiring.notificationservice.dto;

import java.util.UUID;

/**
 * Acknowledgement for POST /internal/v1/notifications: 202 ACCEPTED for a new
 * notification, 200 ALREADY_ACCEPTED for an idempotent replay. Deliberately
 * minimal — never the tenant, the fingerprint or any link or token.
 */
public record NotificationIntakeResponse(String status, String message, UUID notificationId) {

    public static final String ACCEPTED = "ACCEPTED";
    public static final String ALREADY_ACCEPTED = "ALREADY_ACCEPTED";

    public static NotificationIntakeResponse accepted(UUID notificationId) {
        return new NotificationIntakeResponse(ACCEPTED, "Notification accepted.", notificationId);
    }

    public static NotificationIntakeResponse alreadyAccepted(UUID notificationId) {
        return new NotificationIntakeResponse(ALREADY_ACCEPTED, "Notification was already accepted.", notificationId);
    }
}
