package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.CandidateSummary;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.dto.ApplicationResponse;
import com.handigital.talenthiring.applicationservice.dto.ApplicationTimelineEntryResponse;
import com.handigital.talenthiring.applicationservice.dto.CandidatePortalApplicationResponse;
import com.handigital.talenthiring.applicationservice.dto.CreateApplicationRequest;
import com.handigital.talenthiring.applicationservice.dto.JdConfirmationRequest;
import com.handigital.talenthiring.applicationservice.dto.LogisticsResponse;
import com.handigital.talenthiring.applicationservice.dto.LogisticsSubmitRequest;
import com.handigital.talenthiring.applicationservice.dto.PublicActionResponse;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationStatusHistory;
import com.handigital.talenthiring.applicationservice.event.ApplicationCreatedEvent;
import com.handigital.talenthiring.applicationservice.event.ApplicationStatusChangedEvent;
import com.handigital.talenthiring.applicationservice.event.JdConfirmationRespondedEvent;
import com.handigital.talenthiring.applicationservice.event.LogisticsSubmittedEvent;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.exception.ApplicationPermissionDeniedException;
import com.handigital.talenthiring.applicationservice.exception.DuplicateApplicationException;
import com.handigital.talenthiring.applicationservice.exception.InvalidApplicationReferenceException;
import com.handigital.talenthiring.applicationservice.exception.InvalidStatusTransitionException;
import com.handigital.talenthiring.applicationservice.mapper.ApplicationMapper;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationStatusHistoryRepository;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import com.handigital.talenthiring.applicationservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.applicationservice.security.PublicTokenService;
import com.handigital.talenthiring.applicationservice.client.DocumentClientResponse;
import com.handigital.talenthiring.applicationservice.client.DocumentServiceClient;
import com.handigital.talenthiring.applicationservice.client.DownloadedDocument;
import com.handigital.talenthiring.applicationservice.document.exception.DocumentNotFoundException;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import com.handigital.talenthiring.applicationservice.event.ApplicationOperationFailedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class ApplicationService {

        /**
         * Holders of this permission are exempt from the hiring-manager-ownership
         * check, mirroring Python's is_admin(actor.user_type) bypass. The JWT has
         * no admin claim; job.manage is the existing admin-only signal — Auth
         * Service grants it solely to is_admin roles (no module grants it).
         */
        private static final String ADMIN_EQUIVALENT_PERMISSION = "job.manage";

        /**
         * History/event action for the automatic SCREENING_SELECTED -> JD_SHARED step.
         */
        static final String JD_SHARE_ACTION = "jd.share";

        /** Decisions that belong to the requisition's assigned hiring manager; see requireHiringManagerOwnership. */
        private static final Set<ApplicationStatusTransition.Action> HIRING_MANAGER_DECISIONS = EnumSet.of(
                        ApplicationStatusTransition.Action.HM_APPROVE,
                        ApplicationStatusTransition.Action.HM_REJECT,
                        ApplicationStatusTransition.Action.HM_RETURN,
                        ApplicationStatusTransition.Action.L1_SELECT,
                        ApplicationStatusTransition.Action.L1_REJECT,
                        ApplicationStatusTransition.Action.L2_SELECT,
                        ApplicationStatusTransition.Action.L2_REJECT,
                        ApplicationStatusTransition.Action.NO_SHOW,
                        ApplicationStatusTransition.Action.CANDIDATE_NO_SHOW);

        private final ApplicationRepository applicationRepository;
        private final ApplicationMapper applicationMapper;
        private final DocumentServiceClient documentServiceClient;
        private final ApplicationStatusHistoryRepository statusHistoryRepository;
        private final CandidateServiceClient candidateServiceClient;
        private final JobServiceClient jobServiceClient;
        private final PublicTokenService publicTokenService;
        private final CurrentRequestTokenResolver tokenResolver;
        private final ApplicationEventPublisher eventPublisher;
        private LogisticsEmailService logisticsEmailService;

        @Autowired(required = false)
        public void setLogisticsEmailService(LogisticsEmailService logisticsEmailService) {
                this.logisticsEmailService = logisticsEmailService;
        }

        /**
         * Whether a logged-in user may still take l1.feedback / l2.feedback
         * directly. True only while a pre-Part-B interview-service image is
         * running, which syncs with the panelist's token. False (the default)
         * leaves Interview Service's signed event as the only way into the
         * feedback states.
         */
        private final boolean interviewFeedbackUserActionsEnabled;

        /** Outside Spring (unit tests): the default, user feedback actions refused. */
        public ApplicationService(
                        ApplicationRepository applicationRepository,
                        ApplicationMapper applicationMapper,
                        DocumentServiceClient documentServiceClient,
                        ApplicationStatusHistoryRepository statusHistoryRepository,
                        CandidateServiceClient candidateServiceClient,
                        JobServiceClient jobServiceClient,
                        PublicTokenService publicTokenService,
                        CurrentRequestTokenResolver tokenResolver,
                        ApplicationEventPublisher eventPublisher) {
                this(applicationRepository, applicationMapper, documentServiceClient, statusHistoryRepository,
                                candidateServiceClient, jobServiceClient, publicTokenService, tokenResolver,
                                eventPublisher, false);
        }

        @Autowired
        public ApplicationService(
                        ApplicationRepository applicationRepository,
                        ApplicationMapper applicationMapper,
                        DocumentServiceClient documentServiceClient,
                        ApplicationStatusHistoryRepository statusHistoryRepository,
                        CandidateServiceClient candidateServiceClient,
                        JobServiceClient jobServiceClient,
                        PublicTokenService publicTokenService,
                        CurrentRequestTokenResolver tokenResolver,
                        ApplicationEventPublisher eventPublisher,
                        @Value("${application.interview-feedback.user-actions-enabled:false}") boolean interviewFeedbackUserActionsEnabled) {
                this.applicationRepository = applicationRepository;
                this.applicationMapper = applicationMapper;
                this.documentServiceClient = documentServiceClient;
                this.statusHistoryRepository = statusHistoryRepository;
                this.candidateServiceClient = candidateServiceClient;
                this.jobServiceClient = jobServiceClient;
                this.publicTokenService = publicTokenService;
                this.tokenResolver = tokenResolver;
                this.eventPublisher = eventPublisher;
                this.interviewFeedbackUserActionsEnabled = interviewFeedbackUserActionsEnabled;
        }

        // ------------------------------------------------------------- creation

        public ApplicationResponse create(CreateApplicationRequest request) {

                String tenantId = getCurrentTenantId();
                String bearer = requireForwardableToken();

                CandidateSummary candidateSummary = candidateServiceClient
                                .findCandidate(request.getCandidateId(), bearer)
                                .orElseThrow(() -> new InvalidApplicationReferenceException(
                                                "candidateId " + request.getCandidateId()
                                                                + " does not exist in this tenant"));

                JobSummary jobSummary = jobServiceClient
                                .findJob(request.getJobId(), bearer)
                                .orElseThrow(() -> new InvalidApplicationReferenceException(
                                                "jobId " + request.getJobId()
                                                                + " does not exist in this tenant"));

                if (applicationRepository
                                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                                                request.getCandidateId(),
                                                request.getJobId(),
                                                tenantId)) {

                        publishOperationFailed(
                                        null,
                                        tenantId,
                                        "APPLICATION_CREATION_FAILED",
                                        null,
                                        "candidateId=" + request.getCandidateId() + ",jobId=" + request.getJobId(),
                                        "Candidate has already applied to this job");
                        throw new DuplicateApplicationException(
                                        "Candidate has already applied to this job");
                }

                Application application = new Application();

                application.setTenantId(tenantId);
                application.setCandidateId(request.getCandidateId());
                application.setJobId(request.getJobId());
                application.setSource(request.getSource());
                application.setCandidateName(candidateSummary.name());
                application.setJobTitle(jobSummary.title());
                application.setJobDescription(buildJdSummary(jobSummary));
                application.setJdDocumentId(jobSummary.jdDocumentId());

                AuthenticatedUser caller = getAuthenticatedUser();
                String recruiter = request.getRecruiter();
                Integer recruiterUserId = request.getRecruiterUserId();

                if ((recruiter == null || recruiter.isBlank()) && caller != null) {
                        recruiter = caller.username();
                }
                if (recruiterUserId == null && caller != null) {
                        recruiterUserId = caller.userId();
                }

                application.setRecruiter(recruiter);
                application.setRecruiterUserId(recruiterUserId);

                application.setStatus(
                                ApplicationStatus.SCREENING.name());

                boolean uploadInlineResume = request.getResumeDocumentId() == null
                                && request.getResume() != null
                                && !request.getResume().isBlank();

                byte[] decodedResume = uploadInlineResume
                                ? decodeAndValidateResumeBase64(request.getResume())
                                : null;

                if (request.getResumeDocumentId() != null) {

                        if (!documentServiceClient.validateDocumentBelongsToTenant(
                                        request.getResumeDocumentId(),
                                        bearer)) {

                                throw new ApplicationPermissionDeniedException(
                                                "Document does not belong to the authenticated tenant");
                        }

                        application.setResumeDocumentId(
                                        request.getResumeDocumentId());

                } else if (!uploadInlineResume) {

                        application.setResumeDocumentId(null);
                }

                application.setAnswers(
                                request.getAnswers());

                application.setLogistics(
                                request.getLogistics());

                application.setDuplicate(false);

                /*
                 * The application needs a real, persisted ID before it can be used as
                 * Document Service's ownerId — never a fake "temp-UUID". If nothing
                 * below fails, one row is inserted; if it does, this whole method
                 * (class-level @Transactional) rolls the insert back, so no orphan
                 * application is ever left behind.
                 */
                Application savedApplication = applicationRepository.save(application);

                UUID uploadedDocId = null;

                if (uploadInlineResume) {

                        ResumeTypeSniffer.ResumeType resumeType = ResumeTypeSniffer.sniff(decodedResume);

                        DocumentClientResponse docResponse = documentServiceClient.uploadDocument(
                                        "APPLICATION",
                                        savedApplication.getId().toString(),
                                        "RESUME",
                                        "resume." + resumeType.extension(),
                                        resumeType.mediaType(),
                                        decodedResume,
                                        bearer);

                        uploadedDocId = docResponse.documentId();
                        savedApplication.setResumeDocumentId(uploadedDocId);

                        try {

                                savedApplication = applicationRepository.save(savedApplication);

                        } catch (Exception ex) {

                                try {
                                        documentServiceClient.deleteDocument(uploadedDocId, bearer);
                                } catch (Exception cleanupEx) {
                                        // Suppress cleanup failure.
                                }

                                throw ex;
                        }
                }

                recordHistory(
                                savedApplication,
                                null,
                                savedApplication.getStatus(),
                                null,
                                null,
                                currentActorUserId(),
                                currentActorRole(),
                                null);

                AuthenticatedUser authUser = null;
                try {
                        authUser = getAuthenticatedUser();
                } catch (Exception ignored) {
                }
                Integer creatorId = authUser != null ? authUser.userId() : currentActorUserId();
                String creatorName = authUser != null && authUser.username() != null ? authUser.username() : "system";
                String creatorRole = authUser != null && authUser.userType() != null ? authUser.userType() : currentActorRole();

                eventPublisher.publishEvent(
                                new ApplicationCreatedEvent(
                                                savedApplication.getId(),
                                                tenantId,
                                                savedApplication.getCandidateId(),
                                                savedApplication.getJobId(),
                                                creatorId,
                                                creatorName,
                                                creatorRole));

                return applicationMapper.toResponse(
                                savedApplication);
        }

        /**
         * Decodes and validates the request's raw Base64 {@code resume} field.
         * Mirrors candidate-service's own validation (10 MB cap, non-empty).
         */
        private byte[] decodeAndValidateResumeBase64(String resumeBase64) {
                byte[] decoded;
                try {
                        decoded = java.util.Base64.getDecoder().decode(resumeBase64);
                } catch (IllegalArgumentException ex) {
                        throw new IllegalArgumentException("Resume must be valid Base64-encoded data", ex);
                }

                if (decoded.length == 0) {
                        throw new IllegalArgumentException("Resume data is empty");
                }

                if (decoded.length > 10 * 1024 * 1024) {
                        throw new IllegalArgumentException("Resume exceeds maximum allowed size of 10 MB");
                }

                return decoded;
        }

        // ------------------------------------------------------ status updates

        public ApplicationResponse updateStatus(
                        UUID applicationId,
                        ApplicationStatus newStatus,
                        String reason) {
                return applyStatusChange(applicationId, newStatus, reason, true);
        }

        /**
         * @param shareJdOnScreeningSelected whether a genuine move into
         *                                   SCREENING_SELECTED starts JD confirmation.
         *                                   True for single
         *                                   status updates; false for bulk, which —
         *                                   like Python's bulk
         *                                   path — only applies the transition itself.
         */
        private ApplicationResponse applyStatusChange(
                        UUID applicationId,
                        ApplicationStatus newStatus,
                        String reason,
                        boolean shareJdOnScreeningSelected) {

                if (newStatus == null) {

                        throw new InvalidStatusTransitionException(
                                        "Application status is required");
                }

                String tenantId = getCurrentTenantId();

                Application application = findApplication(
                                applicationId,
                                tenantId);

                ApplicationStatus currentStatus = parseStatus(
                                application.getStatus());

                if (currentStatus == newStatus) {

                        requirePermission(
                                        ApplicationStatusTransition.Permission.CAND_MOVE);

                        String fromStatus = application.getStatus();

                        application.setStatus(
                                        newStatus.name());

                        Application savedApplication = applicationRepository.save(application);

                        recordHistory(
                                        savedApplication,
                                        fromStatus,
                                        savedApplication.getStatus(),
                                        null,
                                        null,
                                        currentActorUserId(),
                                        currentActorRole());

                        publishStatusChanged(
                                        savedApplication,
                                        fromStatus,
                                        null);

                        return applicationMapper.toResponse(
                                        savedApplication);
                }

                ApplicationStatusTransition.TransitionRule rule = ApplicationStatusTransition
                                .find(
                                                currentStatus,
                                                newStatus)
                                .orElse(null);

                if (rule == null) {
                        String msg = "Invalid application status transition: " + currentStatus + " -> " + newStatus;
                        publishOperationFailed(
                                        application.getId(),
                                        tenantId,
                                        "APPLICATION_STATUS_CHANGE_FAILED",
                                        currentStatus != null ? currentStatus.name() : null,
                                        newStatus != null ? newStatus.name() : null,
                                        msg);
                        throw new InvalidStatusTransitionException(msg);
                }

                refuseFeedbackActionFromUser(rule.action());

                requirePermission(
                                rule.permission());

                checkHiringManagerOwnershipIfRequired(
                                application,
                                rule.action());

                validateReason(
                                rule,
                                reason);

                validateRescheduleStage(
                                application,
                                rule.action());

                if (rule.action() == ApplicationStatusTransition.Action.HM_RETURN) {
                        application.setJdConfirmedAt(null);
                }

                String fromStatus = application.getStatus();

                application.setStatus(
                                newStatus.name());

                Application savedApplication = applicationRepository.save(application);

                recordHistory(
                                savedApplication,
                                fromStatus,
                                savedApplication.getStatus(),
                                rule.action().getValue(),
                                reason,
                                currentActorUserId(),
                                currentActorRole());

                publishStatusChanged(
                                savedApplication,
                                fromStatus,
                                rule.action().getValue());

                if (shareJdOnScreeningSelected) {
                        savedApplication = shareJdIfEnteringScreeningSelected(
                                        savedApplication,
                                        fromStatus);
                }

                return applicationMapper.toResponse(
                                savedApplication);
        }

        public ApplicationResponse updateStatus(
                        UUID applicationId,
                        ApplicationStatusTransition.Action action,
                        String reason) {

                if (action == null) {

                        throw new InvalidStatusTransitionException(
                                        "Application action is required");
                }

                String tenantId = getCurrentTenantId();

                Application application = findApplication(
                                applicationId,
                                tenantId);

                refuseFeedbackActionFromUser(action);

                ApplicationStatus currentStatus = parseStatus(
                                application.getStatus());

                ApplicationStatusTransition.TransitionRule rule = ApplicationStatusTransition
                                .find(
                                                currentStatus,
                                                action)
                                .orElse(null);

                if (rule == null) {
                        Optional<ApplicationStatusTransition.TransitionRule> targetRule =
                                        ApplicationStatusTransition.findRuleLeadingTo(currentStatus, action);
                        if (targetRule.isPresent()) {
                                ApplicationStatusTransition.TransitionRule idempotentRule = targetRule.get();
                                requirePermission(idempotentRule.permission());
                                checkHiringManagerOwnershipIfRequired(application, action);
                                return applicationMapper.toResponse(application);
                        }

                        String msg = "Invalid application action '"
                                        + action.getValue()
                                        + "' from status "
                                        + currentStatus;
                        publishOperationFailed(
                                        application.getId(),
                                        tenantId,
                                        "APPLICATION_" + action.name() + "_FAILED",
                                        currentStatus != null ? currentStatus.name() : null,
                                        action.getValue(),
                                        msg);
                        throw new InvalidStatusTransitionException(msg);
                }

                requirePermission(
                                rule.permission());

                checkHiringManagerOwnershipIfRequired(
                                application,
                                action);

                validateReason(
                                rule,
                                reason);

                validateRescheduleStage(
                                application,
                                action);

                if (action == ApplicationStatusTransition.Action.HM_RETURN) {
                        application.setJdConfirmedAt(null);
                }

                String fromStatus = application.getStatus();

                application.setStatus(
                                rule.to().name());

                Application savedApplication = applicationRepository.save(application);

                recordHistory(
                                savedApplication,
                                fromStatus,
                                savedApplication.getStatus(),
                                action.getValue(),
                                reason,
                                currentActorUserId(),
                                currentActorRole());

                publishStatusChanged(
                                savedApplication,
                                fromStatus,
                                action.getValue());

                savedApplication = shareJdIfEnteringScreeningSelected(
                                savedApplication,
                                fromStatus);

                return applicationMapper.toResponse(
                                savedApplication);
        }

        public ApplicationResponse updateStatus(
                        UUID applicationId,
                        String action,
                        String reason) {

                if (action == null || action.isBlank()) {

                        throw new InvalidStatusTransitionException(
                                        "Application action is required");
                }

                ApplicationStatusTransition.Action parsedAction = ApplicationStatusTransition.Action
                                .fromValue(action)
                                .orElseThrow(() -> new InvalidStatusTransitionException(
                                                "Unknown application action: "
                                                                + action));

                return updateStatus(
                                applicationId,
                                parsedAction,
                                reason);
        }

        /**
         * Upper bound on one bulk request. Selections are made on one page of
         * the Candidates table, so this only has to exceed a page; it stops a
         * hand-built request pushing thousands of rows through one call.
         */
        public static final int MAX_BULK_APPLICATIONS = 500;

        /**
         * Moves many applications to one target status.
         *
         * Every row goes through updateStatus(...), so the transition graph,
         * permissions, hiring-manager ownership and reason rules are exactly
         * the ones a single move enforces. A bulk move carries no reason, so
         * reason-required transitions are refused and must be done one by one.
         *
         * Rows the workflow refuses are skipped and reported rather than
         * failing the batch: a selection spans applications at different
         * stages, and aborting on the first ineligible one would make the
         * operation unusable. Rows already at the target are left untouched.
         */
        public Map<String, Object> bulkUpdateStatus(
                        List<UUID> applicationIds,
                        String targetStatus) {

                List<UUID> ids = applicationIds == null
                                ? List.of()
                                : applicationIds.stream()
                                                .filter(Objects::nonNull)
                                                .distinct()
                                                .toList();

                if (ids.isEmpty()) {
                        throw new IllegalArgumentException(
                                        "No applications selected");
                }

                if (ids.size() > MAX_BULK_APPLICATIONS) {
                        throw new IllegalArgumentException(
                                        ids.size()
                                                        + " applications selected — the most that can be changed at once is "
                                                        + MAX_BULK_APPLICATIONS);
                }

                if (targetStatus == null || targetStatus.isBlank()) {
                        throw new InvalidStatusTransitionException(
                                        "Application status is required");
                }

                ApplicationStatus target = parseStatus(targetStatus.trim());

                String tenantId = getCurrentTenantId();

                Map<UUID, Application> applicationsById = new HashMap<>();

                for (Application application : applicationRepository
                                .findAllByTenantIdAndIdIn(tenantId, ids)) {
                        applicationsById.put(application.getId(), application);
                }

                int affected = 0;
                int unchanged = 0;
                List<Map<String, Object>> skipped = new ArrayList<>();

                for (UUID id : ids) {

                        Application application = applicationsById.get(id);

                        if (application == null) {
                                skipped.add(Map.of(
                                                "id", id,
                                                "reason", "Application not found"));
                                continue;
                        }

                        if (target.name().equals(application.getStatus())) {
                                unchanged++;
                                continue;
                        }

                        try {
                                applyStatusChange(id, target, null, false);
                                affected++;
                        } catch (InvalidStatusTransitionException
                                        | ApplicationPermissionDeniedException
                                        | InvalidApplicationReferenceException exception) {
                                skipped.add(Map.of(
                                                "id", id,
                                                "reason", Objects.requireNonNullElse(
                                                                exception.getMessage(),
                                                                "Operation not allowed")));
                        }
                }

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("affected", affected);
                result.put("unchanged", unchanged);
                result.put("skipped", skipped);

                return result;
        }

        /**
         * Returns workflow actions that are valid for the application's current
         * status and permitted for the authenticated user.
         *
         * The same transition graph and permission values used by updateStatus(...)
         * are used here so the frontend cannot display an action that the backend
         * would reject.
         */
        public List<java.util.Map<String, Object>> getAvailableActions(
                        UUID applicationId) {

                String tenantId = getCurrentTenantId();

                Application application = findApplication(
                                applicationId,
                                tenantId);

                ApplicationStatus currentStatus = parseStatus(
                                application.getStatus());

                AuthenticatedUser authenticatedUser = getAuthenticatedUser();

                Set<String> userPermissions = authenticatedUser.permissions();

                List<java.util.Map.Entry<ApplicationStatusTransition.Action, ApplicationStatusTransition.TransitionRule>> permitted = java.util.Arrays
                                .stream(
                                                ApplicationStatusTransition.Action.values())
                                .map(action -> ApplicationStatusTransition
                                                .find(currentStatus, action)
                                                .map(rule -> java.util.Map.entry(action, rule))
                                                .orElse(null))
                                .filter(java.util.Objects::nonNull)
                                .filter(entry -> !isRefusedFeedbackAction(entry.getKey()))
                                .filter(entry -> {
                                        ApplicationStatusTransition.Permission permission = entry.getValue()
                                                        .permission();

                                        return permission != null
                                                        && userPermissions != null
                                                        && userPermissions.contains(
                                                                        permission.getValue());
                                })
                                .toList();

                // HM decisions get the same ownership rule as updateStatus, so
                // a hiring manager is never offered a decision on someone
                // else's requisition. The job is looked up only when an HM
                // decision is actually on offer; a Job Service failure
                // propagates rather than being read as permission.
                boolean offersHmDecision = permitted.stream()
                                .anyMatch(entry -> isHiringManagerDecision(entry.getKey()));
                boolean mayDecideAsHiringManager = offersHmDecision
                                && mayDecideAsHiringManager(application, authenticatedUser);

                return permitted.stream()
                                .filter(entry -> !isHiringManagerDecision(entry.getKey())
                                                || mayDecideAsHiringManager)
                                .filter(entry -> isActionValidForReschedule(application, entry.getKey()))
                                .map(entry -> {
                                        ApplicationStatusTransition.Action action = entry.getKey();

                                        ApplicationStatusTransition.TransitionRule rule = entry.getValue();

                                        return java.util.Map.<String, Object>of(
                                                        "action",
                                                        action.getValue(),
                                                        "target",
                                                        rule.to().name(),
                                                        "permission",
                                                        rule.permission().getValue(),
                                                        "reasonRequired",
                                                        rule.reasonRequired());
                                })
                                .toList();
        }

        // -------------------------------------------------------------- reads

        public ApplicationResponse getById(
                        UUID applicationId) {

                String tenantId = getCurrentTenantId();

                Application application = findApplication(
                                applicationId,
                                tenantId);

                return applicationMapper.toResponse(
                                application);
        }

        public List<ApplicationResponse> getAll() {

                String tenantId = getCurrentTenantId();

                return applicationRepository
                                .findAllByTenantIdOrderByUpdatedAtDescCreatedAtDesc(tenantId)
                                .stream()
                                .map(applicationMapper::toResponse)
                                .toList();
        }

        /**
         * Returns applications filtered by their pipeline status.
         *
         * Application Service is the authoritative owner of application
         * pipeline state, so status filtering belongs here rather than in
         * Candidate Service.
         */
        public List<ApplicationResponse> getByStatus(String status) {

                if (status == null || status.isBlank()) {
                        throw new IllegalArgumentException(
                                        "status is required");
                }

                String tenantId = getCurrentTenantId();

                return applicationRepository
                                .findAllByTenantIdAndStatusOrderByUpdatedAtDescCreatedAtDesc(tenantId, status)
                                .stream()
                                .map(applicationMapper::toResponse)
                                .toList();
        }

        /**
         * Returns applications for a specific job in the authenticated tenant.
         */
        public List<ApplicationResponse> getByJobId(UUID jobId) {

                if (jobId == null) {
                        throw new InvalidApplicationReferenceException(
                                        "jobId is required");
                }

                String tenantId = getCurrentTenantId();

                return applicationRepository
                                .findAllByTenantIdAndJobIdOrderByUpdatedAtDescCreatedAtDesc(tenantId, jobId)
                                .stream()
                                .map(applicationMapper::toResponse)
                                .toList();
        }

        /**
         * Returns applications for a specific candidate in the authenticated tenant.
         */
        public List<ApplicationResponse> getByCandidateId(Integer candidateId) {

                if (candidateId == null) {
                        throw new InvalidApplicationReferenceException(
                                        "candidateId is required");
                }

                String tenantId = getCurrentTenantId();

                return applicationRepository
                                .findAllByTenantIdAndCandidateIdOrderByUpdatedAtDescCreatedAtDesc(tenantId, candidateId)
                                .stream()
                                .map(applicationMapper::toResponse)
                                .toList();
        }

        /**
         * Returns all applications for a batch of candidate IDs in the
         * authenticated tenant.
         *
         * This is intentionally batch-oriented so callers can enrich a page
         * of candidates with application data using one Application Service
         * lookup instead of one lookup per candidate. A candidate may have
         * multiple applications, so all matching application rows are returned.
         */
        public List<ApplicationResponse> getByCandidateIds(List<Integer> candidateIds) {

                if (candidateIds == null || candidateIds.isEmpty()) {
                        return List.of();
                }

                String tenantId = getCurrentTenantId();

                return applicationRepository
                                .findAllByTenantIdAndCandidateIdInOrderByUpdatedAtDescCreatedAtDesc(tenantId, candidateIds)
                                .stream()
                                .map(applicationMapper::toResponse)
                                .toList();
        }

        public List<ApplicationResponse> getByRecruiter(String recruiter) {
                if (recruiter == null || recruiter.isBlank()) {
                        throw new InvalidApplicationReferenceException("recruiter is required");
                }
                String tenantId = getCurrentTenantId();
                return applicationRepository
                                .findAllByTenantIdAndRecruiterOrderByUpdatedAtDescCreatedAtDesc(tenantId, recruiter)
                                .stream()
                                .map(applicationMapper::toResponse)
                                .toList();
        }

        public List<ApplicationResponse> getByRecruiterUserId(Integer recruiterUserId) {
                if (recruiterUserId == null) {
                        throw new InvalidApplicationReferenceException("recruiterUserId is required");
                }
                String tenantId = getCurrentTenantId();
                return applicationRepository
                                .findAllByTenantIdAndRecruiterUserIdOrderByUpdatedAtDescCreatedAtDesc(tenantId, recruiterUserId)
                                .stream()
                                .map(applicationMapper::toResponse)
                                .toList();
        }

        /**
         * Resolves the application for an exact candidate/job pair in the
         * authenticated tenant. Pipeline state belongs to Application Service,
         * so callers do not derive application identity from Candidate Service.
         */
        public ApplicationResponse getByCandidateAndJob(
                        Integer candidateId,
                        UUID jobId) {

                if (candidateId == null) {
                        throw new InvalidApplicationReferenceException(
                                        "candidateId is required");
                }

                if (jobId == null) {
                        throw new InvalidApplicationReferenceException(
                                        "jobId is required");
                }

                String tenantId = getCurrentTenantId();

                Application application = applicationRepository
                                .findByCandidateIdAndJobIdAndTenantId(
                                                candidateId,
                                                jobId,
                                                tenantId)
                                .orElseThrow(() -> new ApplicationNotFoundException(
                                                "Application not found for candidateId "
                                                                + candidateId
                                                                + " and jobId "
                                                                + jobId));

                return applicationMapper.toResponse(
                                application);
        }

        /**
         * Applications of the authenticated candidate. Identity is the JWT's
         * candidateId claim and tenant the JWT's tenantId — never a request
         * parameter, header or email lookup.
         */
        public List<CandidatePortalApplicationResponse> getMyApplications() {
                Integer candidateId = requireBoundCandidateId();
                String tenantId = getCurrentTenantId();

                return applicationRepository
                                .findAllByTenantIdAndCandidateIdOrderByUpdatedAtDescCreatedAtDesc(tenantId, candidateId)
                                .stream()
                                .map(CandidatePortalApplicationResponse::from)
                                .toList();
        }

        /**
         * One application of the authenticated candidate. Another candidate's
         * application, another tenant's, and a missing one all get the same 404.
         */
        public CandidatePortalApplicationResponse getMyApplication(UUID applicationId) {
                if (applicationId == null) {
                        throw new InvalidApplicationReferenceException("applicationId is required");
                }

                Integer candidateId = requireBoundCandidateId();
                String tenantId = getCurrentTenantId();

                return applicationRepository
                                .findByIdAndTenantId(applicationId, tenantId)
                                .filter(application -> candidateId.equals(application.getCandidateId()))
                                .map(this::toCandidatePortalResponse)
                                .orElseThrow(() -> new ApplicationNotFoundException(
                                                "Application not found with id: " + applicationId));
        }

        /**
         * The candidate portal is CANDIDATE-only and needs a bound candidate
         * identity: staff tokens (even with candidate_portal.view) and
         * candidate accounts not yet bound by provisioning are refused.
         */
        private Integer requireBoundCandidateId() {
                AuthenticatedUser user = getAuthenticatedUser();

                if (!user.isBoundCandidate()) {
                        throw new ApplicationPermissionDeniedException(
                                        "The candidate portal requires a candidate account linked to a candidate profile.");
                }

                return user.candidateId();
        }

        /**
         * Only for an application the authenticated candidate has been verified
         * to own (getMyApplication): the job details come from job-service's
         * candidate-safe view, fetched with this service's own token, so the
         * candidate's token never reads a job directly. The internal salary
         * budget is not part of that view and is never shown to candidates.
         */
        private CandidatePortalApplicationResponse toCandidatePortalResponse(Application application) {
                String location = null;
                String experience = null;
                String shift = null;
                String skills = null;
                String description = application.getJobDescription();
                java.util.Map<String, Object> engagement = null;

                if (application.getJobId() != null) {
                        Optional<JobSummary> jobOpt = jobServiceClient.findCandidateJobView(
                                        application.getJobId(), application.getTenantId(), application.getId());
                        if (jobOpt.isPresent()) {
                                JobSummary job = jobOpt.get();
                                if ((application.getJobTitle() == null || application.getJobTitle().isBlank()
                                                || "Position".equalsIgnoreCase(
                                                                application.getJobTitle().trim()))
                                                && job.title() != null && !job.title().isBlank()) {
                                        application.setJobTitle(job.title());
                                        applicationRepository.save(application);
                                }
                                if (description == null || description.isBlank()) {
                                        description = buildJdSummary(job);
                                        application.setJobDescription(description);
                                        application.setJdDocumentId(job.jdDocumentId());
                                        applicationRepository.save(application);
                                }
                                location = job.location();
                                if (job.workMode() != null && !job.workMode().isBlank()) {
                                        location = (location != null && !location.isBlank())
                                                        ? location + " (" + job.workMode() + ")"
                                                        : job.workMode();
                                }
                                if (job.minExperienceYears() != null || job.maxExperienceYears() != null) {
                                        if (job.minExperienceYears() != null
                                                        && job.maxExperienceYears() != null) {
                                                experience = job.minExperienceYears() + "–"
                                                                + job.maxExperienceYears() + " yrs";
                                        } else if (job.minExperienceYears() != null) {
                                                experience = job.minExperienceYears() + "+ yrs";
                                        } else {
                                                experience = "Up to " + job.maxExperienceYears() + " yrs";
                                        }
                                }
                                shift = job.shiftTimings();
                                // Candidate-safe from job-service; CandidatePortalApplicationResponse re-filters it (allow-list).
                                engagement = job.engagement();
                                if (job.skills() != null && !job.skills().isEmpty()) {
                                        skills = String.join(", ", job.skills());
                                } else if (job.mustHave() != null && !job.mustHave().isBlank()) {
                                        skills = job.mustHave();
                                }
                        }
                }

                return CandidatePortalApplicationResponse.from(
                                application,
                                location,
                                experience,
                                null,
                                shift,
                                skills,
                                description,
                                engagement);
        }

        public PublicActionResponse respondToMyJdConfirmation(
                        UUID applicationId,
                        JdConfirmationRequest request) {
                if (applicationId == null) {
                        throw new InvalidApplicationReferenceException("applicationId is required");
                }

                Integer candidateId = requireBoundCandidateId();
                AuthenticatedUser actor = getAuthenticatedUser();
                String tenantId = getCurrentTenantId();

                Application application = applicationRepository
                                .findByIdAndTenantId(applicationId, tenantId)
                                .orElseThrow(() -> new ApplicationNotFoundException(
                                                "Application not found with id: " + applicationId));

                if (!candidateId.equals(application.getCandidateId())) {
                        throw new ApplicationNotFoundException(
                                        "Application not found with id: " + applicationId);
                }

                String current = application.getStatus();
                if (!ApplicationStatus.JD_SHARED.name().equals(current)) {
                        throw new InvalidStatusTransitionException(
                                        "This application is '" + current
                                                        + "', not 'JD_SHARED'. "
                                                        + "There is no JD awaiting confirmation.");
                }

                boolean agree = Boolean.TRUE.equals(request.getAgree());
                if (!agree && (request.getComments() == null || request.getComments().isBlank())) {
                        throw new InvalidStatusTransitionException(
                                        "Comments are required to decline the role.");
                }

                String fromStatus = application.getStatus();
                if (agree) {
                        application.setStatus(ApplicationStatus.JD_CONFIRMED.name());
                        application.setJdConfirmedAt(OffsetDateTime.now());
                } else {
                        application.setStatus(ApplicationStatus.JD_DECLINED.name());
                }

                Application saved = applicationRepository.save(application);

                recordHistory(
                                saved,
                                fromStatus,
                                saved.getStatus(),
                                agree ? "jd_confirm" : "jd_decline",
                                agree ? "Candidate accepted role via Candidate Portal" : request.getComments(),
                                actor.userId(),
                                "CANDIDATE");

                publishStatusChanged(saved, fromStatus, null);
                eventPublisher.publishEvent(
                                new JdConfirmationRespondedEvent(
                                                saved.getId(),
                                                saved.getTenantId(),
                                                agree));

                return new PublicActionResponse(
                                saved.getId(),
                                saved.getStatus(),
                                agree ? "Thank you! You've confirmed the role details."
                                                : "Thank you. We've recorded that you declined this role.");
        }

        public List<ApplicationTimelineEntryResponse> getTimeline(
                        UUID applicationId) {

                String tenantId = getCurrentTenantId();

                findApplication(
                                applicationId,
                                tenantId);

                return statusHistoryRepository
                                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                                                tenantId,
                                                applicationId)
                                .stream()
                                .map(this::toTimelineEntry)
                                .toList();
        }

        // -------------------------------------------------- public: logistics

        /**
         * Public candidate-facing logistics form.
         *
         * The public token contains the application UUID and is independently
         * signed by PublicTokenService.
         *
         * candidateName/jobTitle come from the display-only snapshot captured at
         * application-creation time (see Application.candidateName/jobTitle) —
         * this public, token-authenticated endpoint has no staff JWT available to
         * look them up live from candidate-service/job-service. Applications
         * created before that snapshot existed fall back to a generic label.
         */
        public LogisticsResponse getLogistics(String token) {

                UUID applicationId = publicTokenService.validateLogisticsToken(token);

                Application application = applicationRepository
                                .findById(applicationId)
                                .orElseThrow(() -> new ApplicationNotFoundException(
                                                "Application not found"));

                String candidateName = application.getCandidateName() != null
                                ? application.getCandidateName()
                                : "Candidate";

                String jobTitle = application.getJobTitle() != null
                                ? application.getJobTitle()
                                : "Position";

                return new LogisticsResponse(
                                application.getId(),
                                candidateName,
                                jobTitle,
                                application.getLogisticsSubmittedAt() != null,
                                application.getLogistics(),
                                application.getLogisticsSubmittedAt(),
                                application.getStatus());
        }

        /**
         * Candidate-facing, public-token-authenticated logistics submission.
         */
        public PublicActionResponse submitLogistics(
                        String token,
                        LogisticsSubmitRequest request) {

                UUID applicationId = publicTokenService.validateLogisticsToken(token);

                Application application = applicationRepository
                                .findById(applicationId)
                                .orElseThrow(() -> new ApplicationNotFoundException(
                                                "Application not found"));

                application.setLogistics(
                                toLogisticsJson(request));

                application.setLogisticsSubmittedAt(
                                OffsetDateTime.now());

                String fromStatus = application.getStatus();

                boolean transitioned = ApplicationStatus.SCREENING_SELECTED
                                .name()
                                .equals(fromStatus);

                if (transitioned) {

                        application.setStatus(
                                        ApplicationStatus.JD_SHARED.name());
                }

                Application saved = applicationRepository.save(
                                application);

                if (transitioned) {

                        recordHistory(
                                        saved,
                                        fromStatus,
                                        saved.getStatus(),
                                        "logistics.submit",
                                        null,
                                        null,
                                        "candidate");

                        publishStatusChanged(
                                        saved,
                                        fromStatus,
                                        "logistics.submit",
                                        null);
                }

                eventPublisher.publishEvent(
                                new LogisticsSubmittedEvent(
                                                saved.getId(),
                                                saved.getTenantId()));

                if (logisticsEmailService != null) {
                        try {
                                logisticsEmailService.sendLogisticsSubmittedEmails(saved, request);
                        } catch (Exception ignored) {
                                // Mail delivery failures must never fail logistics submission
                        }
                }

                return new PublicActionResponse(
                                saved.getId(),
                                saved.getStatus(),
                                "Thanks — your details have been recorded.");
        }


        // ------------------------------------------------------------ resume

        public DownloadedDocument getResume(
                        UUID applicationId) {

                String tenantId = getCurrentTenantId();

                Application application = findApplication(
                                applicationId,
                                tenantId);

                if (application.getResumeDocumentId() == null) {

                        throw new DocumentNotFoundException(
                                        "Application has no resume document attached");
                }

                return documentServiceClient.downloadDocument(
                                application.getResumeDocumentId(),
                                requireForwardableToken());
        }

        // ------------------------------------------------------------- helpers

        private Application findApplication(
                        UUID applicationId,
                        String tenantId) {

                return applicationRepository
                                .findByIdAndTenantId(
                                                applicationId,
                                                tenantId)
                                .orElseThrow(() -> new ApplicationNotFoundException(
                                                "Application not found"));
        }

        private AuthenticatedUser getAuthenticatedUser() {

                Authentication authentication = SecurityContextHolder
                                .getContext()
                                .getAuthentication();

                if (authentication == null
                                || !authentication.isAuthenticated()
                                || !(authentication.getPrincipal() instanceof AuthenticatedUser authenticatedUser)) {

                        throw new IllegalStateException(
                                        "Authenticated user is required");
                }

                return authenticatedUser;
        }

        private String getCurrentTenantId() {

                AuthenticatedUser authenticatedUser = getAuthenticatedUser();

                String tenantId = authenticatedUser.tenantId();

                if (tenantId == null
                                || tenantId.isBlank()) {

                        throw new IllegalStateException(
                                        "Authenticated user has no tenant");
                }

                return tenantId;
        }

        private Integer currentActorUserId() {
                return getAuthenticatedUser().userId();
        }

        private String currentActorRole() {
                return getAuthenticatedUser().userType();
        }

        private String requireForwardableToken() {

                return tokenResolver
                                .currentBearerToken()
                                .orElseThrow(() -> new IllegalStateException(
                                                "No forwardable access token found on the current request"));
        }

        private void requirePermission(
                        ApplicationStatusTransition.Permission permission) {

                if (permission == null) {

                        throw new ApplicationPermissionDeniedException(
                                        "Application workflow permission is not defined");
                }

                AuthenticatedUser authenticatedUser = getAuthenticatedUser();

                Set<String> userPermissions = authenticatedUser.permissions();

                String requiredPermission = permission.getValue();

                if (userPermissions == null
                                || !userPermissions.contains(
                                                requiredPermission)) {

                        throw new ApplicationPermissionDeniedException(
                                        "Permission denied. Required permission: "
                                                        + requiredPermission);
                }
        }

        /**
         * Python {@code _enter_screening_selected} non-logistics path: moving
         * into SCREENING_SELECTED automatically transitions the application
         * directly to JD_SHARED so the candidate can review the job description
         * inside their authenticated portal.
         */
        private Application shareJdIfEnteringScreeningSelected(
                        Application application,
                        String fromStatus) {
                String screeningSelected = ApplicationStatus.SCREENING_SELECTED.name();

                if (!screeningSelected.equals(application.getStatus())
                                || screeningSelected.equals(fromStatus)) {
                        return application;
                }

                application.setStatus(
                                ApplicationStatus.JD_SHARED.name());

                if (application.getJobDescription() == null && tokenResolver.currentBearerToken().isPresent()) {
                        try {
                                jobServiceClient.findJob(application.getJobId(),
                                                tokenResolver.currentBearerToken().get())
                                                .ifPresent(job -> {
                                                        application.setJobDescription(buildJdSummary(job));
                                                        application.setJdDocumentId(job.jdDocumentId());
                                                });
                        } catch (Exception ex) {
                                // Gracefully proceed if job service is temporarily unreachable
                        }
                }

                Application saved = applicationRepository.save(application);

                recordHistory(
                                saved,
                                screeningSelected,
                                saved.getStatus(),
                                JD_SHARE_ACTION,
                                null,
                                currentActorUserId(),
                                currentActorRole());

                publishStatusChanged(
                                saved,
                                screeningSelected,
                                JD_SHARE_ACTION);

                return saved;
        }

        private String buildJdSummary(JobSummary jobSummary) {
                if (jobSummary == null) {
                        return null;
                }
                StringBuilder sb = new StringBuilder();
                if (jobSummary.description() != null && !jobSummary.description().isBlank()) {
                        sb.append(jobSummary.description().trim());
                }
                if (jobSummary.responsibilities() != null && !jobSummary.responsibilities().isBlank()) {
                        if (!sb.isEmpty())
                                sb.append("\n\n");
                        sb.append("Key Responsibilities:\n").append(jobSummary.responsibilities().trim());
                }
                if (jobSummary.mustHave() != null && !jobSummary.mustHave().isBlank()) {
                        if (!sb.isEmpty())
                                sb.append("\n\n");
                        sb.append("Required Qualifications & Skills:\n").append(jobSummary.mustHave().trim());
                }
                if (jobSummary.niceToHave() != null && !jobSummary.niceToHave().isBlank()) {
                        if (!sb.isEmpty())
                                sb.append("\n\n");
                        sb.append("Nice to Have:\n").append(jobSummary.niceToHave().trim());
                }
                return !sb.isEmpty() ? sb.toString() : null;
        }

        /**
         * Whether requireHiringManagerOwnership would let {@code actor} decide.
         * A refusal or an unresolvable job both mean "no"; a Job Service
         * outage is not caught and fails the caller instead.
         */
        private boolean mayDecideAsHiringManager(
                        Application application,
                        AuthenticatedUser actor) {
                try {
                        requireHiringManagerOwnership(application, actor);
                        return true;
                } catch (ApplicationPermissionDeniedException
                                | InvalidApplicationReferenceException refused) {
                        return false;
                }
        }

        private static boolean isHiringManagerDecision(
                        ApplicationStatusTransition.Action action) {
                return HIRING_MANAGER_DECISIONS.contains(action);
        }

        private boolean isRefusedFeedbackAction(
                        ApplicationStatusTransition.Action action) {
                return !interviewFeedbackUserActionsEnabled
                                && (action == ApplicationStatusTransition.Action.L1_FEEDBACK
                                                || action == ApplicationStatusTransition.Action.L2_FEEDBACK);
        }

        private void refuseFeedbackActionFromUser(
                        ApplicationStatusTransition.Action action) {
                if (isRefusedFeedbackAction(action)) {
                        throw new ApplicationPermissionDeniedException(
                                        "This status follows submitted interview feedback and cannot be set directly.");
                }
        }

        private void checkHiringManagerOwnershipIfRequired(
                        Application application,
                        ApplicationStatusTransition.Action action) {

                if (!isHiringManagerDecision(action)) {
                        return;
                }

                requireHiringManagerOwnership(
                                application,
                                getAuthenticatedUser());
        }

        /**
         * The single HM-decision rule (P1 step 2, extended to the interview
         * decisions in Part B), shared by both status-update request forms, bulk
         * status and the available-actions list, in this order:
         * <ol>
         *   <li>a job.manage holder (Auth Service grants it only to admin roles)
         *       may decide on any requisition, without a job lookup;</li>
         *   <li>nobody else may decide on an application they own
         *       (recruiter_user_id): a recruiter never approves their own
         *       candidate, whatever other permission they hold;</li>
         *   <li>a requisition with no hiring manager is decided only by a
         *       job.manage holder;</li>
         *   <li>otherwise only the requisition's assigned hiring manager decides.</li>
         * </ol>
         * Throws otherwise — and never treats a job that cannot be resolved
         * (InvalidApplicationReferenceException) or a Job Service failure
         * (ExternalServiceException) as authorization. The transition's own
         * permission (candidate.hm_review or interview.feedback) is checked
         * separately, before this.
         */
        private void requireHiringManagerOwnership(
                        Application application,
                        AuthenticatedUser actor) {

                if (actor.permissions() != null
                                && actor.permissions().contains(
                                                ADMIN_EQUIVALENT_PERMISSION)) {
                        return;
                }

                if (application.getRecruiterUserId() != null
                                && application.getRecruiterUserId().equals(actor.userId())) {

                        throw new ApplicationPermissionDeniedException(
                                        "You cannot take the hiring-manager decision on a candidate you own.");
                }

                String bearer = requireForwardableToken();

                JobSummary job = jobServiceClient
                                .findJob(
                                                application.getJobId(),
                                                bearer)
                                .orElseThrow(() -> new InvalidApplicationReferenceException(
                                                "jobId "
                                                                + application.getJobId()
                                                                + " referenced by this application no longer exists"));

                Integer assignedHiringManager = job.hiringManagerUserId();

                if (assignedHiringManager == null) {

                        throw new ApplicationPermissionDeniedException(
                                        "No hiring manager is assigned to this requisition; "
                                                        + "only an administrator can take this decision.");
                }

                if (!assignedHiringManager.equals(actor.userId())) {

                        throw new ApplicationPermissionDeniedException(
                                        "You are not the hiring manager assigned to this requisition.");
                }
        }

        private void validateRescheduleStage(
                        Application application,
                        ApplicationStatusTransition.Action action) {

                if (action != ApplicationStatusTransition.Action.L1_SCHEDULE
                                && action != ApplicationStatusTransition.Action.L2_SCHEDULE) {
                        return;
                }

                ApplicationStatus currentStatus = parseStatus(application.getStatus());
                if (currentStatus != ApplicationStatus.CANDIDATE_RESCHEDULE
                                && currentStatus != ApplicationStatus.PANEL_RESCHEDULE) {
                        return;
                }

                List<ApplicationStatusHistory> history = statusHistoryRepository
                                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                                                application.getTenantId(),
                                                application.getId());

                if (history == null || history.isEmpty()) {
                        return;
                }

                ApplicationStatus priorStatus = null;
                for (int i = history.size() - 1; i >= 0; i--) {
                        ApplicationStatusHistory entry = history.get(i);
                        ApplicationStatus from = parseStatus(entry.getFromStatus());
                        if (from != null && from != ApplicationStatus.CANDIDATE_RESCHEDULE
                                        && from != ApplicationStatus.PANEL_RESCHEDULE) {
                                priorStatus = from;
                                break;
                        }
                }

                if (priorStatus != null) {
                        if (action == ApplicationStatusTransition.Action.L1_SCHEDULE
                                        && (priorStatus == ApplicationStatus.L2_SCHEDULE
                                                        || priorStatus == ApplicationStatus.L2_FEEDBACK
                                                        || priorStatus == ApplicationStatus.L2_SELECTED)) {
                                throw new InvalidStatusTransitionException(
                                                "Cannot transition to L1_SCHEDULE from " + currentStatus
                                                                + " because application previously reached " + priorStatus);
                        }
                        if (action == ApplicationStatusTransition.Action.L2_SCHEDULE
                                        && (priorStatus == ApplicationStatus.L1_SCHEDULE
                                                        || priorStatus == ApplicationStatus.L1_FEEDBACK
                                                        || priorStatus == ApplicationStatus.INTERVIEW_READY
                                                        || priorStatus == ApplicationStatus.SCREENING_SELECTED
                                                        || priorStatus == ApplicationStatus.SCREENING)) {
                                throw new InvalidStatusTransitionException(
                                                "Cannot transition to L2_SCHEDULE from " + currentStatus
                                                                + " because application was in " + priorStatus);
                        }
                }
        }

        private boolean isActionValidForReschedule(
                        Application application,
                        ApplicationStatusTransition.Action action) {

                try {
                        validateRescheduleStage(application, action);
                        return true;
                } catch (InvalidStatusTransitionException e) {
                        return false;
                }
        }

        private ApplicationStatus parseStatus(
                        String status) {

                if (status == null
                                || status.isBlank()) {

                        throw new InvalidStatusTransitionException(
                                        "Application has no status");
                }

                try {

                        return ApplicationStatus.valueOf(
                                        status);

                } catch (IllegalArgumentException exception) {

                        throw new InvalidStatusTransitionException(
                                        "Unknown application status: "
                                                        + status);
                }
        }

        private void validateReason(
                        ApplicationStatusTransition.TransitionRule rule,
                        String reason) {

                if (!rule.reasonRequired()) {
                        return;
                }

                if (reason == null
                                || reason.isBlank()) {

                        throw new InvalidStatusTransitionException(
                                        "Reason is required for action: "
                                                        + rule.action().getValue());
                }
        }

        /**
         * Applies a system-invoked transition for a trusted internal caller.
         * There is no staff user, so there is no permission check here: the
         * caller has already been authenticated as a service, resolved the
         * rule from ApplicationStatusTransition and locked the application.
         * Same persistence, history and ApplicationStatusChangedEvent as a
         * staff transition; the actor is recorded as actorUserId = null plus
         * {@code actorRole}, like the candidate's own JD-confirmation answer.
         */
        public Application applySystemTransition(
                        Application application,
                        ApplicationStatusTransition.TransitionRule rule,
                        String reason,
                        String actorRole,
                        String correlationId) {
                String fromStatus = application.getStatus();
                application.setStatus(rule.to().name());
                Application saved = applicationRepository.save(application);
                recordHistory(
                                saved,
                                fromStatus,
                                saved.getStatus(),
                                rule.action().getValue(),
                                reason,
                                null,
                                actorRole,
                                correlationId);
                Integer actorUserId = null;
                String actorName = "SYSTEM";
                String role = actorRole != null ? actorRole.toUpperCase() : "SYSTEM";
                if ("candidate".equalsIgnoreCase(actorRole)) {
                    actorUserId = null; // NEVER assign candidateId to staff actorUserId
                    actorName = "Candidate #" + application.getCandidateId();
                    role = "CANDIDATE";
                }
                publishStatusChanged(saved, fromStatus, rule.action().getValue(), actorUserId, actorName, role);
                return saved;
        }

        private void recordHistory(
                        Application application,
                        String fromStatus,
                        String toStatus,
                        String action,
                        String reason,
                        Integer actorUserId,
                        String actorRole) {
                recordHistory(application, fromStatus, toStatus, action, reason, actorUserId, actorRole, null);
        }

        private void recordHistory(
                        Application application,
                        String fromStatus,
                        String toStatus,
                        String action,
                        String reason,
                        Integer actorUserId,
                        String actorRole,
                        String correlationId) {

                ApplicationStatusHistory history = new ApplicationStatusHistory(
                                application.getId(),
                                application.getTenantId(),
                                fromStatus,
                                toStatus,
                                action,
                                reason,
                                actorUserId,
                                actorRole,
                                correlationId);

                statusHistoryRepository.save(
                                history);
        }

        private ApplicationTimelineEntryResponse toTimelineEntry(
                        ApplicationStatusHistory history) {

                return new ApplicationTimelineEntryResponse(
                                history.getId(),
                                history.getApplicationId(),
                                history.getFromStatus(),
                                history.getToStatus(),
                                history.getAction(),
                                timelineReason(history),
                                history.getActorUserId(),
                                history.getActorRole(),
                                history.getCorrelationId(),
                                history.getCreatedAt());
        }

        /**
         * Interview Service used to send a panelist's scorecard comments as the
         * reason of l1.feedback / l2.feedback (P1 step 3). The timeline is open
         * to every candidate.view holder, including the other panelists, so those
         * reasons are hidden when read. The stored history is not changed.
         */
        private static String timelineReason(
                        ApplicationStatusHistory history) {

                String action = history.getAction();

                if (ApplicationStatusTransition.Action.L1_FEEDBACK.getValue().equals(action)
                                || ApplicationStatusTransition.Action.L2_FEEDBACK.getValue().equals(action)) {

                        return null;
                }

                return history.getReason();
        }

        private void publishOperationFailed(
                        UUID applicationId,
                        String tenantId,
                        String action,
                        String previousStatus,
                        String targetValue,
                        String reason) {
                AuthenticatedUser user = null;
                try {
                        user = getAuthenticatedUser();
                } catch (Exception ignored) {
                }
                Integer actorUserId = user != null ? user.userId() : null;
                String actorName = user != null ? user.username() : null;
                String actorRole = user != null ? user.userType() : null;

                eventPublisher.publishEvent(
                                new ApplicationOperationFailedEvent(
                                                applicationId,
                                                tenantId != null ? tenantId : "default",
                                                action,
                                                previousStatus,
                                                targetValue,
                                                reason,
                                                actorUserId,
                                                actorName,
                                                actorRole));
        }

        private void publishStatusChanged(
                        Application application,
                        String fromStatus,
                        String action) {
                AuthenticatedUser user = null;
                try {
                        user = getAuthenticatedUser();
                } catch (Exception ignored) {
                }
                Integer actorUserId = user != null ? user.userId() : null;
                String actorName = user != null ? user.username() : null;
                String actorRole = user != null ? user.userType() : null;
                publishStatusChanged(
                                application,
                                fromStatus,
                                action,
                                actorUserId,
                                actorName,
                                actorRole);
        }

        private void publishStatusChanged(
                        Application application,
                        String fromStatus,
                        String action,
                        Integer actorUserId) {
                AuthenticatedUser user = null;
                try {
                        user = getAuthenticatedUser();
                } catch (Exception ignored) {
                }
                String actorName = user != null ? user.username() : null;
                String actorRole = user != null ? user.userType() : null;
                publishStatusChanged(
                                application,
                                fromStatus,
                                action,
                                actorUserId,
                                actorName,
                                actorRole);
        }

        private void publishStatusChanged(
                        Application application,
                        String fromStatus,
                        String action,
                        Integer actorUserId,
                        String actorName,
                        String actorRole) {
                eventPublisher.publishEvent(
                                new ApplicationStatusChangedEvent(
                                                application.getId(),
                                                application.getTenantId(),
                                                fromStatus,
                                                application.getStatus(),
                                                action,
                                                actorUserId,
                                                actorName,
                                                actorRole));
        }

        private String toLogisticsJson(
                        LogisticsSubmitRequest request) {

                StringBuilder json = new StringBuilder("{");

                appendField(
                                json,
                                "hasLaptop",
                                request.getHasLaptop(),
                                true);

                appendField(
                                json,
                                "engagementType",
                                request.getEngagementType(),
                                false);

                appendField(
                                json,
                                "availabilityHoursPerWeek",
                                request.getAvailabilityHoursPerWeek(),
                                true);

                appendField(
                                json,
                                "workMode",
                                request.getWorkMode(),
                                false);

                appendField(
                                json,
                                "connectivityConfirmed",
                                request.getConnectivityConfirmed(),
                                true);

                appendField(
                                json,
                                "notes",
                                request.getNotes(),
                                false);

                appendField(
                                json,
                                "wifiBandwidthMbps",
                                request.getWifiBandwidthMbps(),
                                true);

                appendField(
                                json,
                                "powerBackupAvailable",
                                request.getPowerBackupAvailable(),
                                true);

                appendField(
                                json,
                                "dedicatedWorkspace",
                                request.getDedicatedWorkspace(),
                                true);

                appendField(
                                json,
                                "laptopRamGb",
                                request.getLaptopRamGb(),
                                true);

                appendField(
                                json,
                                "laptopOs",
                                request.getLaptopOs(),
                                false);

                if (json.charAt(
                                json.length() - 1) == ',') {

                        json.setLength(
                                        json.length() - 1);
                }

                json.append("}");

                return json.toString();
        }

        private void appendField(
                        StringBuilder json,
                        String name,
                        Object value,
                        boolean raw) {

                json.append('"')
                                .append(name)
                                .append('"')
                                .append(':');

                if (value == null) {

                        json.append("null");

                } else if (raw) {

                        json.append(value);

                } else {

                        json.append('"')
                                        .append(
                                                        value.toString()
                                                                        .replace(
                                                                                        "\"",
                                                                                        "\\\""))
                                        .append('"');
                }

                json.append(',');
        }
}