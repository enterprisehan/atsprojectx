package com.handigital.talenthiring.applicationservice.service;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Centralized, deterministic projection from internal {@link ApplicationStatus}
 * to safe candidate-facing {@link CandidateApplicationStatus}.
 *
 * <p>Principles:
 * <ul>
 *   <li>The internal {@link ApplicationStatus} remains the source of truth for all workflows.</li>
 *   <li>Every internal status has an explicit candidate-facing mapping.</li>
 *   <li>Unknown, blank, or null internal status fails safely to {@link CandidateApplicationStatus#UNDER_REVIEW}.</li>
 *   <li>No internal rejection reason, interviewer notes, or workflow details leak to candidates.</li>
 * </ul>
 */
public final class CandidateStatusMapper {

    private static final Map<ApplicationStatus, CandidateApplicationStatus> MAPPING;

    static {
        Map<ApplicationStatus, CandidateApplicationStatus> map = new EnumMap<>(ApplicationStatus.class);

        // 1. Initial Screening & Review Flow
        map.put(ApplicationStatus.SCREENING, CandidateApplicationStatus.UNDER_REVIEW);
        map.put(ApplicationStatus.HIRING_MANAGER_REVIEW, CandidateApplicationStatus.UNDER_REVIEW);
        map.put(ApplicationStatus.HOLD, CandidateApplicationStatus.UNDER_REVIEW);
        map.put(ApplicationStatus.CANDIDATE_HOLD, CandidateApplicationStatus.UNDER_REVIEW);

        // 2. Screening Selected & Candidate Action Required Flow
        map.put(ApplicationStatus.SCREENING_SELECTED, CandidateApplicationStatus.SHORTLISTED);
        map.put(ApplicationStatus.JD_CONFIRMED, CandidateApplicationStatus.SHORTLISTED);
        map.put(ApplicationStatus.INTERVIEW_READY, CandidateApplicationStatus.SHORTLISTED);
        map.put(ApplicationStatus.JD_SHARED, CandidateApplicationStatus.ACTION_REQUIRED);
        map.put(ApplicationStatus.RATE_CARD_SENT, CandidateApplicationStatus.ACTION_REQUIRED);

        // 3. Interview Flow (L1, L2, Reschedules)
        map.put(ApplicationStatus.L1_SCHEDULE, CandidateApplicationStatus.INTERVIEW);
        map.put(ApplicationStatus.L1_FEEDBACK, CandidateApplicationStatus.INTERVIEW);
        map.put(ApplicationStatus.L1_SELECTED, CandidateApplicationStatus.INTERVIEW);
        map.put(ApplicationStatus.L2_SCHEDULE, CandidateApplicationStatus.INTERVIEW);
        map.put(ApplicationStatus.L2_FEEDBACK, CandidateApplicationStatus.INTERVIEW);
        map.put(ApplicationStatus.L2_SELECTED, CandidateApplicationStatus.INTERVIEW);
        map.put(ApplicationStatus.CANDIDATE_RESCHEDULE, CandidateApplicationStatus.INTERVIEW);
        map.put(ApplicationStatus.PANEL_RESCHEDULE, CandidateApplicationStatus.INTERVIEW);

        // 4. Final HR / Managerial Rounds
        map.put(ApplicationStatus.HR_ROUND, CandidateApplicationStatus.FINAL_REVIEW);
        map.put(ApplicationStatus.MANAGERIAL_ROUND, CandidateApplicationStatus.FINAL_REVIEW);

        // 5. Negotiation & Selection
        map.put(ApplicationStatus.NEGOTIATION, CandidateApplicationStatus.OFFER_DISCUSSION);
        map.put(ApplicationStatus.SELECTED, CandidateApplicationStatus.SELECTED);

        // 6. Offer Accepted & Handoff / Onboarding
        map.put(ApplicationStatus.OFFER_ACCEPTED, CandidateApplicationStatus.OFFER_ACCEPTED);
        map.put(ApplicationStatus.RATE_CARD_ACCEPTED, CandidateApplicationStatus.OFFER_ACCEPTED);
        map.put(ApplicationStatus.ON_BOARDED, CandidateApplicationStatus.OFFER_ACCEPTED);
        map.put(ApplicationStatus.MOVED_TO_HRMS, CandidateApplicationStatus.OFFER_ACCEPTED);
        map.put(ApplicationStatus.MOVED_TO_FREELANCER, CandidateApplicationStatus.OFFER_ACCEPTED);

        // 7. Generic Safe Rejection (Not Selected)
        map.put(ApplicationStatus.SCREEN_REJECTED, CandidateApplicationStatus.NOT_SELECTED);
        map.put(ApplicationStatus.L1_REJECTED, CandidateApplicationStatus.NOT_SELECTED);
        map.put(ApplicationStatus.L2_REJECTED, CandidateApplicationStatus.NOT_SELECTED);
        map.put(ApplicationStatus.OFFER_REJECTED, CandidateApplicationStatus.NOT_SELECTED);

        // 8. Application Closed (Candidate declined, withdrew, dropped, duplicate, no-show)
        map.put(ApplicationStatus.JD_DECLINED, CandidateApplicationStatus.APPLICATION_CLOSED);
        map.put(ApplicationStatus.OFFER_DECLINED, CandidateApplicationStatus.APPLICATION_CLOSED);
        map.put(ApplicationStatus.OFFERED_DECLINED, CandidateApplicationStatus.APPLICATION_CLOSED);
        map.put(ApplicationStatus.NO_SHOW, CandidateApplicationStatus.APPLICATION_CLOSED);
        map.put(ApplicationStatus.CANDIDATE_NO_SHOW, CandidateApplicationStatus.APPLICATION_CLOSED);
        map.put(ApplicationStatus.DROP, CandidateApplicationStatus.APPLICATION_CLOSED);
        map.put(ApplicationStatus.DUPLICATE, CandidateApplicationStatus.APPLICATION_CLOSED);

        MAPPING = Collections.unmodifiableMap(map);
    }

    private CandidateStatusMapper() {
        // Utility class
    }

    /**
     * Projects an internal {@link ApplicationStatus} to a candidate-facing status.
     * Fails safely to {@link CandidateApplicationStatus#UNDER_REVIEW} if null or unmapped.
     */
    public static CandidateApplicationStatus toCandidateStatus(ApplicationStatus internalStatus) {
        if (internalStatus == null) {
            return CandidateApplicationStatus.UNDER_REVIEW;
        }
        CandidateApplicationStatus mapped = MAPPING.get(internalStatus);
        return mapped != null ? mapped : CandidateApplicationStatus.UNDER_REVIEW;
    }

    /**
     * Projects a status string to a candidate-facing status.
     * Accepts both internal statuses (mapping them) and candidate statuses (idempotent),
     * failing safely to {@link CandidateApplicationStatus#UNDER_REVIEW} if null, blank, or unknown.
     */
    public static CandidateApplicationStatus toCandidateStatus(String statusStr) {
        if (statusStr == null || statusStr.isBlank()) {
            return CandidateApplicationStatus.UNDER_REVIEW;
        }
        String trimmed = statusStr.trim();

        // 1. If it is already a valid CandidateApplicationStatus name, preserve it idempotently
        for (CandidateApplicationStatus candidateStatus : CandidateApplicationStatus.values()) {
            if (candidateStatus.name().equalsIgnoreCase(trimmed)) {
                return candidateStatus;
            }
        }

        // 2. Map from internal ApplicationStatus
        try {
            ApplicationStatus internalStatus = ApplicationStatus.valueOf(trimmed);
            return toCandidateStatus(internalStatus);
        } catch (IllegalArgumentException ex) {
            // Unrecognized status string fails safely to UNDER_REVIEW
            return CandidateApplicationStatus.UNDER_REVIEW;
        }
    }

    /**
     * Returns an unmodifiable copy of all mapped internal statuses.
     */
    public static Map<ApplicationStatus, CandidateApplicationStatus> getAllMappings() {
        return MAPPING;
    }
}
