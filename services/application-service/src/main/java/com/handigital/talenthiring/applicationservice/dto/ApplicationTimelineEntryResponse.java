package com.handigital.talenthiring.applicationservice.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One immutable {@code ApplicationStatusHistory} row, exposed as a single
 * timeline entry for the application/candidate timeline view.
 */
public class ApplicationTimelineEntryResponse {

    private final UUID id;
    private final UUID applicationId;
    private final String fromStatus;
    private final String toStatus;
    private final String action;
    private final String reason;
    private final Integer actorUserId;
    private final String actorRole;
    private final String correlationId;
    private final OffsetDateTime createdAt;

    public ApplicationTimelineEntryResponse(
            UUID id,
            UUID applicationId,
            String fromStatus,
            String toStatus,
            String action,
            String reason,
            Integer actorUserId,
            String actorRole,
            String correlationId,
            OffsetDateTime createdAt
    ) {
        this.id = id;
        this.applicationId = applicationId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.action = action;
        this.reason = reason;
        this.actorUserId = actorUserId;
        this.actorRole = actorRole;
        this.correlationId = correlationId;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public String getFromStatus() {
        return fromStatus;
    }

    public String getToStatus() {
        return toStatus;
    }

    public String getAction() {
        return action;
    }

    public String getReason() {
        return reason;
    }

    public Integer getActorUserId() {
        return actorUserId;
    }

    public String getActorRole() {
        return actorRole;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
