package com.handigital.talenthiring.jobservice.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public class JobRecruiterResponse {

    private Long id;
    private UUID jobId;
    private Integer recruiterUserId;
    private Integer assignedByUserId;
    private OffsetDateTime assignedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public UUID getJobId() {
        return jobId;
    }

    public void setJobId(UUID jobId) {
        this.jobId = jobId;
    }

    public Integer getRecruiterUserId() {
        return recruiterUserId;
    }

    public void setRecruiterUserId(Integer recruiterUserId) {
        this.recruiterUserId = recruiterUserId;
    }

    public Integer getAssignedByUserId() {
        return assignedByUserId;
    }

    public void setAssignedByUserId(Integer assignedByUserId) {
        this.assignedByUserId = assignedByUserId;
    }

    public OffsetDateTime getAssignedAt() {
        return assignedAt;
    }

    public void setAssignedAt(OffsetDateTime assignedAt) {
        this.assignedAt = assignedAt;
    }
}
