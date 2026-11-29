package com.handigital.talenthiring.jobservice.service;

import com.handigital.talenthiring.jobservice.client.DocumentClientResponse;
import com.handigital.talenthiring.jobservice.client.DocumentServiceClient;
import com.handigital.talenthiring.jobservice.dto.*;
import com.handigital.talenthiring.jobservice.entity.*;
import com.handigital.talenthiring.jobservice.exception.*;
import com.handigital.talenthiring.jobservice.mapper.JobMapper;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobDistributionRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.repository.JobStatusHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobVersionRepository;
import com.handigital.talenthiring.jobservice.security.CurrentRequestTokenResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class JobService {

    private static final Set<JobStatus> TERMINAL_STATUSES = EnumSet.of(JobStatus.CLOSED, JobStatus.ARCHIVED);

    /*
     * Business lifecycle via PATCH /status: ACTIVE -> HOLD|CLOSED,
     * HOLD -> ACTIVE|CLOSED. CLOSED -> ACTIVE only through reopen();
     * ARCHIVED only through archive(), and nothing leaves it.
     */
    private static final Map<JobStatus, Set<JobStatus>> PATCH_ALLOWED_TRANSITIONS = Map.of(
            JobStatus.ACTIVE, Set.of(JobStatus.HOLD, JobStatus.CLOSED),
            JobStatus.HOLD, Set.of(JobStatus.ACTIVE, JobStatus.CLOSED),
            JobStatus.CLOSED, Set.of(),
            JobStatus.ARCHIVED, Set.of()
    );

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final JobRepository jobRepository;
    private final JobRecruiterRepository jobRecruiterRepository;
    private final JobVersionRepository jobVersionRepository;
    private final JobApprovalHistoryRepository jobApprovalHistoryRepository;
    private final JobStatusHistoryRepository jobStatusHistoryRepository;
    private final JobMapper jobMapper;
    private final DocumentServiceClient documentServiceClient;
    private final CurrentRequestTokenResolver tokenResolver;
    private final JobDistributionRepository jobDistributionRepository;

    /** V19 freelancer engagement; setter-injected (null in unit tests built without Spring). */
    private JobEngagementService engagementService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEngagementService(JobEngagementService engagementService) {
        this.engagementService = engagementService;
    }

    public JobService(JobRepository jobRepository, JobRecruiterRepository jobRecruiterRepository,
                       JobVersionRepository jobVersionRepository,
                       JobApprovalHistoryRepository jobApprovalHistoryRepository,
                       JobStatusHistoryRepository jobStatusHistoryRepository, JobMapper jobMapper,
                       DocumentServiceClient documentServiceClient, CurrentRequestTokenResolver tokenResolver) {
        this(jobRepository, jobRecruiterRepository, jobVersionRepository, jobApprovalHistoryRepository,
             jobStatusHistoryRepository, jobMapper, documentServiceClient, tokenResolver, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public JobService(JobRepository jobRepository, JobRecruiterRepository jobRecruiterRepository,
                       JobVersionRepository jobVersionRepository,
                       JobApprovalHistoryRepository jobApprovalHistoryRepository,
                       JobStatusHistoryRepository jobStatusHistoryRepository, JobMapper jobMapper,
                       DocumentServiceClient documentServiceClient, CurrentRequestTokenResolver tokenResolver,
                       JobDistributionRepository jobDistributionRepository) {
        this.jobRepository = jobRepository;
        this.jobRecruiterRepository = jobRecruiterRepository;
        this.jobVersionRepository = jobVersionRepository;
        this.jobApprovalHistoryRepository = jobApprovalHistoryRepository;
        this.jobStatusHistoryRepository = jobStatusHistoryRepository;
        this.jobMapper = jobMapper;
        this.documentServiceClient = documentServiceClient;
        this.tokenResolver = tokenResolver;
        this.jobDistributionRepository = jobDistributionRepository;
    }

    @Transactional
    public JobResponse createJob(CreateJobRequest request, String tenantId, Integer createdByUserId) {
        Job job = jobMapper.toEntity(request, tenantId, createdByUserId);
        if (engagementService != null) {
            engagementService.write(job, engagementService.resolve(tenantId, request.getEmploymentType(),
                    request.getEngagement(), null, request.getMaxSalary()));
        }

        boolean uploadInlineJd = request.getJdDocument() != null && !request.getJdDocument().isBlank();
        byte[] decodedJd = uploadInlineJd ? decodeAndValidateJdBase64(request.getJdDocument()) : null;

        if (!uploadInlineJd && request.getJdDocumentId() != null) {
            String bearer = requireForwardableToken();
            if (!documentServiceClient.validateDocumentBelongsToTenant(request.getJdDocumentId(), bearer)) {
                throw new IllegalArgumentException("jdDocumentId does not belong to the authenticated tenant");
            }
            job.setJdDocumentId(request.getJdDocumentId());
        }

        /*
         * The job needs a real, persisted ID before it can be used as
         * Document Service's ownerId — never a fake placeholder. If the
         * upload below fails, this whole method rolls back (class methods
         * are @Transactional), so no orphan job row is left behind.
         */
        Job saved = jobRepository.save(job);

        if (uploadInlineJd) {
            attachJdDocument(saved, decodedJd, requireForwardableToken());
            saved = jobRepository.save(saved);
        }

        if (request.getRecruiterUserIds() != null && !request.getRecruiterUserIds().isEmpty()) {
            List<Integer> distinctIds = request.getRecruiterUserIds().stream()
                    .filter(id -> id != null && id > 0)
                    .distinct()
                    .toList();
            for (Integer recruiterUserId : distinctIds) {
                jobRecruiterRepository.save(new JobRecruiter(tenantId, saved.getId(), recruiterUserId, createdByUserId));
            }
        }

        jobVersionRepository.save(jobMapper.snapshotVersion(saved, 1, "Initial creation", createdByUserId));
        recordStatusChange(saved, JobStatusAction.CREATED, null, null, createdByUserId);
        JobResponse response = jobMapper.toResponse(saved);
        response.setRecruiters(listRecruiters(saved.getId(), tenantId));
        return response;
    }

    @Transactional(readOnly = true)
    public JobResponse getJob(UUID jobId, String tenantId) {
        JobResponse response = jobMapper.toResponse(findByIdAndTenant(jobId, tenantId));
        response.setRecruiters(listRecruiters(jobId, tenantId));
        return response;
    }

    /** The candidate-safe view of one job in the caller's tenant (see {@link CandidateJobView}). */
    @Transactional(readOnly = true)
    public CandidateJobView getCandidateJobView(UUID jobId, String tenantId) {
        return CandidateJobView.from(jobMapper.toResponse(findByIdAndTenant(jobId, tenantId)));
    }

    @Transactional(readOnly = true)
    public String getRole(UUID jobId, String tenantId) {
        return findByIdAndTenant(jobId, tenantId).getTitle();
    }

    @Transactional(readOnly = true)
    public Page<JobResponse> listJobs(String tenantId, JobStatus status, EmploymentType employmentType,
                                       WorkMode workMode, String department, String location,
                                       Integer recruiterUserId, Integer hiringManagerUserId,
                                       String hiringLevel, Double openToYears,
                                       Pageable pageable) {
        return jobRepository.search(tenantId, status, employmentType, workMode, department, location,
                        recruiterUserId, hiringManagerUserId, hiringLevel, openToYears, pageable)
                .map(job -> {
                    JobResponse res = jobMapper.toResponse(job);
                    res.setRecruiters(listRecruiters(job.getId(), tenantId));
                    return res;
                });
    }

    @Transactional
    public JobResponse updateJob(UUID jobId, String tenantId, UpdateJobRequest request, Integer updatedByUserId) {
        Job job = findByIdAndTenantForUpdate(jobId, tenantId);

        if (isTerminal(job.getStatus())) {
            throw new JobNotEditableException(jobId, job.getStatus());
        }

        // Validated against the job's CURRENT option values before anything changes:
        // an unchanged option that has since been deactivated stays valid.
        JobEngagementService.Resolved engagement = engagementService == null ? null
                : engagementService.resolve(tenantId, request.getEmploymentType(), request.getEngagement(), job,
                request.getMaxSalary());

        jobMapper.applyUpdate(job, request, updatedByUserId);
        applyJdDocumentUpdate(job, request);

        if (request.getRecruiterUserIds() != null) {
            jobRecruiterRepository.deleteByTenantIdAndJobId(tenantId, jobId);
            jobRecruiterRepository.flush();
            List<Integer> distinctIds = request.getRecruiterUserIds().stream()
                    .filter(id -> id != null && id > 0)
                    .distinct()
                    .toList();
            for (Integer recruiterUserId : distinctIds) {
                jobRecruiterRepository.save(new JobRecruiter(tenantId, jobId, recruiterUserId, updatedByUserId));
            }
        }

        // Flush the removal of orphaned children before re-adding, otherwise an unchanged
        // skill/round collides with its own not-yet-deleted row on insert.
        job.clearRequirements();
        job.clearInterviewRounds();
        if (engagementService != null) {
            if (engagement == null) {
                job.clearEngagement();          // not (or no longer) FREELANCER
            } else {
                job.clearEngagementChildren();  // re-added below, like skills
            }
        }
        jobRepository.flush();
        jobMapper.applySkills(job, request.getRequiredSkills(), request.getPreferredSkills());
        jobMapper.applyInterviewRounds(job, request.getInterviewRounds());
        if (engagementService != null && engagement != null) {
            engagementService.write(job, engagement);
        }

        int nextVersionNumber = jobVersionRepository.countByTenantIdAndJobId(tenantId, jobId) + 1;
        jobVersionRepository.save(
                jobMapper.snapshotVersion(job, nextVersionNumber, request.getChangeReason(), updatedByUserId));

        JobResponse response = jobMapper.toResponse(job);
        response.setRecruiters(listRecruiters(jobId, tenantId));
        return response;
    }

    /**
     * Hold, resume or close. Asking for the current status is a successful
     * no-op (no history row). A CLOSED job is only reopened by
     * {@link #reopen}; an ARCHIVED one never changes again.
     */
    @Transactional
    public JobResponse updateStatus(UUID jobId, String tenantId, UpdateJobStatusRequest request, Integer updatedByUserId) {
        Job job = findByIdAndTenantForUpdate(jobId, tenantId);
        JobStatus currentStatus = job.getStatus();
        JobStatus targetStatus = request.getStatus();

        if (currentStatus == targetStatus) {
            return jobMapper.toResponse(job);
        }
        if (currentStatus == JobStatus.CLOSED && targetStatus == JobStatus.ACTIVE) {
            throw new InvalidJobStatusTransitionException(
                    "A closed job can only be made ACTIVE again with the explicit reopen action.");
        }
        if (targetStatus == JobStatus.ARCHIVED) {
            throw new InvalidJobStatusTransitionException(
                    "Archiving is not a status change; use DELETE /api/v1/jobs/{jobId}.");
        }
        if (!PATCH_ALLOWED_TRANSITIONS.getOrDefault(currentStatus, Set.of()).contains(targetStatus)) {
            throw new InvalidJobStatusTransitionException(currentStatus, targetStatus);
        }

        JobStatusAction action = switch (targetStatus) {
            case HOLD -> JobStatusAction.HOLD;
            case CLOSED -> JobStatusAction.CLOSE;
            default -> JobStatusAction.RESUME;
        };
        changeStatus(job, targetStatus, action, request.getReason(), updatedByUserId);
        return jobMapper.toResponse(job);
    }

    /**
     * The only way back from CLOSED to ACTIVE. Reopening a job that is already
     * ACTIVE is a successful no-op; HOLD and ARCHIVED jobs cannot be reopened.
     */
    @Transactional
    public JobResponse reopen(UUID jobId, String tenantId, String reason, Integer actedByUserId) {
        Job job = findByIdAndTenantForUpdate(jobId, tenantId);
        JobStatus currentStatus = job.getStatus();

        if (currentStatus == JobStatus.ACTIVE) {
            return jobMapper.toResponse(job);
        }
        if (currentStatus != JobStatus.CLOSED) {
            throw new InvalidJobStatusTransitionException(
                    "Only a CLOSED job can be reopened; this job is " + currentStatus + ".");
        }

        changeStatus(job, JobStatus.ACTIVE, JobStatusAction.REOPEN, reason, actedByUserId);
        return jobMapper.toResponse(job);
    }

    /** Soft delete, kept apart from the ACTIVE/HOLD/CLOSED lifecycle; idempotent. */
    @Transactional
    public JobResponse archive(UUID jobId, String tenantId, Integer actedByUserId) {
        Job job = findByIdAndTenantForUpdate(jobId, tenantId);

        if (job.getStatus() != JobStatus.ARCHIVED) {
            changeStatus(job, JobStatus.ARCHIVED, JobStatusAction.ARCHIVE, null, actedByUserId);
        }

        return jobMapper.toResponse(job);
    }

    private void changeStatus(Job job, JobStatus targetStatus, JobStatusAction action, String reason,
                              Integer actedByUserId) {
        JobStatus previousStatus = job.getStatus();
        job.setStatus(targetStatus);
        job.setUpdatedByUserId(actedByUserId);

        OffsetDateTime now = OffsetDateTime.now();
        if (targetStatus == JobStatus.ACTIVE && job.getActivatedAt() == null) {
            job.setActivatedAt(now);
        }
        if (targetStatus == JobStatus.CLOSED) {
            job.setClosedAt(now);
        } else if (action == JobStatusAction.REOPEN) {
            job.setClosedAt(null);
        }

        recordStatusChange(job, action, previousStatus, reason, actedByUserId);
    }

    private void recordStatusChange(Job job, JobStatusAction action, JobStatus previousStatus, String reason,
                                    Integer actedByUserId) {
        String cleanReason = reason == null || reason.isBlank() ? null : reason.trim();
        jobStatusHistoryRepository.save(new JobStatusHistory(
                job.getTenantId(), job.getId(), action, previousStatus, job.getStatus(), cleanReason, actedByUserId));
    }

    /**
     * Minimal requisition report, assignment-scoped like the Python
     * {@code JobReportService._authorize}: the job is resolved in the caller's
     * tenant first (another tenant's job is a plain 404), then the caller must
     * hold {@code job.manage} (admin-tier roles only), be the job's hiring
     * manager, or be one of its assigned recruiters — matched by user ID, the
     * Java equivalent of Python's username/name match. Anyone else gets 403.
     * Plain job list/detail reads are deliberately NOT scoped this way.
     */
    @Transactional(readOnly = true)
    public JobReportResponse getReport(UUID jobId, String tenantId, Integer userId, Set<String> permissions) {
        Job job = findByIdAndTenant(jobId, tenantId);

        boolean jobManager = permissions != null && permissions.contains("job.manage");
        boolean hiringManager = userId != null && userId.equals(job.getHiringManagerUserId());
        boolean assignedRecruiter = userId != null
                && jobRecruiterRepository.existsByTenantIdAndJobIdAndRecruiterUserId(tenantId, jobId, userId);
        if (!jobManager && !hiringManager && !assignedRecruiter) {
            throw new AccessDeniedException("Not authorised to view this requisition's report.");
        }

        return new JobReportResponse(
                jobMapper.toResponse(job),
                listRecruiters(jobId, tenantId),
                JobReportResponse.NOT_MIGRATED);
    }

    @Transactional(readOnly = true)
    public java.util.List<JobRecruiterResponse> listRecruiters(UUID jobId, String tenantId) {
        if (jobId == null) {
            return List.of();
        }
        return jobRecruiterRepository.findByTenantIdAndJobIdOrderByAssignedAtAsc(tenantId, jobId).stream()
                .map(jobMapper::toRecruiterResponse)
                .toList();
    }

    @Transactional
    public JobRecruiterResponse assignRecruiter(UUID jobId, String tenantId, AssignRecruiterRequest request,
                                                 Integer assignedByUserId) {
        findByIdAndTenant(jobId, tenantId);

        if (jobRecruiterRepository.existsByTenantIdAndJobIdAndRecruiterUserId(
                tenantId, jobId, request.getRecruiterUserId())) {
            throw new DuplicateRecruiterAssignmentException(jobId, request.getRecruiterUserId());
        }

        JobRecruiter recruiter = new JobRecruiter(tenantId, jobId, request.getRecruiterUserId(), assignedByUserId);
        return jobMapper.toRecruiterResponse(jobRecruiterRepository.save(recruiter));
    }

    @Transactional
    public void removeRecruiter(UUID jobId, String tenantId, Integer recruiterUserId) {
        findByIdAndTenant(jobId, tenantId);
        JobRecruiter recruiter = jobRecruiterRepository
                .findByTenantIdAndJobIdAndRecruiterUserId(tenantId, jobId, recruiterUserId)
                .orElseThrow(() -> new JobRecruiterNotFoundException(jobId, recruiterUserId));
        jobRecruiterRepository.delete(recruiter);
    }

    @Transactional(readOnly = true)
    public Page<JobVersionResponse> listVersions(UUID jobId, String tenantId, Pageable pageable) {
        findByIdAndTenant(jobId, tenantId);
        return jobVersionRepository.findByTenantIdAndJobIdOrderByVersionNumberDesc(tenantId, jobId, pageable)
                .map(jobMapper::toVersionResponse);
    }

    @Transactional(readOnly = true)
    public JobVersionResponse getVersion(UUID jobId, String tenantId, Integer versionNumber) {
        findByIdAndTenant(jobId, tenantId);
        JobVersion version = jobVersionRepository.findByTenantIdAndJobIdAndVersionNumber(tenantId, jobId, versionNumber)
                .orElseThrow(() -> new JobVersionNotFoundException(jobId, versionNumber));
        return jobMapper.toVersionResponse(version);
    }

    /**
     * Read-only: the approval workflow is retired, so nothing writes these
     * rows any more. Records from before V15 keep their original statuses.
     */
    @Transactional(readOnly = true)
    public Page<JobApprovalHistoryResponse> listApprovalHistory(UUID jobId, String tenantId, Pageable pageable) {
        findByIdAndTenant(jobId, tenantId);
        return jobApprovalHistoryRepository.findByTenantIdAndJobIdOrderByActedAtDesc(tenantId, jobId, pageable)
                .map(jobMapper::toApprovalHistoryResponse);
    }

    private Job findByIdAndTenant(UUID jobId, String tenantId) {
        return jobRepository.findByIdAndTenantId(jobId, tenantId)
                .orElseThrow(() -> new JobNotFoundException(jobId));
    }

    /** Row-locked lookup for writes that act on the job's current state (see JobRepository). */
    private Job findByIdAndTenantForUpdate(UUID jobId, String tenantId) {
        return jobRepository.findByIdAndTenantIdForUpdate(jobId, tenantId)
                .orElseThrow(() -> new JobNotFoundException(jobId));
    }

    // -------------------------------------------------------- JD document

    /**
     * Applies {@code request}'s JD fields to an already-persisted job being
     * updated (unlike {@link #createJob}, {@code job.getId()} is already
     * known here, so no two-phase save is needed). Mirrors
     * {@code UpdateJobRequest}'s full-replace PUT semantics — every other
     * field on this DTO is applied unconditionally, so a caller who omits
     * both JD fields is explicitly saying "no JD", and any previously
     * attached document is best-effort cleaned up, exactly like a real
     * replacement.
     */
    private void applyJdDocumentUpdate(Job job, UpdateJobRequest request) {
        UUID previousJdDocumentId = job.getJdDocumentId();
        boolean uploadInlineJd = request.getJdDocument() != null && !request.getJdDocument().isBlank();

        if (uploadInlineJd) {
            byte[] decoded = decodeAndValidateJdBase64(request.getJdDocument());
            String bearer = requireForwardableToken();

            // Upload the new document first — the old one is only ever
            // removed after the new one is safely attached.
            attachJdDocument(job, decoded, bearer);

            if (previousJdDocumentId != null && !previousJdDocumentId.equals(job.getJdDocumentId())) {
                try {
                    documentServiceClient.deleteDocument(previousJdDocumentId, bearer);
                } catch (Exception ex) {
                    log.warn("Failed to delete superseded JD document {} for job {}",
                            previousJdDocumentId, job.getId(), ex);
                }
            }
            return;
        }

        if (request.getJdDocumentId() != null) {
            String bearer = requireForwardableToken();
            if (!documentServiceClient.validateDocumentBelongsToTenant(request.getJdDocumentId(), bearer)) {
                throw new IllegalArgumentException("jdDocumentId does not belong to the authenticated tenant");
            }
            job.setJdDocumentId(request.getJdDocumentId());
            return;
        }

        if (previousJdDocumentId != null) {
            job.setJdDocumentId(null);
            try {
                documentServiceClient.deleteDocument(previousJdDocumentId, requireForwardableToken());
            } catch (Exception ex) {
                log.warn("Failed to delete cleared JD document {} for job {}", previousJdDocumentId, job.getId(), ex);
            }
        }
    }

    /**
     * Uploads {@code decodedJd} to Document Service under the job's real,
     * already-persisted ID and sets {@code jdDocumentId} on {@code job}.
     * Never stores JD bytes in this service's own database.
     */
    private void attachJdDocument(Job job, byte[] decodedJd, String bearer) {
        JdDocumentTypeSniffer.DocumentType docType = JdDocumentTypeSniffer.sniff(decodedJd);
        String filename = "jd." + docType.extension();

        DocumentClientResponse response = documentServiceClient.uploadDocument(
                job.getId().toString(), filename, docType.mediaType(), decodedJd, bearer
        );

        job.setJdDocumentId(response.documentId());
    }

    private byte[] decodeAndValidateJdBase64(String jdDocumentBase64) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(jdDocumentBase64);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("jdDocument must be valid Base64-encoded data", ex);
        }

        if (decoded.length == 0) {
            throw new IllegalArgumentException("jdDocument data is empty");
        }

        if (decoded.length > 10 * 1024 * 1024) {
            throw new IllegalArgumentException("jdDocument exceeds maximum allowed size of 10 MB");
        }

        return decoded;
    }

    private String requireForwardableToken() {
        return tokenResolver.currentBearerToken()
                .orElseThrow(() -> new IllegalStateException(
                        "No forwardable access token found on the current request"));
    }

    private boolean isTerminal(JobStatus status) {
        return TERMINAL_STATUSES.contains(status);
    }

    @Transactional(readOnly = true)
    public List<JobDistributionResponse> getDistributions(UUID jobId, String tenantId) {
        findByIdAndTenant(jobId, tenantId);

        List<JobDistribution> existing = jobDistributionRepository != null
                ? jobDistributionRepository.findByTenantIdAndJobId(tenantId, jobId)
                : List.of();
        List<String> knownChannels = List.of("HAN_CAREERS", "LINKEDIN");

        Map<String, JobDistribution> mapByChannel = new HashMap<>();
        for (JobDistribution d : existing) {
            mapByChannel.put(d.getChannel(), d);
        }

        List<JobDistributionResponse> result = new ArrayList<>();
        for (String ch : knownChannels) {
            JobDistribution d = mapByChannel.get(ch);
            if (d != null) {
                result.add(JobDistributionResponse.from(d));
            } else {
                result.add(new JobDistributionResponse(ch, "NOT_DISTRIBUTED", null, null));
            }
        }

        return result;
    }

    @Transactional
    public List<JobDistributionResponse> publishDistributions(UUID jobId, String tenantId, List<String> channels) {
        Job job = findByIdAndTenant(jobId, tenantId);

        if (channels == null || channels.isEmpty()) {
            throw new InvalidRequestParameterException("At least one channel is required");
        }

        for (String channel : channels) {
            if (channel == null || channel.isBlank()) continue;
            String ch = channel.trim();
            JobDistribution dist = jobDistributionRepository != null
                    ? jobDistributionRepository.findByTenantIdAndJobIdAndChannel(tenantId, jobId, ch)
                    .orElseGet(() -> new JobDistribution(tenantId, jobId, ch, "PUBLISHED"))
                    : new JobDistribution(tenantId, jobId, ch, "PUBLISHED");

            dist.setStatus("PUBLISHED");
            dist.setPublishedAt(Instant.now());
            if (dist.getExternalUrl() == null) {
                dist.setExternalUrl("/careers/jobs/" + jobId);
            }
            if (jobDistributionRepository != null) {
                jobDistributionRepository.save(dist);
            }
        }

        return getDistributions(jobId, tenantId);
    }

    @Transactional
    public List<JobDistributionResponse> withdrawDistributions(UUID jobId, String tenantId, List<String> channels) {
        Job job = findByIdAndTenant(jobId, tenantId);

        if (channels == null || channels.isEmpty()) {
            throw new InvalidRequestParameterException("At least one channel is required");
        }

        for (String channel : channels) {
            if (channel == null || channel.isBlank()) continue;
            String ch = channel.trim();
            JobDistribution dist = jobDistributionRepository != null
                    ? jobDistributionRepository.findByTenantIdAndJobIdAndChannel(tenantId, jobId, ch)
                    .orElseGet(() -> new JobDistribution(tenantId, jobId, ch, "WITHDRAWN"))
                    : new JobDistribution(tenantId, jobId, ch, "WITHDRAWN");

            dist.setStatus("WITHDRAWN");
            if (jobDistributionRepository != null) {
                jobDistributionRepository.save(dist);
            }
        }

        return getDistributions(jobId, tenantId);
    }
}
