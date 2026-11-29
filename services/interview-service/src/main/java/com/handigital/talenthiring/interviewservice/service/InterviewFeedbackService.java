package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.JobServiceClient;
import com.handigital.talenthiring.interviewservice.dto.FeedbackResponse;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewAttendee;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.entity.InterviewStatus;
import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import com.handigital.talenthiring.interviewservice.exception.FeedbackNotFoundException;
import com.handigital.talenthiring.interviewservice.exception.InvalidInterviewRequestException;
import com.handigital.talenthiring.interviewservice.exception.InterviewNotFoundException;
import com.handigital.talenthiring.interviewservice.exception.InterviewPermissionDeniedException;
import com.handigital.talenthiring.interviewservice.repository.InterviewAttendeeRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.security.CurrentRequestTokenResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class InterviewFeedbackService {

    private static final Logger log = LoggerFactory.getLogger(InterviewFeedbackService.class);
    private static final ZoneId PROJECT_ZONE = ZoneId.of("Asia/Kolkata");

    private final InterviewRepository interviewRepository;
    private final InterviewAttendeeRepository attendeeRepository;
    private final InterviewFeedbackCoordinator feedbackCoordinator;
    private final JobServiceClient jobServiceClient;
    private final UnboundAttendeeConfirmation unboundAttendeeConfirmation;
    private final CurrentRequestTokenResolver tokenResolver;

    public InterviewFeedbackService(
            InterviewRepository interviewRepository,
            InterviewAttendeeRepository attendeeRepository,
            InterviewFeedbackCoordinator feedbackCoordinator,
            JobServiceClient jobServiceClient,
            UnboundAttendeeConfirmation unboundAttendeeConfirmation,
            CurrentRequestTokenResolver tokenResolver
    ) {
        this.interviewRepository = interviewRepository;
        this.attendeeRepository = attendeeRepository;
        this.feedbackCoordinator = feedbackCoordinator;
        this.jobServiceClient = jobServiceClient;
        this.unboundAttendeeConfirmation = unboundAttendeeConfirmation;
        this.tokenResolver = tokenResolver;
    }

    public FeedbackResponse submitFeedback(UUID interviewId, SubmitFeedbackRequest request, AuthenticatedUser actor) {
        String tenantId = tenantOf(actor);
        AttendeeAccess access = requireAttendee(interviewId, tenantId, actor);
        Interview interview = access.interview();

        if (interview.getStatus() != InterviewStatus.SCHEDULED) {
            throw new InvalidInterviewRequestException(
                    "Cannot submit feedback for interview " + interviewId + " with status " + interview.getStatus() + ".");
        }

        bindAttendeeIfUnbound(access, actor);

        OffsetDateTime now = OffsetDateTime.now(PROJECT_ZONE);

        Optional<InterviewFeedback> existing = feedbackCoordinator.findExisting(tenantId, interviewId, actor.userId());
        InterviewFeedback toPersist;
        if (existing.isPresent()) {
            InterviewFeedback feedback = existing.get();
            feedback.update(
                    request.technicalRating(),
                    request.domainRating(),
                    request.communicationRating(),
                    blankToNull(request.strengths()),
                    blankToNull(request.weaknesses()),
                    blankToNull(request.comments()),
                    request.recommendation(),
                    actor.userId(),
                    now
            );
            toPersist = feedback;
        } else {
            toPersist = new InterviewFeedback(
                    tenantId,
                    interviewId,
                    interview.getApplicationId(),
                    interview.getCandidateId(),
                    actor.userId(),
                    request.technicalRating(),
                    request.domainRating(),
                    request.communicationRating(),
                    blankToNull(request.strengths()),
                    blankToNull(request.weaknesses()),
                    blankToNull(request.comments()),
                    request.recommendation(),
                    null,
                    null,
                    now
            );
        }

        return toResponse(feedbackCoordinator.persistFeedbackAndClosePanel(toPersist, now));
    }

    public FeedbackResponse updateFeedback(UUID interviewId, SubmitFeedbackRequest request, AuthenticatedUser actor) {
        String tenantId = tenantOf(actor);
        AttendeeAccess access = requireAttendee(interviewId, tenantId, actor);
        Interview interview = access.interview();

        if (interview.getStatus() != InterviewStatus.CANCELLED && interview.getStatus() != InterviewStatus.SCHEDULED) {
            throw new InvalidInterviewRequestException(
                    "Cannot update feedback for interview " + interviewId + " with status " + interview.getStatus() + ".");
        }
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            throw new InvalidInterviewRequestException(
                    "Cannot update feedback for cancelled interview " + interviewId + ".");
        }

        InterviewFeedback feedback = feedbackCoordinator.findExisting(tenantId, interviewId, actor.userId())
                .orElseThrow(() -> new FeedbackNotFoundException("No feedback found for interview " + interviewId + " to update."));

        bindAttendeeIfUnbound(access, actor);

        OffsetDateTime now = OffsetDateTime.now(PROJECT_ZONE);
        feedback.update(
                request.technicalRating(),
                request.domainRating(),
                request.communicationRating(),
                blankToNull(request.strengths()),
                blankToNull(request.weaknesses()),
                blankToNull(request.comments()),
                request.recommendation(),
                actor.userId(),
                now
        );

        return toResponse(feedbackCoordinator.persistFeedbackAndClosePanel(feedback, now));
    }

    /** The caller's own feedback, never anyone else's. */
    @Transactional(readOnly = true)
    public FeedbackResponse getFeedback(UUID interviewId, AuthenticatedUser actor) {
        String tenantId = tenantOf(actor);
        requireAttendee(interviewId, tenantId, actor);

        InterviewFeedback feedback = feedbackCoordinator.findExisting(tenantId, interviewId, actor.userId())
                .orElseThrow(() -> new FeedbackNotFoundException("No feedback found for interview " + interviewId));

        return toResponse(feedback);
    }

    /**
     * Every panelist's feedback, for the interview's creator, the tenant-wide
     * roles and the job's assigned hiring manager. Being an attendee adds
     * nothing here: an attendee reads this only if they hold one of those grants
     * in their own right.
     */
    public List<FeedbackResponse> listFeedback(UUID interviewId, AuthenticatedUser actor) {
        String tenantId = tenantOf(actor);

        Interview interview = interviewRepository.findByIdAndTenantId(interviewId, tenantId)
                .orElseThrow(() -> notFound(interviewId));

        if (!InterviewFeedbackAccess.readsAllWithoutJobLookup(interview, actor)
                && !isAssignedHiringManager(interview, tenantId, actor)) {
            throw denied(interview, attendeesOf(interviewId, tenantId), actor);
        }

        return feedbackCoordinator.findAllForInterview(tenantId, interviewId).stream()
                .map(InterviewFeedbackService::toResponse)
                .toList();
    }

    /** @param unbound the row with no user ID this caller was just confirmed for, or null if they match by ID */
    private record AttendeeAccess(Interview interview, InterviewAttendee unbound) {
    }

    private AttendeeAccess requireAttendee(UUID interviewId, String tenantId, AuthenticatedUser actor) {
        Interview interview = interviewRepository.findByIdAndTenantId(interviewId, tenantId)
                .orElseThrow(() -> notFound(interviewId));

        List<InterviewAttendee> attendees = attendeesOf(interviewId, tenantId);
        if (InterviewFeedbackAccess.isAttendee(attendees, actor, null)) {
            return new AttendeeAccess(interview, null);
        }
        InterviewAttendee unbound = attendees.stream()
                .filter(attendee -> attendee.getUserId() == null && attendee.matches(actor.userId(), actor.email()))
                .findFirst()
                .orElseThrow(() -> denied(interview, attendees, actor));
        switch (unboundAttendeeConfirmation.confirm(actor)) {
            case CONFIRMED:
                return new AttendeeAccess(interview, unbound);
            case UNAVAILABLE:
                throw new ExternalServiceException("auth-service could not confirm the attendee's identity.");
            default:
                throw denied(interview, attendees, actor);
        }
    }

    private List<InterviewAttendee> attendeesOf(UUID interviewId, String tenantId) {
        return attendeeRepository.findAllByTenantIdAndInterview_Id(tenantId, interviewId);
    }

    /**
     * A caller confirmed for an attendee row with no user ID takes that row on their
     * first submission. From then on the row matches only this user ID, so a second
     * account with the same address cannot also answer for it. An existing user ID
     * is never replaced.
     */
    private void bindAttendeeIfUnbound(AttendeeAccess access, AuthenticatedUser actor) {
        InterviewAttendee unbound = access.unbound();
        if (unbound == null) {
            return;
        }
        Interview interview = access.interview();
        String tenantId = interview.getTenantId();
        String email = InterviewAttendee.normalizeEmail(actor.email());
        if (feedbackCoordinator.bindAttendee(unbound.getId(), tenantId, email, actor.userId())) {
            log.info("Attendee {} of interview {} bound to user {}.", unbound.getId(), interview.getId(), actor.userId());
            return;
        }
        // Lost a race: acceptable only if the row went to this same user.
        if (attendeesOf(interview.getId(), tenantId).stream()
                .noneMatch(attendee -> actor.userId().equals(attendee.getUserId()))) {
            throw unconfirmedIdentity(interview);
        }
    }

    private static InterviewPermissionDeniedException unconfirmedIdentity(Interview interview) {
        return new InterviewPermissionDeniedException(
                "Your account could not be confirmed as a panelist on interview " + interview.getId() + ".");
    }

    /** 403 for a caller who can see the interview; otherwise 404, so its existence is not disclosed. */
    private static RuntimeException denied(Interview interview, List<InterviewAttendee> attendees, AuthenticatedUser actor) {
        if (InterviewService.canView(interview, attendees, actor, null)) {
            return new InterviewPermissionDeniedException(
                    "You do not have permission to access feedback for interview " + interview.getId() + ".");
        }
        return notFound(interview.getId());
    }

    /**
     * Asks job-service with the caller's own token. Anything but a job in the
     * caller's tenant naming the caller as its hiring manager is a refusal, and
     * a job-service failure propagates as ExternalServiceException (503).
     */
    private boolean isAssignedHiringManager(Interview interview, String tenantId, AuthenticatedUser actor) {
        String bearer = tokenResolver.currentBearerToken()
                .orElseThrow(() -> new InsufficientAuthenticationException("No access token on the request"));
        return jobServiceClient.findJob(interview.getJobId(), bearer)
                .filter(job -> tenantId.equals(job.tenantId()))
                .map(job -> actor.userId().equals(job.hiringManagerUserId()))
                .orElse(false);
    }

    public static String determineFeedbackAction(String round) {
        if (InterviewService.isL1Round(round)) {
            return "l1.feedback";
        }
        if (InterviewService.isL2Round(round)) {
            return "l2.feedback";
        }
        return null;
    }

    private static String tenantOf(AuthenticatedUser actor) {
        if (actor == null || actor.userId() == null || actor.tenantId() == null || actor.tenantId().isBlank()) {
            throw new InsufficientAuthenticationException("No user or tenant on the authenticated user");
        }
        return actor.tenantId();
    }

    private static InterviewNotFoundException notFound(UUID interviewId) {
        return new InterviewNotFoundException("Interview " + interviewId + " was not found.");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public static FeedbackResponse toResponse(InterviewFeedback f) {
        return new FeedbackResponse(
                f.getId(),
                f.getTenantId(),
                f.getInterviewId(),
                f.getApplicationId(),
                f.getCandidateId(),
                f.getCreatorUserId(),
                f.getUpdatedByUserId(),
                f.getTechnicalRating(),
                f.getDomainRating(),
                f.getCommunicationRating(),
                f.getStrengths(),
                f.getWeaknesses(),
                f.getComments(),
                f.getRecommendation(),
                f.getCreatedAt(),
                f.getUpdatedAt(),
                f.getStatusSynchronized(),
                f.getSyncStatus()
        );
    }
}
