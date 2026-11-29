package com.handigital.talenthiring.applicationservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Offer Service's notification that a candidate answered an offer
 * (Phase 10A contract, version 1). There is deliberately no tenantId: the
 * tenant comes only from the verified service token. No public token, JTI or
 * salary is ever part of this body.
 */
public class OfferOutcomeRequest {

    @NotNull(message = "eventId is required")
    private UUID eventId;

    @NotBlank(message = "eventType is required")
    @Pattern(regexp = "OfferAccepted|OfferDeclined", message = "eventType must be OfferAccepted or OfferDeclined")
    private String eventType;

    @NotNull(message = "eventVersion is required")
    private Integer eventVersion;

    @NotNull(message = "offerId is required")
    private UUID offerId;

    @NotNull(message = "candidateId is required")
    private Integer candidateId;

    @NotNull(message = "jobId is required")
    private UUID jobId;

    @NotBlank(message = "outcome is required")
    @Pattern(regexp = "ACCEPTED|DECLINED", message = "outcome must be ACCEPTED or DECLINED")
    private String outcome;

    /** Optional; only meaningful for DECLINED. */
    @Size(max = 2000, message = "reason must be at most 2000 characters")
    private String reason;

    @NotBlank(message = "actorType is required")
    @Pattern(regexp = "CANDIDATE", message = "actorType must be CANDIDATE")
    private String actorType;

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

    public UUID getOfferId() {
        return offerId;
    }

    public void setOfferId(UUID offerId) {
        this.offerId = offerId;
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

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getActorType() {
        return actorType;
    }

    public void setActorType(String actorType) {
        this.actorType = actorType;
    }

    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(OffsetDateTime occurredAt) {
        this.occurredAt = occurredAt;
    }
}
