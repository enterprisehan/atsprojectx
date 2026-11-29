package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.JobServiceClient;
import com.handigital.talenthiring.interviewservice.dto.PanelOutcomeResponse;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxEvent;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxStatus;
import com.handigital.talenthiring.interviewservice.exception.InterviewNotFoundException;
import com.handigital.talenthiring.interviewservice.exception.InterviewPermissionDeniedException;
import com.handigital.talenthiring.interviewservice.exception.PanelOutcomeConflictException;
import com.handigital.talenthiring.interviewservice.repository.InterviewAttendeeRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewOutboxRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.security.CurrentRequestTokenResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Lets staff see a panel outcome and retry a failed one. The controller requires
 * interview.schedule; here the caller must also be the interview's creator, one of
 * the tenant-wide feedback roles or the job's assigned hiring manager. Anyone else
 * gets 403 if they can see the interview and 404 if not.
 */
@Service
public class InterviewPanelOutcomeService {

    private static final Logger log = LoggerFactory.getLogger(InterviewPanelOutcomeService.class);
    private static final ZoneId PROJECT_ZONE = ZoneId.of("Asia/Kolkata");

    private final InterviewRepository interviewRepository;
    private final InterviewAttendeeRepository attendeeRepository;
    private final InterviewOutboxRepository outboxRepository;
    private final InterviewOutboxStore outboxStore;
    private final JobServiceClient jobServiceClient;
    private final CurrentRequestTokenResolver tokenResolver;

    public InterviewPanelOutcomeService(InterviewRepository interviewRepository,
                                        InterviewAttendeeRepository attendeeRepository,
                                        InterviewOutboxRepository outboxRepository,
                                        InterviewOutboxStore outboxStore,
                                        JobServiceClient jobServiceClient,
                                        CurrentRequestTokenResolver tokenResolver) {
        this.interviewRepository = interviewRepository;
        this.attendeeRepository = attendeeRepository;
        this.outboxRepository = outboxRepository;
        this.outboxStore = outboxStore;
        this.jobServiceClient = jobServiceClient;
        this.tokenResolver = tokenResolver;
    }

    public PanelOutcomeResponse get(UUID interviewId, AuthenticatedUser actor) {
        Interview interview = authorizedInterview(interviewId, actor);
        OffsetDateTime now = OffsetDateTime.now(PROJECT_ZONE);
        return outboxRepository.findByTenantIdAndInterviewId(interview.getTenantId(), interviewId)
                .map(event -> toResponse(event, now))
                .orElseGet(() -> PanelOutcomeResponse.withoutEvent(interviewId, stateWithoutEvent(interview)));
    }

    public PanelOutcomeResponse retry(UUID interviewId, AuthenticatedUser actor) {
        Interview interview = authorizedInterview(interviewId, actor);
        OffsetDateTime now = OffsetDateTime.now(PROJECT_ZONE);
        try {
            PanelOutcomeResponse queued = toResponse(outboxStore.requeueOrCreate(interview.getTenantId(), interviewId, now), now);
            log.info("Panel outcome retry queued: interviewId={} eventId={} requestedByUserId={}",
                    interviewId, queued.eventId(), actor.userId());
            return queued;
        } catch (PanelOutcomeConflictException refused) {
            log.info("Panel outcome retry refused: interviewId={} code={} requestedByUserId={}",
                    interviewId, refused.getCode(), actor.userId());
            throw refused;
        }
    }

    private static String stateWithoutEvent(Interview interview) {
        if (InterviewFeedbackService.determineFeedbackAction(interview.getRound()) == null) {
            return "NOT_APPLICABLE";
        }
        return interview.getPanelClosedAt() != null ? "LEGACY_SYNCHRONIZED" : "OPEN";
    }

    private static PanelOutcomeResponse toResponse(InterviewOutboxEvent event, OffsetDateTime now) {
        boolean inFlight = event.getStatus() == InterviewOutboxStatus.PENDING
                && event.getClaimedAt() != null
                && event.getNextAttemptAt().isAfter(now);
        Boolean appliedByThisEvent = switch (event.getStatus()) {
            case DELIVERED -> Boolean.TRUE;
            case ALREADY_SATISFIED -> Boolean.FALSE;
            case PENDING, FAILED -> null;
        };
        return new PanelOutcomeResponse(event.getInterviewId(), event.getStatus().name(), appliedByThisEvent,
                event.getId(), event.getAttempts(), inFlight, event.getNextAttemptAt(), event.getDeliveredAt(),
                event.getSatisfiedAt(), event.getLastError());
    }

    private Interview authorizedInterview(UUID interviewId, AuthenticatedUser actor) {
        if (actor == null || actor.userId() == null || actor.tenantId() == null || actor.tenantId().isBlank()) {
            throw new InsufficientAuthenticationException("No user or tenant on the authenticated user");
        }
        String tenantId = actor.tenantId();
        Interview interview = interviewRepository.findByIdAndTenantId(interviewId, tenantId)
                .orElseThrow(() -> notFound(interviewId));
        if (InterviewFeedbackAccess.readsAllWithoutJobLookup(interview, actor)
                || isAssignedHiringManager(interview, tenantId, actor)) {
            return interview;
        }
        if (InterviewService.canView(interview,
                attendeeRepository.findAllByTenantIdAndInterview_Id(tenantId, interviewId), actor, null)) {
            throw new InterviewPermissionDeniedException(
                    "You do not have permission to manage the panel outcome of interview " + interviewId + ".");
        }
        throw notFound(interviewId);
    }

    /** Same rule as GET /{id}/feedbacks: fails closed, and a Job Service failure surfaces as 503. */
    private boolean isAssignedHiringManager(Interview interview, String tenantId, AuthenticatedUser actor) {
        String bearer = tokenResolver.currentBearerToken()
                .orElseThrow(() -> new InsufficientAuthenticationException("No access token on the request"));
        return jobServiceClient.findJob(interview.getJobId(), bearer)
                .filter(job -> tenantId.equals(job.tenantId()))
                .map(job -> actor.userId().equals(job.hiringManagerUserId()))
                .orElse(false);
    }

    private static InterviewNotFoundException notFound(UUID interviewId) {
        return new InterviewNotFoundException("Interview " + interviewId + " was not found.");
    }
}
