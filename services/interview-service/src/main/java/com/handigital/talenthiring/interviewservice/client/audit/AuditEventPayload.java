package com.handigital.talenthiring.interviewservice.client.audit;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.MDC;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditEventPayload(
        @JsonProperty("eventId") UUID eventId,
        @JsonProperty("tenantId") String tenantId,
        @JsonProperty("action") String action,
        @JsonProperty("module") String module,
        @JsonProperty("entityType") String entityType,
        @JsonProperty("entityId") String entityId,
        @JsonProperty("actorId") Integer actorId,
        @JsonProperty("actorName") String actorName,
        @JsonProperty("actorRole") String actorRole,
        @JsonProperty("previousValue") String previousValue,
        @JsonProperty("newValue") String newValue,
        @JsonProperty("reason") String reason,
        @JsonProperty("detail") String detail,
        @JsonProperty("outcome") String outcome,
        @JsonProperty("sourceService") String sourceService,
        @JsonProperty("correlationId") String correlationId,
        @JsonProperty("ipAddress") String ipAddress,
        @JsonProperty("userAgent") String userAgent,
        @JsonProperty("metadata") Map<String, Object> metadata,
        @JsonProperty("occurredAt") Instant occurredAt
) {
    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private UUID eventId = UUID.randomUUID();
        private String tenantId;
        private String action;
        private String module = "INTERVIEW";
        private String entityType = "interview";
        private String entityId;
        private Integer actorId;
        private String actorName;
        private String actorRole;
        private String previousValue;
        private String newValue;
        private String reason;
        private String detail;
        private String outcome = "SUCCESS";
        private String sourceService = "interview-service";
        private String correlationId;
        private String ipAddress;
        private String userAgent;
        private Map<String, Object> metadata;
        private Instant occurredAt = Instant.now();

        public Builder() {
            String cid = MDC.get("correlationId");
            if (cid != null && !cid.isBlank()) {
                this.correlationId = cid.trim();
            }
        }

        public Builder eventId(UUID eventId) { this.eventId = eventId; return this; }
        public Builder tenantId(String tenantId) { this.tenantId = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : null; return this; }
        public Builder action(String action) { this.action = action; return this; }
        public Builder module(String module) { this.module = module; return this; }
        public Builder entityType(String entityType) { this.entityType = entityType; return this; }
        public Builder entityId(String entityId) { this.entityId = entityId; return this; }
        public Builder actorId(Integer actorId) { this.actorId = actorId; return this; }
        public Builder actorName(String actorName) { this.actorName = actorName; return this; }
        public Builder actorRole(String actorRole) { this.actorRole = actorRole; return this; }
        public Builder previousValue(String previousValue) { this.previousValue = previousValue; return this; }
        public Builder newValue(String newValue) { this.newValue = newValue; return this; }
        public Builder reason(String reason) { this.reason = reason; return this; }
        public Builder detail(String detail) { this.detail = detail; return this; }
        public Builder outcome(String outcome) { this.outcome = outcome; return this; }
        public Builder sourceService(String sourceService) { this.sourceService = sourceService; return this; }
        public Builder correlationId(String correlationId) { this.correlationId = correlationId; return this; }
        public Builder ipAddress(String ipAddress) { this.ipAddress = ipAddress; return this; }
        public Builder userAgent(String userAgent) { this.userAgent = userAgent; return this; }
        public Builder metadata(Map<String, Object> metadata) { this.metadata = metadata; return this; }
        public Builder occurredAt(Instant occurredAt) { this.occurredAt = occurredAt; return this; }

        public AuditEventPayload build() {
            String resolvedCid = correlationId;
            if (resolvedCid == null || resolvedCid.isBlank()) {
                resolvedCid = MDC.get("correlationId");
            }
            return new AuditEventPayload(
                    eventId != null ? eventId : UUID.randomUUID(),
                    tenantId, action, module, entityType, entityId,
                    actorId, actorName, actorRole, previousValue, newValue,
                    reason, detail, outcome, sourceService, resolvedCid,
                    ipAddress, userAgent, metadata,
                    occurredAt != null ? occurredAt : Instant.now()
            );
        }
    }
}
