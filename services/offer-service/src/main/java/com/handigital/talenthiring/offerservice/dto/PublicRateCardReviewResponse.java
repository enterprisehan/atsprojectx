package com.handigital.talenthiring.offerservice.dto;

import com.handigital.talenthiring.offerservice.entity.BillingType;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Sanitized candidate-facing rate card review response. Exposes only agreed commercial
 * terms and status. Internal tenant, candidate, user and outbox IDs are deliberately omitted.
 */
public record PublicRateCardReviewResponse(
        String role,
        String project,
        EmploymentType employmentType,
        BillingType billingType,
        String currency,
        BigDecimal rate,
        LocalDate startDate,
        LocalDate endDate,
        Integer maxHours,
        String notes,
        RateCardStatus status,
        int version,
        OffsetDateTime expiresAt,
        boolean expired,
        boolean actionable,
        OffsetDateTime acceptedAt,
        String revisionNotes,
        String withdrawnReason,
        OffsetDateTime createdAt
) {
}

