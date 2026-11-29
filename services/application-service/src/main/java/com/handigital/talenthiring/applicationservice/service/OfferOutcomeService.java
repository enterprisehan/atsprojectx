package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.dto.OfferOutcomeRequest;
import com.handigital.talenthiring.applicationservice.dto.OfferOutcomeResponse;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.exception.OfferOutcomeConflictException;
import com.handigital.talenthiring.applicationservice.exception.ServiceTokenBindingException;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.security.ServicePrincipal;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.Action;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.TransitionRule;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Applies Offer Service's offer outcomes on the internal boundary.
 *
 * Offer Service owns the offer lifecycle; this keeps the pipeline in step:
 *   ACCEPTED → OFFER_ACCEPTED  (system-only offer.accept)
 *   DECLINED → OFFER_DECLINED  (the existing offer.decline rule)
 * Only SELECTED and NEGOTIATION can take a new outcome.
 *
 * Idempotency is state-based under a row lock. Offer Service allows one
 * PENDING offer per application and its outcomes are terminal, so "the
 * application already holds this outcome" is the whole answer for a repeat
 * delivery, whatever its eventId; the eventId is recorded as the history
 * correlation_id for traceability. A different outcome is never overwritten.
 */
@Service
public class OfferOutcomeService {

    static final int SUPPORTED_EVENT_VERSION = 1;
    static final String CANDIDATE_ACTOR_ROLE = "candidate";
    static final String DEFAULT_DECLINE_REASON = "Declined by the candidate via the offer review link";

    private static final Map<String, String> OUTCOME_FOR_EVENT =
            Map.of("OfferAccepted", "ACCEPTED", "OfferDeclined", "DECLINED");

    private final ApplicationRepository applicationRepository;
    private final ApplicationService applicationService;

    public OfferOutcomeService(ApplicationRepository applicationRepository, ApplicationService applicationService) {
        this.applicationRepository = applicationRepository;
        this.applicationService = applicationService;
    }

    @Transactional
    public OfferOutcomeResponse receive(ServicePrincipal caller, UUID applicationId, OfferOutcomeRequest request) {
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
        if (!request.getOutcome().equals(OUTCOME_FOR_EVENT.get(request.getEventType()))) {
            throw new IllegalArgumentException("eventType " + request.getEventType()
                    + " does not match outcome " + request.getOutcome());
        }

        // Tenant only from the verified token; another tenant's application is
        // indistinguishable from a missing one. Locked before any decision.
        Application application = applicationRepository
                .findByIdAndTenantIdForUpdate(applicationId, caller.tenantId())
                .orElseThrow(() -> new ApplicationNotFoundException("Application not found"));

        if (!application.getCandidateId().equals(request.getCandidateId())
                || !application.getJobId().equals(request.getJobId())) {
            throw new OfferOutcomeConflictException(
                    "The offer's candidate or job does not match this application.");
        }

        boolean accepted = "ACCEPTED".equals(request.getOutcome());
        ApplicationStatus target = accepted ? ApplicationStatus.OFFER_ACCEPTED : ApplicationStatus.OFFER_DECLINED;
        ApplicationStatus opposite = accepted ? ApplicationStatus.OFFER_DECLINED : ApplicationStatus.OFFER_ACCEPTED;
        ApplicationStatus current = parse(application.getStatus());

        if (current == target) {
            return OfferOutcomeResponse.alreadyApplied(target);
        }
        if (current == opposite) {
            throw new OfferOutcomeConflictException(OfferOutcomeConflictException.OUTCOME_CONFLICT,
                    "The application already records the opposite offer outcome (" + current + ").");
        }

        Optional<TransitionRule> rule = accepted
                ? ApplicationStatusTransition.findSystemRule(current, Action.OFFER_ACCEPT)
                : ApplicationStatusTransition.find(current, Action.OFFER_DECLINE);
        if (rule.isEmpty()) {
            throw new OfferOutcomeConflictException(OfferOutcomeConflictException.APPLICATION_NOT_IN_OFFER_STAGE,
                    "The application is " + application.getStatus() + ", not at the offer stage.");
        }

        String reason = accepted ? null : declineReason(request.getReason());
        Application saved = applicationService.applySystemTransition(
                application, rule.get(), reason, CANDIDATE_ACTOR_ROLE, request.getEventId().toString());
        return OfferOutcomeResponse.applied(ApplicationStatus.valueOf(saved.getStatus()));
    }

    private static String declineReason(String supplied) {
        return supplied == null || supplied.isBlank() ? DEFAULT_DECLINE_REASON : supplied.trim();
    }

    private static ApplicationStatus parse(String status) {
        try {
            return ApplicationStatus.valueOf(status);
        } catch (IllegalArgumentException | NullPointerException exception) {
            // An unknown legacy value is simply not at the offer stage.
            return null;
        }
    }
}
