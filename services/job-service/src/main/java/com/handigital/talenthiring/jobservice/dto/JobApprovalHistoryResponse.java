package com.handigital.talenthiring.jobservice.dto;

import com.handigital.talenthiring.jobservice.entity.ApprovalAction;

import java.time.OffsetDateTime;
import java.util.UUID;

public class JobApprovalHistoryResponse {

    private Long id;
    private UUID jobId;
    private ApprovalAction action;
    private String previousStatus;
    private String newStatus;
    private String notes;
    private Integer actedByUserId;
    private OffsetDateTime actedAt;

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

    public ApprovalAction getAction() {
        return action;
    }

    public void setAction(ApprovalAction action) {
        this.action = action;
    }

    public String getPreviousStatus() {
        return previousStatus;
    }

    public void setPreviousStatus(String previousStatus) {
        this.previousStatus = previousStatus;
    }

    public String getNewStatus() {
        return newStatus;
    }

    public void setNewStatus(String newStatus) {
        this.newStatus = newStatus;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public Integer getActedByUserId() {
        return actedByUserId;
    }

    public void setActedByUserId(Integer actedByUserId) {
        this.actedByUserId = actedByUserId;
    }

    public OffsetDateTime getActedAt() {
        return actedAt;
    }

    public void setActedAt(OffsetDateTime actedAt) {
        this.actedAt = actedAt;
    }
}
