package com.handigital.talenthiring.notificationservice.entity;

import com.handigital.talenthiring.notificationservice.provider.ProviderResult;

/**
 * Matches the ck_delivery_attempts_status constraint. STARTED is written when
 * the dispatcher claims the notification, before the provider is called; the
 * other three mirror ProviderResult.Outcome one to one.
 */
public enum DeliveryAttemptStatus {
    STARTED,
    SUCCEEDED,
    RETRYABLE_FAILURE,
    PERMANENT_FAILURE;

    public static DeliveryAttemptStatus of(ProviderResult.Outcome outcome) {
        return switch (outcome) {
            case SUCCESS -> SUCCEEDED;
            case RETRYABLE_FAILURE -> RETRYABLE_FAILURE;
            case PERMANENT_FAILURE -> PERMANENT_FAILURE;
        };
    }
}
