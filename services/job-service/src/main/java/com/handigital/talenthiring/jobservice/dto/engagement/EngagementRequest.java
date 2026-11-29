package com.handigital.talenthiring.jobservice.dto.engagement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Freelancer engagement details on a job create / update (V19). Only valid for a
 * FREELANCER job. Business options are sent as their immutable codes
 * (GET /api/v1/jobs/options); which fields are required depends on the selected
 * options' configured attributes, so that is checked by JobEngagementService.
 */
public record EngagementRequest(
        @Size(max = 50) String pricingModel,
        @Size(max = 50) String paymentBasis,
        @Size(max = 50) String engagementType,
        @Size(max = 20) List<@NotBlank @Size(max = 50) String> availability,
        @Min(1) @Max(80) Integer expectedHoursPerWeek,
        @Size(max = 20000) String projectOverview,
        @Size(max = 20000) String projectScope,
        @Size(max = 50) List<@NotBlank @Size(max = 2000) String> deliverables,
        @Size(max = 50) List<@NotBlank @Size(max = 2000) String> acceptanceCriteria,
        @Size(max = 50) List<@Valid Milestone> milestones,
        LocalDate expectedStartDate,
        LocalDate expectedEndDate,
        Boolean engagementOngoing,
        @Size(max = 200) String timezoneOverlap,
        @Size(max = 500) String availabilityNotes
) {

    public record Milestone(
            @NotBlank @Size(max = 1000) String description,
            LocalDate targetDate,
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2) BigDecimal amount,
            @DecimalMin(value = "0", inclusive = false) @DecimalMax("100") @Digits(integer = 3, fraction = 2)
            BigDecimal percentage,
            @Size(max = 1000) String paymentConditions
    ) {
    }

    public List<String> availabilityOrEmpty() {
        return availability == null ? List.of() : availability;
    }

    public List<String> deliverablesOrEmpty() {
        return deliverables == null ? List.of() : deliverables;
    }

    public List<String> acceptanceCriteriaOrEmpty() {
        return acceptanceCriteria == null ? List.of() : acceptanceCriteria;
    }

    public List<Milestone> milestonesOrEmpty() {
        return milestones == null ? List.of() : milestones;
    }
}
