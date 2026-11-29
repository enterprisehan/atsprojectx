package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.exception.InterviewNotFoundException;
import com.handigital.talenthiring.interviewservice.repository.InterviewAttendeeRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Executes feedback database persistence in an isolated transaction (REQUIRES_NEW),
 * so no read or write here ever holds a transaction open around a remote call.
 */
@Component
public class InterviewFeedbackCoordinator {

    private final InterviewFeedbackRepository feedbackRepository;
    private final InterviewAttendeeRepository attendeeRepository;
    private final InterviewRepository interviewRepository;
    private final InterviewOutboxStore outboxStore;

    public InterviewFeedbackCoordinator(InterviewFeedbackRepository feedbackRepository,
                                        InterviewAttendeeRepository attendeeRepository,
                                        InterviewRepository interviewRepository,
                                        InterviewOutboxStore outboxStore) {
        this.feedbackRepository = feedbackRepository;
        this.attendeeRepository = attendeeRepository;
        this.interviewRepository = interviewRepository;
        this.outboxStore = outboxStore;
    }

    /**
     * Saves the scorecard and, the first time feedback arrives on an interview
     * whose round has a pipeline action, closes the panel and writes its event, all
     * in one transaction. Either all of that commits or none of it does. The round
     * and the event's fields are read here, inside the transaction. No remote call
     * happens: the relay delivers the event after commit.
     *
     * A new row reports NOT_APPLICABLE whoever submits it, so the response does not
     * reveal whether another panelist got there first. A row already SYNCHRONIZED
     * under the old direct sync keeps its value.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public InterviewFeedback persistFeedbackAndClosePanel(InterviewFeedback feedback, OffsetDateTime now) {
        Interview interview = interviewRepository.findByIdAndTenantId(feedback.getInterviewId(), feedback.getTenantId())
                .orElseThrow(() -> new InterviewNotFoundException(
                        "Interview " + feedback.getInterviewId() + " was not found."));

        String action = InterviewFeedbackService.determineFeedbackAction(interview.getRound());
        if (action != null) {
            outboxStore.closePanelAndEnqueue(interview, action, now);
        }
        if (!"SYNCHRONIZED".equals(feedback.getSyncStatus())) {
            feedback.markSyncStatus(null, "NOT_APPLICABLE");
        }
        return feedbackRepository.saveAndFlush(feedback);
    }

    /** @return true if this call bound the row; false if it already had a user ID or no longer matches */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean bindAttendee(UUID attendeeId, String tenantId, String email, Integer userId) {
        return attendeeRepository.bindUserId(attendeeId, tenantId, email, userId) == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<InterviewFeedback> findExisting(String tenantId, UUID interviewId, Integer authorUserId) {
        return feedbackRepository.findByTenantIdAndInterviewIdAndCreatorUserId(tenantId, interviewId, authorUserId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public List<InterviewFeedback> findAllForInterview(String tenantId, UUID interviewId) {
        return feedbackRepository.findAllByTenantIdAndInterviewIdOrderByCreatedAtAsc(tenantId, interviewId);
    }
}
