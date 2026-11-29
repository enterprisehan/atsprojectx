package com.handigital.talenthiring.applicationservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Offer Service's notification of a rate-card milestone (Batch 3, version 1).
 * As with OfferOutcomeRequest there is no tenantId: the tenant comes only from
 * the verified service token. The commercial terms (rate, currency, notes)
 * are deliberately not part of this body.
 */
public class HiringOutcomeRequest {

    @NotNull(message = "eventId is required")
    private UUID eventId;

    @NotBlank(message = "eventType is required")
    @Pattern(regexp = "RateCardSent|RateCardAccepted", message = "eventType must be RateCardSent or RateCardAccepted")
    private String eventType;

    @NotNull(message = "eventVersion is required")
    private Integer eventVersion;

    /** The offer a legacy card was raised under; null for a freelancer card raised on the application. */
    private UUID offerId;

    @NotNull(message = "rateCardId is required")
    private UUID rateCardId;

    @NotNull(message = "cardVersion is required")
    @Positive(message = "cardVersion must be 1 or more")
    private Integer cardVersion;

    @NotNull(message = "candidateId is required")
    private Integer candidateId;

    @NotNull(message = "jobId is required")
    private UUID jobId;

    /** STAFF for RateCardSent; CANDIDATE for RateCardAccepted (staff record the candidate's answer). */
    @NotBlank(message = "actorType is required")
    @Pattern(regexp = "STAFF|CANDIDATE", message = "actorType must be STAFF or CANDIDATE")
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

    public UUID getRateCardId() {
        return rateCardId;
    }

    public void setRateCardId(UUID rateCardId) {
        this.rateCardId = rateCardId;
    }

    public Integer getCardVersion() {
        return cardVersion;
    }

    public void setCardVersion(Integer cardVersion) {
        this.cardVersion = cardVersion;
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
