package com.handigital.talenthiring.authservice.client;

import java.util.UUID;

/**
 * A detached copy of a candidate_activation_outbox row claimed for delivery,
 * so the HTTP call runs with no transaction or row lock held. {@code payload}
 * is the stored intake body, sent unchanged on every attempt. toString() is
 * redacted.
 */
public record ClaimedNotificationEvent(
        UUID id,
        String tenantId,
        Integer userId,
        String notificationType,
        String linkRef,
        String payload,
        int attempts
) {

    @Override
    public String toString() {
        return "ClaimedNotificationEvent[id=" + id + ", userId=" + userId + ", type=" + notificationType
                + ", attempts=" + attempts + ", tenant, linkRef and payload redacted]";
    }
}
