package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.client.audit.AuditClient;
import com.handigital.talenthiring.jobservice.client.audit.AuditEventPayload;

import com.handigital.talenthiring.jobservice.dto.*;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.HiringLevel;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.exception.DuplicateRecruiterAssignmentException;
import com.handigital.talenthiring.jobservice.exception.InvalidJobStatusTransitionException;
import com.handigital.talenthiring.jobservice.exception.InvalidRequestParameterException;
import com.handigital.talenthiring.jobservice.exception.JobNotEditableException;
import com.handigital.talenthiring.jobservice.security.AuthenticatedUser;
import com.handigital.talenthiring.jobservice.service.JobService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * {@code userId}/{@code tenantId} for every endpoint below come exclusively
 * from the authenticated caller's Auth Service JWT ({@link AuthenticatedUser},
 * populated by {@code JwtAuthenticationFilter}) — never from a client-supplied
 * {@code X-Tenant-Id}/{@code X-User-Id} header. Those headers are no longer
 * read anywhere in this service.
 *
 * Permission gates use auth-service's canonical strings only:
 * {@code job.manage} (post/edit/status-change/reopen/archive/recruiter
 * assignment — admin-tier roles only). There is no approval workflow: a job
 * is ACTIVE once created, and the old submit-for-approval / approve /
 * request-changes actions are retired (approval history stays readable).
 * Reads require authentication only, matching the Python reference (any
 * staff role may view requisitions).
 */
@RestController
@RequestMapping("/api/v1/jobs")
public class JobController {

    /**
     * Requisitions and their internals (detail, list, assignments, versions,
     * approval history, distributions, report) are for staff only.
     * Candidate-portal accounts are authenticated too, so authentication alone
     * is not enough. A candidate's application page gets the candidate-safe
     * {@link CandidateJobView} through application-service, which calls
     * {@link InternalCandidateJobViewController} only for a job the candidate
     * has applied to.
     */
    static final String STAFF_ONLY = "!principal.isCandidate()";

    /**
     * Writes need {@code job.manage} AND a staff account: a candidate account
     * is refused even if its role is (mistakenly) granted {@code job.manage}.
     * The authority check comes first, so the principal is only inspected once
     * it is known to be authenticated.
     */
    static final String STAFF_JOB_MANAGE = "hasAuthority('job.manage') and !principal.isCandidate()";

    private final JobService jobService;
    private final AuditClient auditClient;

    public JobController(JobService jobService) {
        this(jobService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public JobController(JobService jobService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) AuditClient auditClient) {
        this.jobService = jobService;
        this.auditClient = auditClient;
    }

    @PostMapping
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<JobResponse> createJob(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody CreateJobRequest request) {
        JobResponse response = jobService.createJob(request, principal.tenantId(), principal.userId());
        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("JOB_CREATED")
                    .module("JOB")
                    .entityType("job")
                    .entityId(response.getId() != null ? response.getId().toString() : null)
                    .actorId(principal.userId())
                    .actorName(resolveActorName(principal))
                    .actorRole(principal.userType())
                    .tenantId(principal.tenantId())
                    .newValue(response.getTitle())
                    .detail("Job requisition created: " + response.getTitle())
                    .build());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{jobId}")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<JobResponse> getJob(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId) {
        return ResponseEntity.ok(jobService.getJob(jobId, principal.tenantId()));
    }

    @GetMapping("/{jobId}/role")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<JobRoleResponse> getRole(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId) {
        return ResponseEntity.ok(new JobRoleResponse(jobService.getRole(jobId, principal.tenantId())));
    }

    /**
     * Minimal requisition report. Unlike the plain reads above, it is
     * assignment-scoped (job.manage, the assigned hiring manager, or an
     * assigned recruiter) — enforced in {@link JobService#getReport}.
     */
    @GetMapping("/{jobId}/report")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<ApiResponse<JobReportResponse>> getReport(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId) {
        return ResponseEntity.ok(ApiResponse.ok(jobService.getReport(
                jobId, principal.tenantId(), principal.userId(), principal.permissions())));
    }

    @GetMapping
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<ApiResponse<PagedResponse<JobResponse>>> listJobs(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(required = false) JobStatus status,
            @RequestParam(required = false) EmploymentType employmentType,
            @RequestParam(required = false) WorkMode workMode,
            @RequestParam(required = false) String department,
            @RequestParam(required = false) String location,
            @RequestParam(required = false) Integer recruiterUserId,
            @RequestParam(required = false) Integer hiringManagerUserId,
            @RequestParam(required = false) String hiringLevel,
            @RequestParam(required = false) Double openToYears,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 1) {
            throw new InvalidRequestParameterException("page must be greater than or equal to 1");
        }
        if (size <= 0) {
            throw new InvalidRequestParameterException("size must be greater than 0");
        }

        HiringLevel parsedHiringLevel = parseHiringLevel(hiringLevel);
        Pageable pageable = PageRequest.of(page - 1, size,
                org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Order.desc("updatedAt"),
                        org.springframework.data.domain.Sort.Order.desc("createdAt"),
                        org.springframework.data.domain.Sort.Order.asc("id")));
        Page<JobResponse> result = jobService.listJobs(
                principal.tenantId(), status, employmentType, workMode, department, location,
                recruiterUserId, hiringManagerUserId, parsedHiringLevel != null ? parsedHiringLevel.name() : null,
                openToYears, pageable);

        return ResponseEntity.ok(ApiResponse.ok(toPagedResponse(result, page, size)));
    }

    private static <T> PagedResponse<T> toPagedResponse(Page<T> page, int externalPage, int size) {
        long total = page.getTotalElements();
        int pages = total == 0 ? 0 : page.getTotalPages();
        return new PagedResponse<>(page.getContent(), total, externalPage, size, pages);
    }

    private static HiringLevel parseHiringLevel(String hiringLevel) {
        if (hiringLevel == null || hiringLevel.isBlank()) {
            return null;
        }
        try {
            return HiringLevel.valueOf(hiringLevel.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestParameterException(
                    "hiringLevel must be one of: fresher, experienced");
        }
    }

    @PutMapping("/{jobId}")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<JobResponse> updateJob(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @Valid @RequestBody UpdateJobRequest request) {
        try {
            JobResponse response = jobService.updateJob(jobId, principal.tenantId(), request, principal.userId());
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("JOB_UPDATED")
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal.userId())
                        .actorName(resolveActorName(principal))
                        .actorRole(principal.userType())
                        .tenantId(principal.tenantId())
                        .newValue(response.getTitle())
                        .detail("Job requisition updated: " + response.getTitle())
                        .build());
            }
            return ResponseEntity.ok(response);
        } catch (JobNotEditableException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("JOB_UPDATE_FAILED")
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(principal != null ? principal.userType() : null)
                        .tenantId(principal != null ? principal.tenantId() : null)
                        .reason(ex.getMessage())
                        .detail("Job update failed: " + ex.getMessage())
                        .outcome("FAILED")
                        .build());
            }
            throw ex;
        }
    }

    @PatchMapping("/{jobId}/status")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<JobResponse> updateStatus(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @Valid @RequestBody UpdateJobStatusRequest request) {
        try {
            JobResponse response = jobService.updateStatus(jobId, principal.tenantId(), request, principal.userId());
            if (auditClient != null) {
                boolean isClosed = request.getStatus() == JobStatus.CLOSED;
                String action = isClosed ? "JOB_CLOSED" : "JOB_STATUS_CHANGED";
                String detail = isClosed
                        ? "Job requisition closed" + (request.getReason() != null ? ": " + request.getReason() : "")
                        : "Job requisition status changed to " + response.getStatus();
                auditClient.emit(AuditEventPayload.builder()
                        .action(action)
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal.userId())
                        .actorName(resolveActorName(principal))
                        .actorRole(principal.userType())
                        .tenantId(principal.tenantId())
                        .newValue(response.getStatus() != null ? response.getStatus().name() : null)
                        .reason(request.getReason())
                        .detail(detail)
                        .build());
            }
            return ResponseEntity.ok(response);
        } catch (InvalidJobStatusTransitionException | JobNotEditableException ex) {
            if (auditClient != null) {
                boolean isClosed = request != null && request.getStatus() == JobStatus.CLOSED;
                String action = isClosed ? "JOB_CLOSED_FAILED" : "JOB_STATUS_CHANGE_FAILED";
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action(action)
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(principal != null ? principal.userType() : null)
                        .tenantId(principal != null ? principal.tenantId() : null)
                        .newValue(request != null && request.getStatus() != null ? request.getStatus().name() : null)
                        .reason(ex.getMessage())
                        .detail("Job status update failed: " + ex.getMessage())
                        .outcome("FAILED")
                        .build());
            }
            throw ex;
        }
    }

    /** The only way to make a CLOSED job ACTIVE again. */
    @PostMapping("/{jobId}/reopen")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<JobResponse> reopen(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @Valid @RequestBody(required = false) ReopenJobRequest request) {
        String reason = request != null ? request.getReason() : null;
        try {
            JobResponse response = jobService.reopen(jobId, principal.tenantId(), reason, principal.userId());
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("JOB_REOPENED")
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal.userId())
                        .actorName(resolveActorName(principal))
                        .actorRole(principal.userType())
                        .tenantId(principal.tenantId())
                        .reason(reason)
                        .detail("Job requisition reopened" + (reason != null ? ": " + reason : ""))
                        .build());
            }
            return ResponseEntity.ok(response);
        } catch (InvalidJobStatusTransitionException | JobNotEditableException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("JOB_REOPEN_FAILED")
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(principal != null ? principal.userType() : null)
                        .tenantId(principal != null ? principal.tenantId() : null)
                        .reason(ex.getMessage())
                        .detail("Job reopen failed: " + ex.getMessage())
                        .outcome("FAILED")
                        .build());
            }
            throw ex;
        }
    }

    @DeleteMapping("/{jobId}")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<JobResponse> archive(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId) {
        JobResponse response = jobService.archive(jobId, principal.tenantId(), principal.userId());
        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("JOB_ARCHIVED")
                    .module("JOB")
                    .entityType("job")
                    .entityId(jobId.toString())
                    .actorId(principal.userId())
                    .actorName(resolveActorName(principal))
                    .actorRole(principal.userType())
                    .tenantId(principal.tenantId())
                    .detail("Job requisition archived")
                    .build());
        }
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{jobId}/recruiters")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<List<JobRecruiterResponse>> listRecruiters(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId) {
        return ResponseEntity.ok(jobService.listRecruiters(jobId, principal.tenantId()));
    }

    @PostMapping("/{jobId}/recruiters")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<JobRecruiterResponse> assignRecruiter(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @Valid @RequestBody AssignRecruiterRequest request) {
        try {
            JobRecruiterResponse response = jobService.assignRecruiter(jobId, principal.tenantId(), request,
                    principal.userId());
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("JOB_RECRUITER_ASSIGNED")
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal.userId())
                        .actorName(resolveActorName(principal))
                        .actorRole(principal.userType())
                        .tenantId(principal.tenantId())
                        .detail("Recruiter assigned (userId=" + (request != null ? request.getRecruiterUserId() : null)
                                + ")")
                        .build());
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (DuplicateRecruiterAssignmentException | JobNotEditableException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("JOB_RECRUITER_ASSIGNMENT_FAILED")
                        .module("JOB")
                        .entityType("job")
                        .entityId(jobId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(principal != null ? principal.userType() : null)
                        .tenantId(principal != null ? principal.tenantId() : null)
                        .reason(ex.getMessage())
                        .detail("Job recruiter assignment failed: " + ex.getMessage())
                        .outcome("FAILED")
                        .build());
            }
            throw ex;
        }
    }

    @DeleteMapping("/{jobId}/recruiters/{userId}")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<Void> removeRecruiter(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @PathVariable Integer userId) {
        jobService.removeRecruiter(jobId, principal.tenantId(), userId);
        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("JOB_RECRUITER_REMOVED")
                    .module("JOB")
                    .entityType("job")
                    .entityId(jobId.toString())
                    .actorId(principal.userId())
                    .actorName(resolveActorName(principal))
                    .actorRole(principal.userType())
                    .tenantId(principal.tenantId())
                    .detail("Recruiter removed (userId=" + userId + ")")
                    .build());
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{jobId}/versions")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<Page<JobVersionResponse>> listVersions(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(jobService.listVersions(jobId, principal.tenantId(), pageable));
    }

    @GetMapping("/{jobId}/versions/{versionNumber}")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<JobVersionResponse> getVersion(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @PathVariable Integer versionNumber) {
        return ResponseEntity.ok(jobService.getVersion(jobId, principal.tenantId(), versionNumber));
    }

    @GetMapping("/{jobId}/approval-history")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<Page<JobApprovalHistoryResponse>> listApprovalHistory(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(jobService.listApprovalHistory(jobId, principal.tenantId(), pageable));
    }

    @GetMapping("/{jobId}/distributions")
    @PreAuthorize(STAFF_ONLY)
    public ResponseEntity<ApiResponse<List<JobDistributionResponse>>> getDistributions(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId) {
        return ResponseEntity.ok(ApiResponse.ok(jobService.getDistributions(jobId, principal.tenantId())));
    }

    @PostMapping("/{jobId}/distributions/publish")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<ApiResponse<List<JobDistributionResponse>>> publishDistributions(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @RequestBody(required = false) JobDistributionRequest request) {
        List<String> channels = request != null ? request.getChannels() : List.of();
        List<JobDistributionResponse> response = jobService.publishDistributions(jobId, principal.tenantId(), channels);
        if (auditClient != null) {
            String chStr = String.join(", ", channels);
            auditClient.emit(AuditEventPayload.builder()
                    .action("JOB_PUBLISHED")
                    .module("JOB")
                    .entityType("job")
                    .entityId(jobId.toString())
                    .actorId(principal.userId())
                    .actorName(resolveActorName(principal))
                    .actorRole(principal.userType())
                    .tenantId(principal.tenantId())
                    .newValue(chStr)
                    .detail("Job requisition published to channels: " + (chStr.isEmpty() ? "all" : chStr))
                    .build());
        }
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @PostMapping("/{jobId}/distributions/withdraw")
    @PreAuthorize(STAFF_JOB_MANAGE)
    public ResponseEntity<ApiResponse<List<JobDistributionResponse>>> withdrawDistributions(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID jobId,
            @RequestBody(required = false) JobDistributionRequest request) {
        List<String> channels = request != null ? request.getChannels() : List.of();
        List<JobDistributionResponse> response = jobService.withdrawDistributions(jobId, principal.tenantId(),
                channels);
        if (auditClient != null) {
            String chStr = String.join(", ", channels);
            auditClient.emit(AuditEventPayload.builder()
                    .action("JOB_DISTRIBUTION_WITHDRAWN")
                    .module("JOB")
                    .entityType("job")
                    .entityId(jobId.toString())
                    .actorId(principal.userId())
                    .actorName(resolveActorName(principal))
                    .actorRole(principal.userType())
                    .tenantId(principal.tenantId())
                    .newValue(chStr)
                    .detail("Job requisition distribution withdrawn from channels: "
                            + (chStr.isEmpty() ? "all" : chStr))
                    .build());
        }
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    private String resolveActorName(AuthenticatedUser principal) {
        if (principal == null)
            return "System";
        if (principal.username() != null && !principal.username().isBlank())
            return principal.username();
        if (principal.userId() != null)
            return "User #" + principal.userId();
        return "Unknown";
    }

}
