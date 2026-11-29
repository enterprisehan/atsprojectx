package com.handigital.talenthiring.jobservice.dto.engagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Staff view of a freelancer job's engagement (V19). Options are returned as
 * {code, label, active, attributes}: an option deactivated after the job was
 * saved still shows, flagged inactive.
 */
public record EngagementResponse(
        OptionRef pricingModel,
        OptionRef paymentBasis,
        OptionRef engagementType,
        List<OptionRef> availability,
        UnitRef budgetUnit,
        Integer expectedHoursPerWeek,
        String projectOverview,
        String projectScope,
        List<String> deliverables,
        List<String> acceptanceCriteria,
        List<Milestone> milestones,
        LocalDate expectedStartDate,
        LocalDate expectedEndDate,
        Boolean engagementOngoing,
        String timezoneOverlap,
        String availabilityNotes
) {

    public record OptionRef(String code, String label, boolean active, Map<String, Object> attributes) {
    }

    /** The budget unit code stored on the job, with its label from the category's attribute schema. */
    public record UnitRef(String code, String label) {
    }

    public record Milestone(int sequence, String description, LocalDate targetDate, BigDecimal amount,
                            BigDecimal percentage, String paymentConditions) {
    }
}
