package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.ApplicationSummary;
import com.handigital.talenthiring.interviewservice.dto.CreateInterviewRequest;
import com.handigital.talenthiring.interviewservice.dto.InterviewResponse;
import com.handigital.talenthiring.interviewservice.dto.PagedResponse;
import com.handigital.talenthiring.interviewservice.dto.RescheduleInterviewRequest;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewAttendee;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.entity.InterviewStatus;
import com.handigital.talenthiring.interviewservice.exception.*;
import com.handigital.talenthiring.interviewservice.mapper.InterviewMapper;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.security.CurrentRequestTokenResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Interview scheduling, listing and soft cancellation.
 *
 * Visibility: SYSTEM_ADMIN, MANAGEMENT and HR_MANAGER see every interview in
 * their tenant. Everyone else sees only interviews they created, or are an
 * attendee of (InterviewAttendee.matches): by stored user ID, or by email only
 * for an attendee row with no user ID, once UnboundAttendeeConfirmation confirms
 * the caller. Interviews outside the caller's visibility are reported as 404 so
 * their existence is not disclosed.
 */
@Service
@Transactional
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);

    /** Project timezone; frontend dates/times are wall-clock values here. */
    public static final ZoneId PROJECT_ZONE = ZoneId.of("Asia/Kolkata");

    static final Set<String> TENANT_WIDE_USER_TYPES = Set.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER", "HIRING_MANAGER");

    static final int MAX_PAGE_SIZE = 100;

    static final int MAX_CANCELLATION_REASON_LENGTH = 1000;

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final InterviewRepository interviewRepository;
    private final ApplicationServiceClient applicationServiceClient;
    private final CurrentRequestTokenResolver tokenResolver;
    private final InterviewMapper interviewMapper;
    private final InterviewSchedulingCoordinator schedulingCoordinator;
    private final com.handigital.talenthiring.interviewservice.client.AuthServiceClient authServiceClient;
    private final com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository interviewFeedbackRepository;
    private final com.handigital.talenthiring.interviewservice.client.CandidateServiceClient candidateServiceClient;
    private final InterviewEmailService interviewEmailService;
    private final UnboundAttendeeConfirmation unboundAttendeeConfirmation;

    @org.springframework.beans.factory.annotation.Autowired
    public InterviewService(InterviewRepository interviewRepository,
                            ApplicationServiceClient applicationServiceClient,
                            CurrentRequestTokenResolver tokenResolver,
                            InterviewMapper interviewMapper,
                            InterviewSchedulingCoordinator schedulingCoordinator,
                            @org.springframework.beans.factory.annotation.Autowired(required = false)
                            com.handigital.talenthiring.interviewservice.client.AuthServiceClient authServiceClient,
                            @org.springframework.beans.factory.annotation.Autowired(required = false)
                            com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository interviewFeedbackRepository,
                            @org.springframework.beans.factory.annotation.Autowired(required = false)
                            com.handigital.talenthiring.interviewservice.client.CandidateServiceClient candidateServiceClient,
                            @org.springframework.beans.factory.annotation.Autowired(required = false)
                            InterviewEmailService interviewEmailService,
                            @org.springframework.beans.factory.annotation.Autowired(required = false)
                            UnboundAttendeeConfirmation unboundAttendeeConfirmation) {
        this.interviewRepository = interviewRepository;
        this.applicationServiceClient = applicationServiceClient;
        this.tokenResolver = tokenResolver;
        this.interviewMapper = interviewMapper;
        this.schedulingCoordinator = schedulingCoordinator;
        this.authServiceClient = authServiceClient;
        this.interviewFeedbackRepository = interviewFeedbackRepository;
        this.candidateServiceClient = candidateServiceClient;
        this.interviewEmailService = interviewEmailService;
        this.unboundAttendeeConfirmation = unboundAttendeeConfirmation;
    }

    public InterviewService(InterviewRepository interviewRepository,
                            ApplicationServiceClient applicationServiceClient,
                            CurrentRequestTokenResolver tokenResolver,
                            InterviewMapper interviewMapper,
                            InterviewSchedulingCoordinator schedulingCoordinator,
                            com.handigital.talenthiring.interviewservice.client.AuthServiceClient authServiceClient,
                            com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository interviewFeedbackRepository,
                            com.handigital.talenthiring.interviewservice.client.CandidateServiceClient candidateServiceClient,
                            InterviewEmailService interviewEmailService) {
        this(interviewRepository, applicationServiceClient, tokenResolver, interviewMapper, schedulingCoordinator,
                authServiceClient, interviewFeedbackRepository, candidateServiceClient, interviewEmailService, null);
    }

    public InterviewService(InterviewRepository interviewRepository,
                            ApplicationServiceClient applicationServiceClient,
                            CurrentRequestTokenResolver tokenResolver,
                            InterviewMapper interviewMapper,
                            InterviewSchedulingCoordinator schedulingCoordinator,
                            com.handigital.talenthiring.interviewservice.client.AuthServiceClient authServiceClient,
                            com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository interviewFeedbackRepository) {
        this(interviewRepository, applicationServiceClient, tokenResolver, interviewMapper, schedulingCoordinator, authServiceClient, interviewFeedbackRepository, null, null);
    }

    public InterviewService(InterviewRepository interviewRepository,
                            ApplicationServiceClient applicationServiceClient,
                            CurrentRequestTokenResolver tokenResolver,
                            InterviewMapper interviewMapper,
                            InterviewSchedulingCoordinator schedulingCoordinator,
                            com.handigital.talenthiring.interviewservice.client.AuthServiceClient authServiceClient) {
        this(interviewRepository, applicationServiceClient, tokenResolver, interviewMapper, schedulingCoordinator, authServiceClient, null, null, null);
    }

    public InterviewService(InterviewRepository interviewRepository,
                            ApplicationServiceClient applicationServiceClient,
                            CurrentRequestTokenResolver tokenResolver,
                            InterviewMapper interviewMapper,
                            InterviewSchedulingCoordinator schedulingCoordinator) {
        this(interviewRepository, applicationServiceClient, tokenResolver, interviewMapper, schedulingCoordinator, null, null);
    }

    public InterviewService(InterviewRepository interviewRepository,
                            ApplicationServiceClient applicationServiceClient,
                            CurrentRequestTokenResolver tokenResolver,
                            InterviewMapper interviewMapper) {
        this(interviewRepository, applicationServiceClient, tokenResolver, interviewMapper,
                new InterviewSchedulingCoordinator(interviewRepository, applicationServiceClient), null, null);
    }

    private static final Pattern L1_PATTERN = Pattern.compile("\\b(L-?1|ROUND[ _-]?1|LEVEL[ _-]?1)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern L2_PATTERN = Pattern.compile("\\b(L-?2|ROUND[ _-]?2|LEVEL[ _-]?2)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HR_PATTERN = Pattern.compile("\\bHR\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MANAGERIAL_PATTERN = Pattern.compile("\\bMANAGERIAL\\b", Pattern.CASE_INSENSITIVE);

    public InterviewResponse create(CreateInterviewRequest request, AuthenticatedUser actor) {
        String tenantId = tenantOf(actor);

        // Cheap local validation first, before any call to application-service.
        InterviewMode mode = parseMode(request.getMode());
        String location = blankToNull(request.getLocation());
        String joinUrl = blankToNull(request.getJoinUrl());
        if (mode == InterviewMode.ONLINE && location != null) {
            throw new InvalidInterviewRequestException(
                    "location applies only to OFFLINE interviews; use joinUrl for the meeting link.");
        }
        if (mode == InterviewMode.OFFLINE && joinUrl != null) {
            throw new InvalidInterviewRequestException(
                    "joinUrl applies only to ONLINE interviews; use location for the venue.");
        }

        LocalDate endDate = request.getEndDate() != null ? request.getEndDate() : request.getStartDate();
        OffsetDateTime scheduledAt = toProjectTime(request.getStartDate(), request.getStartTime());
        OffsetDateTime endAt = toProjectTime(endDate, request.getEndTime());
        if (!endAt.isAfter(scheduledAt)) {
            throw new InvalidScheduleException("The interview must end after it starts.");
        }

        Set<String> attendeeEmails = normalizeAttendees(request.getAttendees());

        ApplicationSummary application = resolveApplication(request.getApplicationId(), tenantId);

        String actionToApply = determineSchedulingAction(request.getRound(), application.status());
        if (actionToApply == null) {
            throw new InvalidInterviewRequestException(
                    "Cannot schedule interview for round '" + request.getRound()
                            + "' when application is in status " + application.status() + ".");
        }

        List<Interview> existingInterviews = interviewRepository
                .findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, application.applicationId());

        validateRoundStageForReschedule(request.getRound(), application.status(), existingInterviews);

        List<Interview> activeInterviews = existingInterviews.stream()
                .filter(i -> i.getStatus() == InterviewStatus.SCHEDULED)
                .toList();

        Optional<Interview> duplicateRoundInterview = activeInterviews.stream()
                .filter(i -> isSameRound(i.getRound(), request.getRound()))
                .findFirst();

        if (duplicateRoundInterview.isPresent()) {
            Interview existing = duplicateRoundInterview.get();
            if (existing.getMode() == mode && existing.getScheduledAt().isEqual(scheduledAt)) {
                return interviewMapper.toResponse(existing);
            }
            throw new InvalidInterviewRequestException(
                    "An interview for round '" + request.getRound()
                            + "' is already scheduled for this application.");
        }

        Interview interview = new Interview(
                tenantId,
                application.applicationId(),
                application.candidateId(),
                application.jobId(),
                actor.userId(),
                request.getSubject().trim(),
                request.getRound().trim(),
                mode,
                scheduledAt,
                endAt
        );
        interview.setLocation(location);
        interview.setJoinUrl(joinUrl);
        interview.setInstructions(blankToNull(request.getInstructions()));

        String bearer = tokenResolver.currentBearerToken()
                .orElseThrow(() -> new InsufficientAuthenticationException("No access token on the request"));

        com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory directory =
                attendeeDirectory(bearer);
        attendeeEmails.forEach(email -> interview.addAttendee(email, attendeeUserId(directory, email)));

        Interview savedInterview;
        try {
            savedInterview = schedulingCoordinator.performSchedule(
                    interview,
                    application.applicationId(),
                    actionToApply,
                    bearer
            );
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            return handleConcurrentInsertRace(tenantId, application.applicationId(), request, mode, scheduledAt, e);
        }

        triggerInterviewScheduledEmail(savedInterview, application, request, bearer);

        return interviewMapper.toResponse(savedInterview);
    }

    private static boolean isUniqueConstraintViolation(org.springframework.dao.DataIntegrityViolationException ex) {
        Throwable cause = ex.getRootCause();
        if (cause != null && cause.getMessage() != null) {
            String msg = cause.getMessage().toLowerCase(Locale.ROOT);
            if (msg.contains("uq_interviews_tenant_app_active_round")
                    || msg.contains("duplicate key")
                    || msg.contains("23505")) {
                return true;
            }
        }
        String msg = ex.getMessage() != null ? ex.getMessage().toLowerCase(Locale.ROOT) : "";
        return msg.contains("uq_interviews_tenant_app_active_round")
                || msg.contains("duplicate key")
                || msg.contains("unique")
                || msg.contains("duplicate");
    }

    private InterviewResponse handleConcurrentInsertRace(
            String tenantId,
            UUID applicationId,
            CreateInterviewRequest request,
            InterviewMode mode,
            OffsetDateTime scheduledAt,
            org.springframework.dao.DataIntegrityViolationException originalException
    ) {
        if (!isUniqueConstraintViolation(originalException)) {
            throw originalException;
        }

        List<Interview> existingInterviews = schedulingCoordinator.findExisting(tenantId, applicationId);
        Optional<Interview> duplicateRoundInterview = existingInterviews.stream()
                .filter(i -> i.getStatus() == InterviewStatus.SCHEDULED)
                .filter(i -> isSameRound(i.getRound(), request.getRound()))
                .findFirst();

        if (duplicateRoundInterview.isPresent()) {
            Interview existing = duplicateRoundInterview.get();
            if (existing.getMode() == mode && existing.getScheduledAt().isEqual(scheduledAt)) {
                return interviewMapper.toResponse(existing);
            }
            throw new InvalidInterviewRequestException(
                    "An interview for round '" + request.getRound()
                            + "' is already scheduled for this application.");
        }

        throw originalException;
    }

    static boolean isL1Round(String round) {
        if (round == null) return false;
        return L1_PATTERN.matcher(round).find();
    }

    static boolean isL2Round(String round) {
        if (round == null) return false;
        return L2_PATTERN.matcher(round).find();
    }

    static boolean isHrRound(String round) {
        if (round == null) return false;
        return HR_PATTERN.matcher(round).find();
    }

    static boolean isManagerialRound(String round) {
        if (round == null) return false;
        return MANAGERIAL_PATTERN.matcher(round).find();
    }

    static String canonicalizeRound(String round) {
        if (round == null) return "";
        String trimmed = round.trim();
        if (isL1Round(trimmed)) return "L1";
        if (isL2Round(trimmed)) return "L2";
        if (isHrRound(trimmed)) return "HR";
        if (isManagerialRound(trimmed)) return "MANAGERIAL";
        return trimmed.toLowerCase(Locale.ROOT);
    }

    static boolean isSameRound(String round1, String round2) {
        if (round1 == null || round2 == null) {
            return false;
        }
        return canonicalizeRound(round1).equals(canonicalizeRound(round2));
    }

    static String determineSchedulingAction(String round, String currentStatus) {
        String normalizedStatus = currentStatus != null ? currentStatus.trim().toUpperCase(Locale.ROOT) : "";
        String normalizedRound = round != null ? round.trim().toUpperCase(Locale.ROOT) : "";

        if (isL1Round(normalizedRound)) {
            if ("INTERVIEW_READY".equals(normalizedStatus)
                    || "L1_SCHEDULE".equals(normalizedStatus)
                    || "CANDIDATE_RESCHEDULE".equals(normalizedStatus)
                    || "PANEL_RESCHEDULE".equals(normalizedStatus)) {
                return "l1.schedule";
            }
            return null;
        }

        if (isL2Round(normalizedRound)) {
            if ("L1_SELECTED".equals(normalizedStatus)
                    || "L2_SCHEDULE".equals(normalizedStatus)
                    || "CANDIDATE_RESCHEDULE".equals(normalizedStatus)
                    || "PANEL_RESCHEDULE".equals(normalizedStatus)) {
                return "l2.schedule";
            }
            return null;
        }

        if (isHrRound(normalizedRound)) {
            if ("L2_SELECTED".equals(normalizedStatus) || "HR_ROUND".equals(normalizedStatus)) {
                return "hr.schedule";
            }
            return null;
        }

        if (isManagerialRound(normalizedRound)) {
            if ("HR_ROUND".equals(normalizedStatus) || "MANAGERIAL_ROUND".equals(normalizedStatus)) {
                return "managerial.schedule";
            }
            return null;
        }

        // Generic / non-specific round name: infer from status
        if ("INTERVIEW_READY".equals(normalizedStatus) || "L1_SCHEDULE".equals(normalizedStatus)) {
            return "l1.schedule";
        }
        if ("L1_SELECTED".equals(normalizedStatus) || "L2_SCHEDULE".equals(normalizedStatus)) {
            return "l2.schedule";
        }
        if ("L2_SELECTED".equals(normalizedStatus) || "HR_ROUND".equals(normalizedStatus)) {
            return "hr.schedule";
        }
        if ("MANAGERIAL_ROUND".equals(normalizedStatus)) {
            return "managerial.schedule";
        }

        return null;
    }

    static void validateRoundStageForReschedule(String round, String currentStatus, List<Interview> existingInterviews) {
        String normalizedStatus = currentStatus != null ? currentStatus.trim().toUpperCase(Locale.ROOT) : "";
        if (!"CANDIDATE_RESCHEDULE".equals(normalizedStatus) && !"PANEL_RESCHEDULE".equals(normalizedStatus)) {
            return;
        }

        List<Interview> history = existingInterviews != null ? existingInterviews : Collections.emptyList();

        if (isL2Round(round)) {
            boolean hasPriorL2 = history.stream().anyMatch(i -> isL2Round(i.getRound()));
            if (!hasPriorL2) {
                throw new InvalidInterviewRequestException(
                        "Cannot schedule L2 interview for application in " + currentStatus
                                + " because no prior L2 interview exists for this application.");
            }
        } else if (isL1Round(round)) {
            boolean hasPriorL2 = history.stream().anyMatch(i -> isL2Round(i.getRound()));
            if (hasPriorL2) {
                throw new InvalidInterviewRequestException(
                        "Cannot schedule L1 interview for application in " + currentStatus
                                + " because the application has already progressed to L2.");
            }
        }
    }

    @Transactional(readOnly = true)
    public PagedResponse<InterviewResponse> list(AuthenticatedUser actor, UUID applicationId, Integer candidateId,
                                                 UUID jobId, String status, int page, int size) {
        if (page < 1) {
            throw new InvalidInterviewRequestException("page must be greater than or equal to 1");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidInterviewRequestException("size must be between 1 and " + MAX_PAGE_SIZE);
        }

        PageRequest pageable = PageRequest.of(page - 1, size,
                Sort.by(Sort.Order.asc("scheduledAt"), Sort.Order.asc("id")));

        String confirmedEmail = !isTenantWide(actor) && unboundAttendeeConfirmation != null
                ? unboundAttendeeConfirmation.confirmedEmailForListing(actor)
                : null;

        Page<Interview> result = interviewRepository.search(
                tenantOf(actor),
                applicationId,
                candidateId,
                jobId,
                parseStatus(status),
                isTenantWide(actor),
                actor.userId(),
                confirmedEmail,
                pageable
        );

        List<Interview> content = result.getContent();
        List<UUID> interviewIds = content.stream().map(Interview::getId).toList();
        java.util.Map<UUID, List<com.handigital.talenthiring.interviewservice.entity.InterviewFeedback>> feedbackMap = java.util.Collections.emptyMap();
        if (interviewFeedbackRepository != null && !interviewIds.isEmpty()) {
            feedbackMap = interviewFeedbackRepository.findAllByTenantIdAndInterviewIdIn(tenantOf(actor), interviewIds)
                    .stream()
                    .collect(java.util.stream.Collectors.groupingBy(
                            com.handigital.talenthiring.interviewservice.entity.InterviewFeedback::getInterviewId
                    ));
        }

        final java.util.Map<UUID, List<com.handigital.talenthiring.interviewservice.entity.InterviewFeedback>> finalFeedbackMap = feedbackMap;
        List<InterviewResponse> items = content.stream()
                .map(iv -> interviewMapper.toResponse(iv, InterviewFeedbackAccess.summaryFor(
                        iv, finalFeedbackMap.getOrDefault(iv.getId(), List.of()), actor)))
                .toList();

        long total = result.getTotalElements();
        int pages = total == 0 ? 0 : result.getTotalPages();
        return new PagedResponse<>(items, total, page, size, pages);
    }

    @Transactional(readOnly = true)
    public InterviewResponse get(UUID interviewId, AuthenticatedUser actor) {
        Interview interview = findVisible(interviewId, actor);
        com.handigital.talenthiring.interviewservice.entity.InterviewFeedback feedback = interviewFeedbackRepository != null
                ? InterviewFeedbackAccess.summaryFor(interview,
                        interviewFeedbackRepository.findAllByTenantIdAndInterviewIdOrderByCreatedAtAsc(tenantOf(actor), interviewId),
                        actor)
                : null;
        return interviewMapper.toResponse(interview, feedback);
    }

    /** Soft cancel — the row is kept with status CANCELLED; nothing is deleted. */
    public InterviewResponse cancel(UUID interviewId, String reason, AuthenticatedUser actor) {
        Interview interview = findVisible(interviewId, actor);

        if (!isTenantWide(actor) && !actor.userId().equals(interview.getCreatorUserId())) {
            throw new InterviewPermissionDeniedException("Only the interview's creator can cancel it.");
        }
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            throw new InvalidCancellationException("This interview is already cancelled.");
        }

        String cleanReason = blankToNull(reason);
        if (cleanReason != null && cleanReason.length() > MAX_CANCELLATION_REASON_LENGTH) {
            throw new InvalidInterviewRequestException(
                    "reason must be at most " + MAX_CANCELLATION_REASON_LENGTH + " characters");
        }

        interview.cancel(cleanReason, OffsetDateTime.now(PROJECT_ZONE));
        Interview saved = interviewRepository.saveAndFlush(interview);
        triggerInterviewCancelledEmail(saved, cleanReason);
        return interviewMapper.toResponse(saved);
    }

    /** Reschedule an existing interview — updates scheduledAt, endAt, and optionally mode, location, link, attendees, instructions. */
    public InterviewResponse reschedule(UUID interviewId, RescheduleInterviewRequest request, AuthenticatedUser actor) {
        Interview interview = findVisible(interviewId, actor);

        if (!isTenantWide(actor) && !actor.userId().equals(interview.getCreatorUserId())) {
            throw new InterviewPermissionDeniedException("Only the interview's creator can reschedule it.");
        }
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            throw new InvalidCancellationException("Cannot reschedule a cancelled interview.");
        }
        if (interviewFeedbackRepository != null && interviewFeedbackRepository.existsByTenantIdAndInterviewId(interview.getTenantId(), interview.getId())) {
            throw new InvalidCancellationException("Cannot reschedule an interview that already has feedback submitted.");
        }

        LocalDate endDate = request.getEndDate() != null ? request.getEndDate() : request.getStartDate();
        OffsetDateTime scheduledAt = toProjectTime(request.getStartDate(), request.getStartTime());
        OffsetDateTime endAt = toProjectTime(endDate, request.getEndTime());
        if (!endAt.isAfter(scheduledAt)) {
            throw new InvalidScheduleException("The interview must end after it starts.");
        }

        InterviewMode mode = (request.getMode() != null && !request.getMode().isBlank())
                ? parseMode(request.getMode())
                : interview.getMode();

        String location = blankToNull(request.getLocation());
        String joinUrl = blankToNull(request.getJoinUrl());

        if (mode == InterviewMode.ONLINE) {
            if (location != null) {
                throw new InvalidInterviewRequestException(
                        "location applies only to OFFLINE interviews; use joinUrl for the meeting link.");
            }
            interview.setMode(InterviewMode.ONLINE);
            interview.setLocation(null);
            if (joinUrl != null) {
                interview.setJoinUrl(joinUrl);
            }
        } else if (mode == InterviewMode.OFFLINE) {
            if (joinUrl != null) {
                throw new InvalidInterviewRequestException(
                        "joinUrl applies only to ONLINE interviews; use location for the venue.");
            }
            interview.setMode(InterviewMode.OFFLINE);
            interview.setJoinUrl(null);
            if (location != null) {
                interview.setLocation(location);
            }
        }

        if (request.getInstructions() != null) {
            interview.setInstructions(blankToNull(request.getInstructions()));
        }

        if (request.getAttendees() != null) {
            Set<String> attendeeEmails = normalizeAttendees(request.getAttendees());
            String bearer = tokenResolver != null ? tokenResolver.currentBearerToken().orElse(null) : null;
            com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory directory =
                    attendeeDirectory(bearer);
            interview.syncAttendees(attendeeEmails, email -> attendeeUserId(directory, email));
        }

        interview.reschedule(scheduledAt, endAt);
        Interview saved = interviewRepository.saveAndFlush(interview);

        triggerInterviewRescheduledEmail(saved, request);

        return interviewMapper.toResponse(saved);
    }

    private Interview findVisible(UUID interviewId, AuthenticatedUser actor) {
        Interview interview = interviewRepository.findByIdAndTenantId(interviewId, tenantOf(actor))
                .orElseThrow(() -> notFound(interviewId));
        List<InterviewAttendee> attendees = interview.getAttendees();
        if (canView(interview, attendees, actor, null)) {
            return interview;
        }
        boolean matchesUnboundRow = attendees.stream()
                .anyMatch(attendee -> attendee.getUserId() == null && attendee.matches(actor.userId(), actor.email()));
        if (!matchesUnboundRow || unboundAttendeeConfirmation == null) {
            throw notFound(interviewId);
        }
        switch (unboundAttendeeConfirmation.confirm(actor)) {
            case CONFIRMED:
                return interview;
            case UNAVAILABLE:
                throw new ExternalServiceException("auth-service could not confirm the attendee's identity.");
            default:
                throw notFound(interviewId);
        }
    }

    /** @param confirmedEmail see UnboundAttendeeConfirmation; null matches attendees by stored user ID only */
    static boolean canView(Interview interview, List<InterviewAttendee> attendees, AuthenticatedUser actor,
                           String confirmedEmail) {
        if (isTenantWide(actor) || actor.userId().equals(interview.getCreatorUserId())) {
            return true;
        }
        return attendees.stream().anyMatch(attendee -> attendee.matches(actor.userId(), confirmedEmail));
    }

    /** Looked up afresh for each request, with the caller's token, so it covers the caller's tenant only. */
    private com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory attendeeDirectory(
            String bearer) {
        return authServiceClient != null
                ? authServiceClient.resolveAttendeeUserIds(bearer)
                : com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory.unavailable();
    }

    /** Null when the email has no account in the caller's tenant or the lookup failed; an ambiguous email is refused. */
    private static Integer attendeeUserId(
            com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory directory,
            String email) {
        if (directory.isAmbiguous(email)) {
            throw new InvalidInterviewRequestException("Attendee email matches more than one account: " + email);
        }
        return directory.userIdFor(email);
    }

    private ApplicationSummary resolveApplication(UUID applicationId, String tenantId) {
        String bearer = tokenResolver.currentBearerToken()
                .orElseThrow(() -> new InsufficientAuthenticationException("No access token on the request"));

        ApplicationSummary application = applicationServiceClient.findApplication(applicationId, bearer)
                // application-service already scopes to the forwarded JWT's tenant;
                // this re-check means a misbehaving response can't cross tenants.
                .filter(found -> tenantId.equals(found.tenantId()))
                .orElseThrow(() -> new ApplicationNotFoundException(
                        "Application " + applicationId + " was not found."));

        if (application.applicationId() == null || application.candidateId() == null
                || application.jobId() == null) {
            throw new ExternalServiceException(
                    "application-service returned an incomplete application for " + applicationId);
        }
        return application;
    }

    private static Set<String> normalizeAttendees(List<String> attendees) {
        Set<String> emails = new LinkedHashSet<>();
        if (attendees == null) {
            return emails;
        }
        for (String attendee : attendees) {
            String email = InterviewAttendee.normalizeEmail(attendee);
            if (!EMAIL.matcher(email).matches()) {
                throw new InvalidInterviewRequestException("Invalid attendee email: " + email);
            }
            if (!emails.add(email)) {
                throw new InvalidInterviewRequestException("Duplicate attendee email: " + email);
            }
        }
        return emails;
    }

    private static InterviewMode parseMode(String mode) {
        try {
            return InterviewMode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new InvalidInterviewRequestException("mode must be ONLINE or OFFLINE");
        }
    }

    private static InterviewStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return InterviewStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new InvalidInterviewRequestException("status must be SCHEDULED or CANCELLED");
        }
    }

    private static OffsetDateTime toProjectTime(LocalDate date, java.time.LocalTime time) {
        return date.atTime(time).atZone(PROJECT_ZONE).toOffsetDateTime();
    }

    private static boolean isTenantWide(AuthenticatedUser actor) {
        return actor.userType() != null && TENANT_WIDE_USER_TYPES.contains(actor.userType());
    }

    private static String tenantOf(AuthenticatedUser actor) {
        if (actor == null || actor.tenantId() == null || actor.tenantId().isBlank()) {
            throw new InsufficientAuthenticationException("No tenant on the authenticated user");
        }
        return actor.tenantId();
    }

    private static InterviewNotFoundException notFound(UUID interviewId) {
        return new InterviewNotFoundException("Interview " + interviewId + " was not found.");
    }

    /**
     * Resolves all interviews for an application viewed in the Candidate Portal.
     * Enforces bound candidate ownership and tenant isolation.
     */
    @Transactional(readOnly = true)
    public List<InterviewResponse> getMyInterviewsForApplication(UUID applicationId, AuthenticatedUser actor) {
        Integer candidateId = requireBoundCandidateId(actor);
        String tenantId = tenantOf(actor);
        return interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId)
                .stream()
                .filter(iv -> candidateId.equals(iv.getCandidateId()))
                .map(interviewMapper::toResponse)
                .toList();
    }

    private Integer requireBoundCandidateId(AuthenticatedUser actor) {
        if (actor == null || !actor.isBoundCandidate()) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "The candidate portal requires a candidate account linked to a candidate profile."
            );
        }
        return actor.candidateId();
    }

    private void triggerInterviewScheduledEmail(
            Interview interview,
            ApplicationSummary application,
            CreateInterviewRequest request,
            String bearer
    ) {
        if (interviewEmailService == null) {
            return;
        }

        try {
            String candidateEmail = request.getCandidateEmail();
            String candidateName = request.getCandidateName();

            // If not provided in request, resolve from candidate-service
            if ((candidateEmail == null || candidateEmail.isBlank()) && candidateServiceClient != null && application.candidateId() != null) {
                var candidateOpt = candidateServiceClient.findCandidate(application.candidateId(), bearer);
                if (candidateOpt.isPresent()) {
                    var cand = candidateOpt.get();
                    candidateEmail = cand.email();
                    if (candidateName == null || candidateName.isBlank()) {
                        candidateName = cand.name();
                    }
                }
            }

            if (candidateEmail == null || candidateEmail.isBlank()) {
                log.warn("Cannot send interview schedule email: candidate email not found for applicationId {}",
                        application.applicationId());
                return;
            }

            // Collect all attendees
            Set<String> ccEmails = new LinkedHashSet<>();
            if (interview.getAttendees() != null) {
                for (var attendee : interview.getAttendees()) {
                    if (attendee.getEmail() != null && !attendee.getEmail().isBlank()) {
                        ccEmails.add(attendee.getEmail().trim());
                    }
                }
            }

            // Also include recruiter & hiring manager emails if specified
            if (request.getRecruiterEmail() != null && !request.getRecruiterEmail().isBlank()) {
                ccEmails.add(request.getRecruiterEmail().trim());
            }
            if (request.getHiringManagerEmail() != null && !request.getHiringManagerEmail().isBlank()) {
                ccEmails.add(request.getHiringManagerEmail().trim());
            }

            String jobTitle = request.getJobTitle();
            if (jobTitle == null || jobTitle.isBlank()) {
                jobTitle = interview.getSubject();
            }

            interviewEmailService.sendInterviewScheduledEmail(
                    interview,
                    candidateEmail,
                    candidateName,
                    jobTitle,
                    ccEmails
            );
        } catch (Exception ex) {
            log.error("Failed to process interview notification email for interview {}: {}",
                    interview.getId(), ex.getMessage(), ex);
        }
    }

    private void triggerInterviewRescheduledEmail(
            Interview interview,
            RescheduleInterviewRequest request
    ) {
        if (interviewEmailService == null) {
            return;
        }

        try {
            String bearer = tokenResolver != null ? tokenResolver.currentBearerToken().orElse(null) : null;
            String candidateEmail = request.getCandidateEmail();
            String candidateName = request.getCandidateName();

            // If not provided in request, resolve from candidate-service
            if ((candidateEmail == null || candidateEmail.isBlank()) && candidateServiceClient != null && interview.getCandidateId() != null && bearer != null) {
                var candidateOpt = candidateServiceClient.findCandidate(interview.getCandidateId(), bearer);
                if (candidateOpt.isPresent()) {
                    var cand = candidateOpt.get();
                    candidateEmail = cand.email();
                    if (candidateName == null || candidateName.isBlank()) {
                        candidateName = cand.name();
                    }
                }
            }

            if (candidateEmail == null || candidateEmail.isBlank()) {
                log.warn("Cannot send interview reschedule email: candidate email not found for interview {}", interview.getId());
                return;
            }

            // Collect all attendees
            Set<String> ccEmails = new LinkedHashSet<>();
            if (interview.getAttendees() != null) {
                for (var attendee : interview.getAttendees()) {
                    if (attendee.getEmail() != null && !attendee.getEmail().isBlank()) {
                        ccEmails.add(attendee.getEmail().trim());
                    }
                }
            }

            if (request.getRecruiterEmail() != null && !request.getRecruiterEmail().isBlank()) {
                ccEmails.add(request.getRecruiterEmail().trim());
            }
            if (request.getHiringManagerEmail() != null && !request.getHiringManagerEmail().isBlank()) {
                ccEmails.add(request.getHiringManagerEmail().trim());
            }

            String jobTitle = request.getJobTitle();
            if (jobTitle == null || jobTitle.isBlank()) {
                jobTitle = interview.getSubject();
            }

            interviewEmailService.sendInterviewRescheduledEmail(
                    interview,
                    candidateEmail,
                    candidateName,
                    jobTitle,
                    ccEmails,
                    request.getReason()
            );
        } catch (Exception e) {
            log.error("Failed to trigger interview reschedule email for interview {}: {}",
                    interview.getId(), e.getMessage(), e);
        }
    }

    private void triggerInterviewCancelledEmail(
            Interview interview,
            String reason
    ) {
        if (interviewEmailService == null) {
            return;
        }

        try {
            String bearer = tokenResolver != null ? tokenResolver.currentBearerToken().orElse(null) : null;
            String candidateEmail = null;
            String candidateName = null;

            if (candidateServiceClient != null && interview.getCandidateId() != null && bearer != null) {
                var candidateOpt = candidateServiceClient.findCandidate(interview.getCandidateId(), bearer);
                if (candidateOpt.isPresent()) {
                    var cand = candidateOpt.get();
                    candidateEmail = cand.email();
                    candidateName = cand.name();
                }
            }

            if (candidateEmail == null || candidateEmail.isBlank()) {
                log.warn("Cannot send interview cancellation email: candidate email not found for interview {}", interview.getId());
                return;
            }

            Set<String> ccEmails = new LinkedHashSet<>();
            if (interview.getAttendees() != null) {
                for (var attendee : interview.getAttendees()) {
                    if (attendee.getEmail() != null && !attendee.getEmail().isBlank()) {
                        ccEmails.add(attendee.getEmail().trim());
                    }
                }
            }

            String jobTitle = interview.getSubject();

            interviewEmailService.sendInterviewCancelledEmail(
                    interview,
                    candidateEmail,
                    candidateName,
                    jobTitle,
                    ccEmails,
                    reason
            );
        } catch (Exception e) {
            log.error("Failed to trigger interview cancellation email for interview {}: {}",
                    interview.getId(), e.getMessage(), e);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
