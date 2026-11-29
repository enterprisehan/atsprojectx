package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "job_recruiters",
        indexes = {
                @Index(name = "ix_job_recruiters_tenant_job", columnList = "tenant_id,job_id"),
                @Index(name = "ix_job_recruiters_recruiter_user_id", columnList = "recruiter_user_id")
        }
)
public class JobRecruiter {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "recruiter_user_id", nullable = false, updatable = false)
    private Integer recruiterUserId;

    @Column(name = "assigned_by_user_id", nullable = false, updatable = false)
    private Integer assignedByUserId;

    @Column(name = "assigned_at", nullable = false, updatable = false)
    private OffsetDateTime assignedAt;

    protected JobRecruiter() {
    }

    public JobRecruiter(String tenantId, UUID jobId, Integer recruiterUserId, Integer assignedByUserId) {
        this.tenantId = tenantId;
        this.jobId = jobId;
        this.recruiterUserId = recruiterUserId;
        this.assignedByUserId = assignedByUserId;
    }

    @PrePersist
    protected void onCreate() {
        this.assignedAt = OffsetDateTime.now();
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

    public Integer getRecruiterUserId() {
        return recruiterUserId;
    }

    public Integer getAssignedByUserId() {
        return assignedByUserId;
    }

    public OffsetDateTime getAssignedAt() {
        return assignedAt;
    }
}
