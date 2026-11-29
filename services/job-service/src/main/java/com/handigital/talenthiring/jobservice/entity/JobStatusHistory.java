package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One internal status change of a job (V15). Statuses are stored as plain
 * strings: MIGRATED rows keep legacy values (DRAFT, PUBLISHED, ON_HOLD, ...)
 * that {@link JobStatus} no longer has.
 */
@Entity
@Table(
        name = "job_status_history",
        indexes = {
                @Index(name = "ix_job_status_history_tenant_job", columnList = "tenant_id,job_id,changed_at")
        }
)
public class JobStatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 20, updatable = false)
    private JobStatusAction action;

    @Column(name = "previous_status", length = 20, updatable = false)
    private String previousStatus;

    @Column(name = "new_status", nullable = false, length = 20, updatable = false)
    private String newStatus;

    @Column(name = "reason", columnDefinition = "TEXT", updatable = false)
    private String reason;

    @Column(name = "changed_by_user_id", updatable = false)
    private Integer changedByUserId;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private OffsetDateTime changedAt;

    protected JobStatusHistory() {
    }

    public JobStatusHistory(String tenantId, UUID jobId, JobStatusAction action, JobStatus previousStatus,
                            JobStatus newStatus, String reason, Integer changedByUserId) {
        this.tenantId = tenantId;
        this.jobId = jobId;
        this.action = action;
        this.previousStatus = previousStatus != null ? previousStatus.name() : null;
        this.newStatus = newStatus.name();
        this.reason = reason;
        this.changedByUserId = changedByUserId;
    }

    @PrePersist
    protected void onCreate() {
        this.changedAt = OffsetDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public JobStatusAction getAction() {
        return action;
    }

    public String getPreviousStatus() {
        return previousStatus;
    }

    public String getNewStatus() {
        return newStatus;
    }

    public String getReason() {
        return reason;
    }

    public Integer getChangedByUserId() {
        return changedByUserId;
    }

    public OffsetDateTime getChangedAt() {
        return changedAt;
    }
}
