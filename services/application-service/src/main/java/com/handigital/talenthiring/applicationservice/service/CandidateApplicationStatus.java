package com.handigital.talenthiring.applicationservice.service;

/**
 * Safe, candidate-facing application status model.
 *
 * Hides internal workflow specifics, interviewer names/round IDs, recruiter
 * reasoning, and sensitive operational hold/drop codes from the candidate.
 */
public enum CandidateApplicationStatus {

    UNDER_REVIEW("Under Review"),
    SHORTLISTED("Shortlisted"),
    ACTION_REQUIRED("Action Required"),
    INTERVIEW("Interview"),
    FINAL_REVIEW("Final Review"),
    OFFER_DISCUSSION("Offer Discussion"),
    SELECTED("Selected"),
    OFFER_ACCEPTED("Offer Accepted"),
    APPLICATION_CLOSED("Application Closed"),
    NOT_SELECTED("Not Selected");

    private final String label;

    CandidateApplicationStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
