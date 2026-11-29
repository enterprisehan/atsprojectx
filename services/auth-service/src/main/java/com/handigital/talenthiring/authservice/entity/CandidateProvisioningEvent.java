package com.handigital.talenthiring.authservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One processed service-to-service provisioning event (V9): the event's
 * identity, who sent it, which candidate it was for, and its outcome. Rows are
 * created by a native claim (CandidateProvisioningEventRepository.claim) and
 * completed in the same transaction as the provisioning they record.
 */
@Entity
@Table(name = "candidate_provisioning_events")
public class CandidateProvisioningEvent {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "source_service", nullable = false, length = 50, updatable = false)
    private String sourceService;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Integer candidateId;

    @Column(name = "user_id")
    private Integer userId;

    @Column(name = "outcome", length = 40)
    private String outcome;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    protected CandidateProvisioningEvent() {
    }

    public void complete(Integer userId, String outcome, OffsetDateTime now) {
        this.userId = userId;
        this.outcome = outcome;
        this.completedAt = now;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getSourceService() {
        return sourceService;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public Integer getUserId() {
        return userId;
    }

    public String getOutcome() {
        return outcome;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }
}
