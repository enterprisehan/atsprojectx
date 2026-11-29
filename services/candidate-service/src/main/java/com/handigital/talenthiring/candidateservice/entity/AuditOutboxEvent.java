package com.handigital.talenthiring.candidateservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "audit_outbox")
public class AuditOutboxEvent {

    public enum Status {
        PENDING,
        PROCESSING,
        DELIVERED,
        FAILED
    }

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false, unique = true)
    private UUID eventId;

    @Column(name = "tenant_id", nullable = false, length = 100)
    private String tenantId;

    @Column(name = "action", nullable = false, length = 64)
    private String action;

    @Column(name = "module", nullable = false, length = 64)
    private String module;

    @Column(name = "entity_type", nullable = false, length = 64)
    private String entityType;

    @Column(name = "entity_id", length = 128)
    private String entityId;

    @Column(name = "actor_id")
    private Integer actorId;

    @Column(name = "actor_name", length = 150)
    private String actorName;

    @Column(name = "actor_role", length = 64)
    private String actorRole;

    @Column(name = "previous_value", columnDefinition = "TEXT")
    private String previousValue;

    @Column(name = "new_value", columnDefinition = "TEXT")
    private String newValue;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Column(name = "detail", columnDefinition = "TEXT")
    private String detail;

    @Column(name = "outcome", nullable = false, length = 32)
    private String outcome;

    @Column(name = "source_service", nullable = false, length = 64)
    private String sourceService;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "user_agent", length = 500)
    private String userAgent;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING;

    @Column(name = "attempts", nullable = false)
    private int attempts = 0;

    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "occurred_at", nullable = false)
    private OffsetDateTime occurredAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "delivered_at")
    private OffsetDateTime deliveredAt;

    @Column(name = "failed_at")
    private OffsetDateTime failedAt;

        @Column(name = "claim_token")
    private UUID claimToken;

    @Column(name = "claim_expires_at")
    private OffsetDateTime claimExpiresAt;

    public AuditOutboxEvent() {}

    public AuditOutboxEvent(UUID id, UUID eventId, String tenantId, String action, String module,
                            String entityType, String entityId, Integer actorId, String actorName,
                            String actorRole, String previousValue, String newValue, String reason,
                            String detail, String outcome, String sourceService, String correlationId,
                            String ipAddress, String userAgent, OffsetDateTime occurredAt) {
        this.id = id;
        this.eventId = eventId;
        this.tenantId = tenantId;
        this.action = action;
        this.module = module;
        this.entityType = entityType;
        this.entityId = entityId;
        this.actorId = actorId;
        this.actorName = actorName;
        this.actorRole = actorRole;
        this.previousValue = previousValue;
        this.newValue = newValue;
        this.reason = reason;
        this.detail = detail;
        this.outcome = outcome != null ? outcome : "SUCCESS";
        this.sourceService = sourceService != null ? sourceService : "candidate-service";
        this.correlationId = correlationId;
        this.ipAddress = ipAddress;
        this.userAgent = userAgent;
        this.occurredAt = occurredAt != null ? occurredAt : OffsetDateTime.now();
        this.createdAt = OffsetDateTime.now();
        this.nextAttemptAt = this.createdAt;
        this.status = Status.PENDING;
        this.attempts = 0;
        this.claimToken = null;
    }

    public UUID getId() { return id; }
    public UUID getEventId() { return eventId; }
    public String getTenantId() { return tenantId; }
    public String getAction() { return action; }
    public String getModule() { return module; }
    public String getEntityType() { return entityType; }
    public String getEntityId() { return entityId; }
    public Integer getActorId() { return actorId; }
    public String getActorName() { return actorName; }
    public String getActorRole() { return actorRole; }
    public String getPreviousValue() { return previousValue; }
    public String getNewValue() { return newValue; }
    public String getReason() { return reason; }
    public String getDetail() { return detail; }
    public String getOutcome() { return outcome; }
    public String getSourceService() { return sourceService; }
    public String getCorrelationId() { return correlationId; }
    public String getIpAddress() { return ipAddress; }
    public String getUserAgent() { return userAgent; }
    public Status getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public OffsetDateTime getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public OffsetDateTime getOccurredAt() { return occurredAt; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getDeliveredAt() { return deliveredAt; }
    public OffsetDateTime getFailedAt() { return failedAt; }

    public void setNextAttemptAt(OffsetDateTime nextAttemptAt) {
        this.nextAttemptAt = nextAttemptAt;
    }

    public void setAttempts(int attempts) {
        this.attempts = attempts;
    }

        public UUID getClaimToken() {
        return claimToken;
    }

    public void setClaimToken(UUID claimToken) {
        this.claimToken = claimToken;
    }

    public OffsetDateTime getClaimExpiresAt() {
        return claimExpiresAt;
    }

    public void setClaimExpiresAt(OffsetDateTime claimExpiresAt) {
        this.claimExpiresAt = claimExpiresAt;
    }

    public void markDelivered(OffsetDateTime now) {
        this.status = Status.DELIVERED;
        this.deliveredAt = now;
        this.claimToken = null;
        this.claimExpiresAt = null;
        this.lastError = null;
    }

    public void markFailed(String error, OffsetDateTime now) {
        this.status = Status.FAILED;
        this.failedAt = now;
        this.claimToken = null;
        this.claimExpiresAt = null;
        this.lastError = error;
    }

    public void scheduleRetry(String error, OffsetDateTime nextAttempt) {
        this.attempts++;
        this.lastError = error;
        this.claimToken = null;
        this.claimExpiresAt = null;
        this.nextAttemptAt = nextAttempt;
    }

    public void resetForRetry(OffsetDateTime now) {
        this.status = Status.PENDING;
        this.attempts = 0;
        this.claimToken = null;
        this.claimExpiresAt = null;
        this.nextAttemptAt = now;
        this.failedAt = null;
    }
}

