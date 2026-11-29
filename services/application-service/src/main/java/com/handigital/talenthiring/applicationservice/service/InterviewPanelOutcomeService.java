package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.dto.InterviewPanelOutcomeRequest;
import com.handigital.talenthiring.applicationservice.dto.InterviewPanelOutcomeResponse;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationStatusHistory;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.exception.InterviewPanelOutcomeConflictException;
import com.handigital.talenthiring.applicationservice.exception.ServiceTokenBindingException;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationStatusHistoryRepository;
import com.handigital.talenthiring.applicationservice.security.ServicePrincipal;
import com.handigital.talenthiring.applicationservice.security.ServiceTokenVerifier;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.Action;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.TransitionRule;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Applies Interview Service's closed panels on the internal boundary (P1 Part B):
 *   l1.feedback  L1_SCHEDULE, CANDIDATE_RESCHEDULE, PANEL_RESCHEDULE → L1_FEEDBACK
 *   l2.feedback  L2_SCHEDULE → L2_FEEDBACK
 *
 * Under the application's row lock, in this order:
 * - this eventId is already recorded here: a replay, nothing changes;
 * - this eventId is recorded for another application or action: refused (409 EVENT_ID_CONFLICT);
 * - the application is at the action's target: nothing changes;
 * - the action applies from the current status: applied, with the eventId as
 *   the history correlation_id;
 * - the application has taken this action before and moved on: nothing changes,
 *   so the pipeline never moves backwards;
 * - anything else is 409 APPLICATION_NOT_IN_INTERVIEW_STAGE, which Interview
 *   Service retries: an application on hold may yet come back.
 *
 * The source status is checked before the history, so a second L1 interview on
 * an application rescheduled back to L1_SCHEDULE still advances it. The one
 * exception is a reschedule status, which does not say which round it belongs
 * to: l1.feedback does not apply to the reschedule of a stage later than L1.
 */
@Service
public class InterviewPanelOutcomeService {

    static final int SUPPORTED_EVENT_VERSION = 1;
    static final String SYSTEM_ACTOR_ROLE = "system";

    private static final Set<String> RESCHEDULE_STATUSES = Set.of(
            ApplicationStatus.CANDIDATE_RESCHEDULE.name(),
            ApplicationStatus.PANEL_RESCHEDULE.name());
    /** Every status later than L1 that a reschedule status can be entered from. */
    private static final Set<String> LATER_THAN_L1 = Set.of(
            ApplicationStatus.L2_SCHEDULE.name(),
            ApplicationStatus.L2_FEEDBACK.name(),
            ApplicationStatus.HR_ROUND.name(),
            ApplicationStatus.MANAGERIAL_ROUND.name());

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusHistoryRepository historyRepository;
    private final ApplicationService applicationService;

    public InterviewPanelOutcomeService(ApplicationRepository applicationRepository,
                                        ApplicationStatusHistoryRepository historyRepository,
                                        ApplicationService applicationService) {
        this.applicationRepository = applicationRepository;
        this.historyRepository = historyRepository;
        this.applicationService = applicationService;
    }

    @Transactional
    public InterviewPanelOutcomeResponse receive(ServicePrincipal caller, UUID applicationId,
                                                 InterviewPanelOutcomeRequest request) {
        // The token is bound to exactly one service, application and event.
        if (!ServiceTokenVerifier.INTERVIEW_SERVICE_ISSUER.equals(caller.serviceName())) {
            throw new ServiceTokenBindingException("This service may not report interview panels.");
        }
        if (!caller.applicationId().equals(applicationId)) {
            throw new ServiceTokenBindingException("The service token is not valid for this application.");
        }
        if (!caller.eventId().equals(request.getEventId())) {
            throw new ServiceTokenBindingException("The service token is not valid for this event.");
        }
        if (!applicationId.equals(request.getApplicationId())) {
            throw new IllegalArgumentException("applicationId does not match the request path");
        }
        if (request.getEventVersion() != SUPPORTED_EVENT_VERSION) {
            throw new IllegalArgumentException("Unsupported eventVersion " + request.getEventVersion());
        }
        Action action = Action.fromValue(request.getAction())
                .filter(parsed -> parsed == Action.L1_FEEDBACK || parsed == Action.L2_FEEDBACK)
                .orElseThrow(() -> new IllegalArgumentException("Unsupported action " + request.getAction()));

        // Tenant only from the verified token; another tenant's application is
        // indistinguishable from a missing one. Locked before any decision.
        Application application = applicationRepository
                .findByIdAndTenantIdForUpdate(applicationId, caller.tenantId())
                .orElseThrow(() -> new ApplicationNotFoundException("Application not found"));

        if (!application.getCandidateId().equals(request.getCandidateId())
                || !application.getJobId().equals(request.getJobId())) {
            throw new InterviewPanelOutcomeConflictException(InterviewPanelOutcomeConflictException.PANEL_OUTCOME_CONFLICT,
                    "The interview's candidate or job does not match this application.");
        }

        ApplicationStatus current = parse(application.getStatus());
        UUID eventId = request.getEventId();
        List<ApplicationStatusHistory> history = historyRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(caller.tenantId(), applicationId);

        Optional<ApplicationStatusHistory> recorded = history.stream()
                .filter(row -> eventId.toString().equals(row.getCorrelationId()))
                .findFirst();
        if (recorded.isPresent()) {
            if (!action.getValue().equals(recorded.get().getAction())) {
                throw new InterviewPanelOutcomeConflictException(InterviewPanelOutcomeConflictException.EVENT_ID_CONFLICT,
                        "eventId " + eventId + " already recorded a different action on this application.");
            }
            return InterviewPanelOutcomeResponse.replayed(eventId, applicationId, current);
        }
        if (historyRepository.existsByTenantIdAndCorrelationIdAndApplicationIdNot(
                caller.tenantId(), eventId.toString(), applicationId)) {
            throw new InterviewPanelOutcomeConflictException(InterviewPanelOutcomeConflictException.EVENT_ID_CONFLICT,
                    "eventId " + eventId + " already recorded an event on another application.");
        }

        ApplicationStatus target = action == Action.L1_FEEDBACK
                ? ApplicationStatus.L1_FEEDBACK : ApplicationStatus.L2_FEEDBACK;
        if (current == target) {
            return InterviewPanelOutcomeResponse.satisfiedOtherwise(eventId, applicationId, current);
        }

        Optional<TransitionRule> rule = ApplicationStatusTransition.findSystemRule(current, action);
        if (rule.isPresent() && !isRescheduleOfALaterStage(action, application.getStatus(), history)) {
            Application saved = applicationService.applySystemTransition(
                    application, rule.get(), null, SYSTEM_ACTOR_ROLE, eventId.toString());
            return InterviewPanelOutcomeResponse.applied(eventId, applicationId,
                    ApplicationStatus.valueOf(saved.getStatus()));
        }

        if (history.stream().anyMatch(row -> action.getValue().equals(row.getAction()))) {
            return InterviewPanelOutcomeResponse.satisfiedOtherwise(eventId, applicationId, current);
        }

        throw new InterviewPanelOutcomeConflictException(
                InterviewPanelOutcomeConflictException.APPLICATION_NOT_IN_INTERVIEW_STAGE,
                "The application is " + application.getStatus() + ", not where " + action.getValue() + " starts from.");
    }

    /**
     * Whether l1.feedback would take this application back from the reschedule of
     * a later stage. The source is the from_status of the newest row that entered
     * a reschedule status from anything else, so older visits, such as those before
     * a hold and resume, do not count. A null from_status or no such row names no
     * later stage, so the rule applies as before.
     *
     * Rows with one created_at have no reliable order, so they are read together:
     * if they disagree the source is unknown, and the event is refused (409, which
     * retries) rather than decided by a guess.
     */
    private static boolean isRescheduleOfALaterStage(Action action, String current,
                                                     List<ApplicationStatusHistory> history) {
        if (action != Action.L1_FEEDBACK || !RESCHEDULE_STATUSES.contains(current)) {
            return false;
        }
        boolean laterStage = false;
        boolean otherSource = false;
        OffsetDateTime enteredAt = null;
        for (int i = history.size() - 1; i >= 0; i--) {
            ApplicationStatusHistory row = history.get(i);
            String from = row.getFromStatus();
            if (!RESCHEDULE_STATUSES.contains(row.getToStatus())
                    || (from != null && RESCHEDULE_STATUSES.contains(from))) {
                continue;
            }
            if (enteredAt != null && !enteredAt.isEqual(row.getCreatedAt())) {
                break;
            }
            enteredAt = row.getCreatedAt();
            if (from != null && LATER_THAN_L1.contains(from)) {
                laterStage = true;
            } else {
                otherSource = true;
            }
        }
        if (laterStage && otherSource) {
            throw new InterviewPanelOutcomeConflictException(
                    InterviewPanelOutcomeConflictException.APPLICATION_NOT_IN_INTERVIEW_STAGE,
                    "The history does not show which stage this " + current + " was entered from.");
        }
        return laterStage;
    }

    private static ApplicationStatus parse(String status) {
        try {
            return ApplicationStatus.valueOf(status);
        } catch (IllegalArgumentException | NullPointerException exception) {
            // An unknown legacy value is simply not at an interview stage.
            return null;
        }
    }
}
