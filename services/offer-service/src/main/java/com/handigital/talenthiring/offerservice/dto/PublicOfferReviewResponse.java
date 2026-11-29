package com.handigital.talenthiring.offerservice.dto;

import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * What the candidate sees on the public offer page — and nothing else. No
 * offer/application/candidate/job IDs, tenant, creator or token data: the
 * token in the link is the only handle the candidate needs.
 *
 * {@code expired} is read from expiresAt (there is no EXPIRED status);
 * {@code actionable} is true only while the offer can still be accepted or
 * declined.
 */
public record PublicOfferReviewResponse(
        String candidateName,
        String jobTitle,
        EmploymentType employmentType,
        BigDecimal salary,
        String currency,
        OfferStatus status,
        OffsetDateTime expiresAt,
        boolean expired,
        boolean actionable,
        OffsetDateTime acceptedAt,
        OffsetDateTime declinedAt,
        OffsetDateTime createdAt
) {
}
