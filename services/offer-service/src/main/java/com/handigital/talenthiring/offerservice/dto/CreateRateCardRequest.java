package com.handigital.talenthiring.offerservice.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Raises a DRAFT rate card. Exactly one of:
 * <ul>
 *   <li>{@code applicationId} — the freelancer hiring flow: the application's job
 *       must be FREELANCER, and no offer is involved; candidateId and jobId come
 *       from application-service.</li>
 *   <li>{@code offerId} — the legacy flow, under an ACCEPTED offer; candidateId,
 *       applicationId and jobId come from the offer.</li>
 * </ul>
 * candidateId may be sent as a cross-check in either case.
 */
public record CreateRateCardRequest(
        UUID offerId,

        UUID applicationId,

        /** Optional cross-check: must equal the offer's or application's candidate. */
        Integer candidateId,

        /** Optional: defaults to the offer's (or FREELANCER, for a direct card) type, and must match it when given. */
        String employmentType,

        @NotBlank(message = "billingType is required")
        String billingType,

        /** Optional: defaults to the offer's currency. ISO 4217 alphabetic code. */
        @Pattern(regexp = "^[A-Za-z]{3}$", message = "currency must be a 3-letter ISO 4217 code")
        String currency,

        @NotNull(message = "rate is required")
        @DecimalMin(value = "0", inclusive = false, message = "rate must be greater than 0")
        @Digits(integer = 10, fraction = 2, message = "rate must have at most 10 digits and 2 decimal places")
        BigDecimal rate,

        @Positive(message = "maxHours must be 1 or more")
        Integer maxHours,

        @Size(max = 150, message = "role must be at most 150 characters")
        String role,

        @Size(max = 150, message = "project must be at most 150 characters")
        String project,

        LocalDate startDate,

        LocalDate endDate,

        @Size(max = 4000, message = "notes must be at most 4000 characters")
        String notes
) {
}
