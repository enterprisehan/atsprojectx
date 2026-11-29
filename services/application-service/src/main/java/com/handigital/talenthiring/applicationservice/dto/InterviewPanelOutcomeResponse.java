package com.handigital.talenthiring.applicationservice.dto;

import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;

import java.util.UUID;

/**
 * Answer to Interview Service's panel-outcome delivery. {@code eventId} and
 * {@code applicationId} echo the event this answer is about; the sender checks
 * them before believing it.
 *
 * {@code applied}: this call moved the application. {@code alreadyApplied}:
 * nothing changed and nothing will. {@code appliedByThisEvent} says whether this
 * exact event ID is the one the application records: true when it was applied
 * now or on an earlier delivery, false when the application got there some other
 * way (a staff move during rollout, another interview's event).
 */
public record InterviewPanelOutcomeResponse(
        boolean applied,
        boolean alreadyApplied,
        boolean appliedByThisEvent,
        UUID eventId,
        UUID applicationId,
        ApplicationStatus applicationStatus
) {

    public static InterviewPanelOutcomeResponse applied(UUID eventId, UUID applicationId, ApplicationStatus status) {
        return new InterviewPanelOutcomeResponse(true, false, true, eventId, applicationId, status);
    }

    public static InterviewPanelOutcomeResponse replayed(UUID eventId, UUID applicationId, ApplicationStatus status) {
        return new InterviewPanelOutcomeResponse(false, true, true, eventId, applicationId, status);
    }

    public static InterviewPanelOutcomeResponse satisfiedOtherwise(UUID eventId, UUID applicationId,
                                                                   ApplicationStatus status) {
        return new InterviewPanelOutcomeResponse(false, true, false, eventId, applicationId, status);
    }
}
