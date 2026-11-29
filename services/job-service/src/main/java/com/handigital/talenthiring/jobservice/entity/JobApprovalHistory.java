package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "job_approval_history",
        indexes = {
                @Index(name = "ix_job_approval_history_tenant_job", columnList = "tenant_id,job_id")
        }
)
public class JobApprovalHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 30, updatable = false)
    private ApprovalAction action;

    // Plain strings: these rows predate V15 and hold retired statuses
    // (DRAFT, PENDING_APPROVAL, APPROVED) that JobStatus no longer has.
    @Column(name = "previous_status", nullable = false, length = 20, updatable = false)
    private String previousStatus;

    @Column(name = "new_status", nullable = false, length = 20, updatable = false)
    private String newStatus;

    @Column(name = "notes", columnDefinition = "TEXT", updatable = false)
    private String notes;

    @Column(name = "acted_by_user_id", nullable = false, updatable = false)
    private Integer actedByUserId;

    @Column(name = "acted_at", nullable = false, updatable = false)
    private OffsetDateTime actedAt;

    protected JobApprovalHistory() {
    }

    public JobApprovalHistory(String tenantId, UUID jobId, ApprovalAction action, String previousStatus,
                               String newStatus, String notes, Integer actedByUserId) {
        this.tenantId = tenantId;
        this.jobId = jobId;
        this.action = action;
        this.previousStatus = previousStatus;
        this.newStatus = newStatus;
        this.notes = notes;
        this.actedByUserId = actedByUserId;
    }

    @PrePersist
    protected void onCreate() {
        this.actedAt = OffsetDateTime.now();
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

    public ApprovalAction getAction() {
        return action;
    }

    public String getPreviousStatus() {
        return previousStatus;
    }

    public String getNewStatus() {
        return newStatus;
    }

    public String getNotes() {
        return notes;
    }

    public Integer getActedByUserId() {
        return actedByUserId;
    }

    public OffsetDateTime getActedAt() {
        return actedAt;
    }
}
