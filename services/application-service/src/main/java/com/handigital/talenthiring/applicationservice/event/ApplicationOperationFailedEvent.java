package com.handigital.talenthiring.applicationservice.event;

import java.util.UUID;

public record ApplicationOperationFailedEvent(
        UUID applicationId,
        String tenantId,
        String action,
        String previousStatus,
        String targetValue,
        String reason,
        Integer actorUserId,
        String actorName,
        String actorRole
) {}

