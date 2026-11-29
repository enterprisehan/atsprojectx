package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.dto.HiringOutcomeRequest;
import com.handigital.talenthiring.applicationservice.dto.HiringOutcomeResponse;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationStatusHistory;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.exception.HiringOutcomeConflictException;
import com.handigital.talenthiring.applicationservice.exception.ServiceTokenBindingException;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationStatusHistoryRepository;
import com.handigital.talenthiring.applicationservice.security.ServicePrincipal;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.Action;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.TransitionRule;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Applies Offer Service's rate-card milestones on the internal boundary
 * (migration plan Batch 3):
 *   RateCardSent     OFFER_ACCEPTED → RATE_CARD_SENT      (system-only ratecard.send)
 *                    SELECTED | NEGOTIATION → RATE_CARD_SENT (freelancer card, no offer)
 *   RateCardAccepted RATE_CARD_SENT → RATE_CARD_ACCEPTED  (system-only ratecard.accept)
 *
 * Revision requests and withdrawals are not milestones: the application stays
 * at RATE_CARD_SENT, as in the Python reference.
 *
 * Idempotency, under the application's row lock:
 * - the same eventId again is a replay → alreadyApplied, no new history row;
 * - an eventId already recorded for another application, or for the other
 *   milestone, is refused (409 EVENT_ID_CONFLICT);
 * - a milestone the application has already reached or passed → alreadyApplied.
 *   The pipeline never moves backwards, so a late RateCardSent after the
 *   acceptance changes nothing.
 * An acceptance before its send has been applied is 409 RATE_CARD_NOT_SENT,
 * which Offer Service retries rather than discards.
 */
@Service
public class HiringOutcomeService {

    static final int SUPPORTED_EVENT_VERSION = 1;
    static final String RATE_CARD_SENT_EVENT = "RateCardSent";
    static final String RATE_CARD_ACCEPTED_EVENT = "RateCardAccepted";

    /** Who each milestone is attributed to in the status history. */
    static final String STAFF_ACTOR_ROLE = "staff";
    static final String CANDIDATE_ACTOR_ROLE = "candidate";

    private static final Map<String, String> ACTOR_FOR_EVENT =
            Map.of(RATE_CARD_SENT_EVENT, "STAFF", RATE_CARD_ACCEPTED_EVENT, "CANDIDATE");

    /** At or past RATE_CARD_SENT: a RateCardSent changes nothing. */
    private static final Set<ApplicationStatus> SENT_OR_LATER = EnumSet.of(
            ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED,
            ApplicationStatus.ON_BOARDED, ApplicationStatus.MOVED_TO_HRMS, ApplicationStatus.MOVED_TO_FREELANCER);

    /** At or past RATE_CARD_ACCEPTED: a RateCardAccepted changes nothing. */
    private static final Set<ApplicationStatus> ACCEPTED_OR_LATER = EnumSet.of(
            ApplicationStatus.RATE_CARD_ACCEPTED,
            ApplicationStatus.ON_BOARDED, ApplicationStatus.MOVED_TO_HRMS, ApplicationStatus.MOVED_TO_FREELANCER);

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusHistoryRepository historyRepository;
    private final ApplicationService applicationService;

    public HiringOutcomeService(ApplicationRepository applicationRepository,
                                ApplicationStatusHistoryRepository historyRepository,
                                ApplicationService applicationService) {
        this.applicationRepository = applicationRepository;
        this.historyRepository = historyRepository;
        this.applicationService = applicationService;
    }

    @Transactional
    public HiringOutcomeResponse receive(ServicePrincipal caller, UUID applicationId, HiringOutcomeRequest request) {
        // The token is bound to exactly one application and one event.
        if (!caller.applicationId().equals(applicationId)) {
            throw new ServiceTokenBindingException("The service token is not valid for this application.");
        }
        if (!caller.eventId().equals(request.getEventId())) {
            throw new ServiceTokenBindingException("The service token is not valid for this event.");
        }
        if (request.getEventVersion() != SUPPORTED_EVENT_VERSION) {
            throw new IllegalArgumentException("Unsupported eventVersion " + request.getEventVersion());
        }
        if (!request.getActorType().equals(ACTOR_FOR_EVENT.get(request.getEventType()))) {
            throw new IllegalArgumentException("eventType " + request.getEventType()
                    + " does not match actorType " + request.getActorType());
        }
        boolean accepted = RATE_CARD_ACCEPTED_EVENT.equals(request.getEventType());
        Action action = accepted ? Action.RATE_CARD_ACCEPT : Action.RATE_CARD_SEND;

        // Tenant only from the verified token; another tenant's application is
        // indistinguishable from a missing one. Locked before any decision.
        Application application = applicationRepository
                .findByIdAndTenantIdForUpdate(applicationId, caller.tenantId())
                .orElseThrow(() -> new ApplicationNotFoundException("Application not found"));

        if (!application.getCandidateId().equals(request.getCandidateId())
                || !application.getJobId().equals(request.getJobId())) {
            throw new HiringOutcomeConflictException(HiringOutcomeConflictException.HIRING_OUTCOME_CONFLICT,
                    "The rate card's candidate or job does not match this application.");
        }

        ApplicationStatus current = parse(application.getStatus());
        String eventId = request.getEventId().toString();

        // Exact replay of an event this application already recorded.
        Optional<ApplicationStatusHistory> recorded = historyRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(caller.tenantId(), applicationId)
                .stream()
                .filter(row -> eventId.equals(row.getCorrelationId()))
                .findFirst();
        if (recorded.isPresent()) {
            if (!action.getValue().equals(recorded.get().getAction())) {
                throw new HiringOutcomeConflictException(HiringOutcomeConflictException.EVENT_ID_CONFLICT,
                        "eventId " + eventId + " already recorded a different event on this application.");
            }
            return HiringOutcomeResponse.alreadyApplied(current);
        }
        if (historyRepository.existsByTenantIdAndCorrelationIdAndApplicationIdNot(
                caller.tenantId(), eventId, applicationId)) {
            throw new HiringOutcomeConflictException(HiringOutcomeConflictException.EVENT_ID_CONFLICT,
                    "eventId " + eventId + " already recorded an event on another application.");
        }

        // Already at or past this milestone: never move backwards.
        if (current != null && (accepted ? ACCEPTED_OR_LATER : SENT_OR_LATER).contains(current)) {
            return HiringOutcomeResponse.alreadyApplied(current);
        }

        Optional<TransitionRule> rule = ApplicationStatusTransition.findSystemRule(current, action);
        if (rule.isEmpty()) {
            if (accepted && (current == ApplicationStatus.OFFER_ACCEPTED
                    || current == ApplicationStatus.SELECTED || current == ApplicationStatus.NEGOTIATION)) {
                throw new HiringOutcomeConflictException(HiringOutcomeConflictException.RATE_CARD_NOT_SENT,
                        "The rate card's send has not been applied to this application yet.");
            }
            throw new HiringOutcomeConflictException(HiringOutcomeConflictException.APPLICATION_NOT_IN_RATE_CARD_STAGE,
                    "The application is " + application.getStatus() + ", not at the rate-card stage.");
        }

        Application saved = applicationService.applySystemTransition(application, rule.get(), null,
                accepted ? CANDIDATE_ACTOR_ROLE : STAFF_ACTOR_ROLE, eventId);
        return HiringOutcomeResponse.applied(ApplicationStatus.valueOf(saved.getStatus()));
    }

    private static ApplicationStatus parse(String status) {
        try {
            return ApplicationStatus.valueOf(status);
        } catch (IllegalArgumentException | NullPointerException exception) {
            // An unknown legacy value is simply not at the rate-card stage.
            return null;
        }
    }
}
