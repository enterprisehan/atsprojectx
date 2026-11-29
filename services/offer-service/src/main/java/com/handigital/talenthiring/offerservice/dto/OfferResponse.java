package com.handigital.talenthiring.offerservice.dto;

import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * An offer as the API returns it. Deliberately leaves out tenantId (always
 * the caller's own) and publicTokenJti (security data for the public link).
 */
public record OfferResponse(
        UUID id,
        UUID applicationId,
        Integer candidateId,
        UUID jobId,
        Integer creatorUserId,
        String createdByName,
        String candidateName,
        String jobTitle,
        EmploymentType employmentType,
        BigDecimal salary,
        String currency,
        OfferStatus status,
        OffsetDateTime expiresAt,
        OffsetDateTime acceptedAt,
        OffsetDateTime declinedAt,
        String declineReason,
        OffsetDateTime withdrawnAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public OfferResponse(
            UUID id,
            UUID applicationId,
            Integer candidateId,
            UUID jobId,
            Integer creatorUserId,
            String createdByName,
            String candidateName,
            String jobTitle,
            EmploymentType employmentType,
            BigDecimal salary,
            String currency,
            OfferStatus status,
            OffsetDateTime expiresAt,
            OffsetDateTime acceptedAt,
            OffsetDateTime declinedAt,
            OffsetDateTime withdrawnAt,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        this(
                id, applicationId, candidateId, jobId, creatorUserId, createdByName,
                candidateName, jobTitle, employmentType, salary, currency, status,
                expiresAt, acceptedAt, declinedAt, null, withdrawnAt, createdAt, updatedAt
        );
    }
}
