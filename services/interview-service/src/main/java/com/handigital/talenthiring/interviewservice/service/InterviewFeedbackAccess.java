package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewAttendee;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Who may write and read interview feedback (P1 step 3).
 *
 * Being on the panel only ever gives access to the caller's own feedback.
 * Reading everyone's needs a separate grant: see {@link #readsAllWithoutJobLookup}
 * and InterviewFeedbackService's assigned-hiring-manager check.
 */
final class InterviewFeedbackAccess {

    /**
     * Deliberately not {@link InterviewService#TENANT_WIDE_USER_TYPES}: that one
     * includes HIRING_MANAGER, and a hiring manager reads feedback only on
     * requisitions assigned to them.
     */
    static final Set<String> ALL_FEEDBACK_USER_TYPES = Set.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER");

    private InterviewFeedbackAccess() {
    }

    /** @param confirmedEmail see UnboundAttendeeConfirmation; null matches by stored user ID only */
    static boolean isAttendee(List<InterviewAttendee> attendees, AuthenticatedUser actor, String confirmedEmail) {
        return attendees.stream().anyMatch(attendee -> attendee.matches(actor.userId(), confirmedEmail));
    }

    static boolean readsAllWithoutJobLookup(Interview interview, AuthenticatedUser actor) {
        return actor.userId().equals(interview.getCreatorUserId())
                || (actor.userType() != null && ALL_FEEDBACK_USER_TYPES.contains(actor.userType()));
    }

    /**
     * The row behind an interview's hasFeedback / feedbackRecommendation /
     * feedbackSubmittedByUserId summary. The creator and the tenant-wide roles
     * get the latest row. Everyone else gets only their own, including an
     * assigned hiring manager, who reads the rest from GET /{id}/feedbacks: a
     * list must not depend on a Job Service call per requisition.
     *
     * @return null if there is nothing this caller may see
     */
    static InterviewFeedback summaryFor(Interview interview, Collection<InterviewFeedback> rows, AuthenticatedUser actor) {
        if (readsAllWithoutJobLookup(interview, actor)) {
            return rows.stream().max(Comparator.comparing(InterviewFeedback::getUpdatedAt)).orElse(null);
        }
        return rows.stream()
                .filter(row -> actor.userId().equals(row.getCreatorUserId()))
                .findFirst()
                .orElse(null);
    }
}
