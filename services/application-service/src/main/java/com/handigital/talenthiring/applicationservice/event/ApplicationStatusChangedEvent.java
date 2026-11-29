package com.handigital.talenthiring.applicationservice.event;

import java.util.UUID;

/**
 * Published for every successful transition, staff-driven or public-token-
 * driven. {@code action} is null for the legacy status-only API path.
 * Covers hm.approve/hm.reject/selection.confirm/etc. generically rather than
 * a dedicated event class per action — a consumer that needs to react only
 * to one action filters on this field.
 */
public record ApplicationStatusChangedEvent(
        UUID applicationId,
        String tenantId,
        String fromStatus,
        String toStatus,
        String action,
        Integer actorUserId,
        String actorName,
        String actorRole
) {
    public ApplicationStatusChangedEvent(
            UUID applicationId,
            String tenantId,
            String fromStatus,
            String toStatus,
            String action,
            Integer actorUserId
    ) {
        this(applicationId, tenantId, fromStatus, toStatus, action, actorUserId, null, null);
    }
}
