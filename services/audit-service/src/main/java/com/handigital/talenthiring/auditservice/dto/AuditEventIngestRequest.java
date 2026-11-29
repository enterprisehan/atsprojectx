package com.handigital.talenthiring.auditservice.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditEventIngestRequest(
        @NotNull(message = "eventId is required")
        @JsonProperty("eventId")
        @JsonAlias("event_id")
        UUID eventId,

        @Size(max = 64, message = "tenantId must not exceed 64 characters")
        @JsonProperty("tenantId")
        @JsonAlias("tenant_id")
        String tenantId,

        @NotBlank(message = "action is required")
        @Size(max = 64, message = "action must not exceed 64 characters")
        @JsonProperty("action")
        String action,

        @NotBlank(message = "module is required")
        @Size(max = 64, message = "module must not exceed 64 characters")
        @JsonProperty("module")
        String module,

        @NotBlank(message = "entityType is required")
        @Size(max = 64, message = "entityType must not exceed 64 characters")
        @JsonProperty("entityType")
        @JsonAlias("entity_type")
        String entityType,

        @Size(max = 128, message = "entityId must not exceed 128 characters")
        @JsonProperty("entityId")
        @JsonAlias("entity_id")
        String entityId,

        @JsonProperty("actorId")
        @JsonAlias("actor_id")
        Integer actorId,

        @Size(max = 150, message = "actorName must not exceed 150 characters")
        @JsonProperty("actorName")
        @JsonAlias("actor_name")
        String actorName,

        @Size(max = 64, message = "actorRole must not exceed 64 characters")
        @JsonProperty("actorRole")
        @JsonAlias("actor_role")
        String actorRole,

        @JsonProperty("previousValue")
        @JsonAlias("previous_value")
        String previousValue,

        @JsonProperty("newValue")
        @JsonAlias("new_value")
        String newValue,

        @JsonProperty("reason")
        String reason,

        @JsonProperty("detail")
        String detail,

        @Size(max = 32, message = "outcome must not exceed 32 characters")
        @JsonProperty("outcome")
        String outcome,

        @NotBlank(message = "sourceService is required")
        @Size(max = 64, message = "sourceService must not exceed 64 characters")
        @JsonProperty("sourceService")
        @JsonAlias("source_service")
        String sourceService,

        @Size(max = 128, message = "correlationId must not exceed 128 characters")
        @JsonProperty("correlationId")
        @JsonAlias("correlation_id")
        String correlationId,

        @Size(max = 45, message = "ipAddress must not exceed 45 characters")
        @JsonProperty("ipAddress")
        @JsonAlias("ip_address")
        String ipAddress,

        @Size(max = 500, message = "userAgent must not exceed 500 characters")
        @JsonProperty("userAgent")
        @JsonAlias("user_agent")
        String userAgent,

        @JsonProperty("metadata")
        Map<String, Object> metadata,

        @JsonProperty("occurredAt")
        @JsonAlias({"occurred_at", "created_at"})
        Instant occurredAt
) {
    public String resolvedOutcome() {
        return (outcome == null || outcome.isBlank()) ? "SUCCESS" : outcome.trim().toUpperCase();
    }
}
