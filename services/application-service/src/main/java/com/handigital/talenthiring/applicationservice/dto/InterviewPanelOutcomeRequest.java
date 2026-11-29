package com.handigital.talenthiring.applicationservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Interview Service's notification that an interview's panel closed (P1 Part B,
 * version 1). As with OfferOutcomeRequest there is no tenantId: the tenant comes
 * only from the verified service token. No name, rating or comment is ever part
 * of this body.
 */
public class InterviewPanelOutcomeRequest {

    @NotNull(message = "eventId is required")
    private UUID eventId;

    @NotBlank(message = "eventType is required")
    @Pattern(regexp = "InterviewPanelCompleted", message = "eventType must be InterviewPanelCompleted")
    private String eventType;

    @NotNull(message = "eventVersion is required")
    private Integer eventVersion;

    @NotNull(message = "interviewId is required")
    private UUID interviewId;

    @NotNull(message = "applicationId is required")
    private UUID applicationId;

    @NotNull(message = "candidateId is required")
    private Integer candidateId;

    @NotNull(message = "jobId is required")
    private UUID jobId;

    @NotBlank(message = "action is required")
    @Pattern(regexp = "l1\\.feedback|l2\\.feedback", message = "action must be l1.feedback or l2.feedback")
    private String action;

    @NotNull(message = "occurredAt is required")
    private OffsetDateTime occurredAt;

    public UUID getEventId() {
        return eventId;
    }

    public void setEventId(UUID eventId) {
        this.eventId = eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public Integer getEventVersion() {
        return eventVersion;
    }

    public void setEventVersion(Integer eventVersion) {
        this.eventVersion = eventVersion;
    }

    public UUID getInterviewId() {
        return interviewId;
    }

    public void setInterviewId(UUID interviewId) {
        this.interviewId = interviewId;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public void setApplicationId(UUID applicationId) {
        this.applicationId = applicationId;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public void setCandidateId(Integer candidateId) {
        this.candidateId = candidateId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public void setJobId(UUID jobId) {
        this.jobId = jobId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(OffsetDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }
}
