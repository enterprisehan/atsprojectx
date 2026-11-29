package com.handigital.talenthiring.applicationservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One durable candidate-account provisioning request (V10). Created inside
 * the status-change transaction by a native insert
 * (CandidateAccountProvisioningOutboxRepository.enqueue) and then advanced
 * only by the relay. Identifiers only — no name, email, token or secret.
 */
@Entity
@Table(name = "candidate_account_provisioning_outbox")
public class CandidateAccountProvisioningEvent {

    public static final String EVENT_TYPE = "CANDIDATE_ACCOUNT_PROVISIONING_REQUESTED";
    public static final int EVENT_VERSION = 1;

    /** last_error only ever holds fixed, safe text built by the relay. */
    static final int MAX_ERROR_LENGTH = 500;

    public enum Status {
        /** Waiting for (another) attempt. */
        PENDING,
        /** auth-service accepted it; never sent again. */
        DELIVERED,
        /** Permanent rejection, or attempts exhausted. Needs an operator. */
        FAILED
    }

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Integer candidateId;

    @Column(name = "event_type", nullable = false, length = 50, updatable = false)
    private String eventType;

    @Column(name = "event_version", nullable = false, updatable = false)
    private Integer eventVersion;

    @Column(name = "trigger_status", nullable = false, length = 50)
    private String triggerStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "attempts", nullable = false)
    private Integer attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "outcome", length = 40)
    private String outcome;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "delivered_at")
    private OffsetDateTime deliveredAt;

    protected CandidateAccountProvisioningEvent() {
    }

    /** Reserves the event for one relay worker until {@code until}; if that worker dies it becomes due again. */
    public void claimUntil(OffsetDateTime until) {
        this.nextAttemptAt = until;
    }

    public void markDelivered(String outcome, OffsetDateTime now) {
        this.attempts = attempts + 1;
        this.status = Status.DELIVERED;
        this.outcome = outcome;
        this.deliveredAt = now;
        this.lastError = null;
    }

    public void scheduleRetry(String safeError, OffsetDateTime nextAttempt) {
        this.attempts = attempts + 1;
        this.nextAttemptAt = nextAttempt;
        this.lastError = truncate(safeError);
    }

    public void markFailed(String safeError) {
        this.attempts = attempts + 1;
        this.status = Status.FAILED;
        this.lastError = truncate(safeError);
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public String getEventType() {
        return eventType;
    }

    public Integer getEventVersion() {
        return eventVersion;
    }

    public String getTriggerStatus() {
        return triggerStatus;
    }

    public Status getStatus() {
        return status;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public OffsetDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getLastError() {
        return lastError;
    }

    public String getOutcome() {
        return outcome;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public OffsetDateTime getDeliveredAt() {
        return deliveredAt;
    }

    @Override
    public String toString() {
        return "CandidateAccountProvisioningEvent[id=" + id + ", applicationId=" + applicationId
                + ", candidateId=" + candidateId + ", status=" + status + ", attempts=" + attempts + "]";
    }
}
