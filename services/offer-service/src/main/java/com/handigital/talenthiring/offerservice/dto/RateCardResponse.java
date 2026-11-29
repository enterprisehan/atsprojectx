package com.handigital.talenthiring.offerservice.dto;

import com.handigital.talenthiring.offerservice.entity.BillingType;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A rate card as staff see it. {@code category} ("freelance" or "payroll") is
 * derived from the employment type; {@code binding} is true for the ACCEPTED
 * card, the one a hire handoff carries.
 */
public record RateCardResponse(
        UUID id,
        UUID offerId,
        UUID applicationId,
        Integer candidateId,
        UUID jobId,
        String role,
        String project,
        EmploymentType employmentType,
        String category,
        BillingType billingType,
        String currency,
        BigDecimal rate,
        LocalDate startDate,
        LocalDate endDate,
        Integer maxHours,
        String notes,
        RateCardStatus status,
        int version,
        boolean binding,
        Integer createdByUserId,
        String createdByName,
        OffsetDateTime sentAt,
        OffsetDateTime acceptedAt,
        String revisionNotes,
        String withdrawnReason,
        OffsetDateTime supersededAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        String publicReviewUrl,
        OffsetDateTime publicTokenExpiresAt
) {
    public RateCardResponse(
            UUID id, UUID offerId, UUID applicationId, Integer candidateId, UUID jobId,
            String role, String project, EmploymentType employmentType, String category,
            BillingType billingType, String currency, BigDecimal rate, LocalDate startDate,
            LocalDate endDate, Integer maxHours, String notes, RateCardStatus status,
            int version, boolean binding, Integer createdByUserId, String createdByName,
            OffsetDateTime sentAt, OffsetDateTime acceptedAt, String revisionNotes,
            String withdrawnReason, OffsetDateTime supersededAt, OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
        this(id, offerId, applicationId, candidateId, jobId, role, project, employmentType,
                category, billingType, currency, rate, startDate, endDate, maxHours, notes,
                status, version, binding, createdByUserId, createdByName, sentAt, acceptedAt,
                revisionNotes, withdrawnReason, supersededAt, createdAt, updatedAt, null, null);
    }

    public RateCardResponse withPublicLink(String reviewUrl, OffsetDateTime expiresAt) {
        return new RateCardResponse(
                id, offerId, applicationId, candidateId, jobId, role, project, employmentType,
                category, billingType, currency, rate, startDate, endDate, maxHours, notes,
                status, version, binding, createdByUserId, createdByName, sentAt, acceptedAt,
                revisionNotes, withdrawnReason, supersededAt, createdAt, updatedAt,
                reviewUrl, expiresAt);
    }
}
