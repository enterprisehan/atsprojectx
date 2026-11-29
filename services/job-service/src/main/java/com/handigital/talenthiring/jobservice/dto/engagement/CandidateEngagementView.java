package com.handigital.talenthiring.jobservice.dto.engagement;

import java.time.LocalDate;
import java.util.List;

/**
 * What a candidate may see of a freelancer job's engagement (V19): scope,
 * deliverables, acceptance criteria, timeline and the engagement shape.
 * Deliberately absent: the budget and its unit, the payment basis, milestone
 * amounts / percentages and payment conditions, and option attributes —
 * internal commercial terms, consistent with CandidateJobView hiding the budget.
 */
public record CandidateEngagementView(
        Option pricingModel,
        Option engagementType,
        List<Option> availability,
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

    public record Option(String code, String label) {
    }

    public record Milestone(int sequence, String description, LocalDate targetDate) {
    }

    public static CandidateEngagementView from(EngagementResponse engagement) {
        if (engagement == null) {
            return null;
        }
        return new CandidateEngagementView(
                option(engagement.pricingModel()),
                option(engagement.engagementType()),
                engagement.availability().stream().map(CandidateEngagementView::option).toList(),
                engagement.expectedHoursPerWeek(),
                engagement.projectOverview(),
                engagement.projectScope(),
                engagement.deliverables(),
                engagement.acceptanceCriteria(),
                engagement.milestones().stream()
                        .map(m -> new Milestone(m.sequence(), m.description(), m.targetDate()))
                        .toList(),
                engagement.expectedStartDate(),
                engagement.expectedEndDate(),
                engagement.engagementOngoing(),
                engagement.timezoneOverlap(),
                engagement.availabilityNotes());
    }

    private static Option option(EngagementResponse.OptionRef ref) {
        return ref == null ? null : new Option(ref.code(), ref.label());
    }
}
