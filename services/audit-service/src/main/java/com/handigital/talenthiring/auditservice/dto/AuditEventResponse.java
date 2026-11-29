package com.handigital.talenthiring.auditservice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.handigital.talenthiring.auditservice.entity.AuditEvent;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditEventResponse(
        @JsonProperty("id")
        Long id,

        @JsonProperty("event_id")
        UUID eventId,

        @JsonProperty("tenant_id")
        String tenantId,

        @JsonProperty("actor_id")
        Integer actorId,

        @JsonProperty("actor_name")
        String actorName,

        @JsonProperty("actor_role")
        String actorRole,

        @JsonProperty("action")
        String action,

        @JsonProperty("module")
        String module,

        @JsonProperty("entity_type")
        String entityType,

        @JsonProperty("entity_id")
        String entityId,

        @JsonProperty("previous_value")
        String previousValue,

        @JsonProperty("new_value")
        String newValue,

        @JsonProperty("reason")
        String reason,

        @JsonProperty("detail")
        String detail,

        @JsonProperty("outcome")
        String outcome,

        @JsonProperty("source_service")
        String sourceService,

        @JsonProperty("correlation_id")
        String correlationId,

        @JsonProperty("ip_address")
        String ipAddress,

        @JsonProperty("user_agent")
        String userAgent,

        @JsonProperty("metadata")
        Map<String, Object> metadata,

        @JsonProperty("created_at")
        Instant createdAt,

        @JsonProperty("occurred_at")
        Instant occurredAt,

        @JsonProperty("ingested_at")
        Instant ingestedAt
) {
    public static AuditEventResponse from(AuditEvent entity) {
        if (entity == null) return null;
        return new AuditEventResponse(
                entity.getId(),
                entity.getEventId(),
                entity.getTenantId(),
                entity.getActorId(),
                entity.getActorName(),
                entity.getActorRole(),
                entity.getAction(),
                entity.getModule(),
                entity.getEntityType(),
                entity.getEntityId(),
                entity.getPreviousValue(),
                entity.getNewValue(),
                entity.getReason(),
                entity.getDetail(),
                entity.getOutcome(),
                entity.getSourceService(),
                entity.getCorrelationId(),
                entity.getIpAddress(),
                entity.getUserAgent(),
                entity.getMetadata(),
                entity.getOccurredAt(), // mapped to created_at for frontend compatibility
                entity.getOccurredAt(),
                entity.getIngestedAt()
        );
    }
}
