package com.handigital.talenthiring.jobservice.service;

import com.handigital.talenthiring.jobservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.jobservice.client.AuthUserLookupClient;
import com.handigital.talenthiring.jobservice.client.JobPipelineSummary;
import com.handigital.talenthiring.jobservice.dto.RequirementReportRow;
import com.handigital.talenthiring.jobservice.entity.Job;
import com.handigital.talenthiring.jobservice.entity.JobRecruiter;
import com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.security.CurrentRequestTokenResolver;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The org-wide requirements report — a port of the Python reference's
 * {@code GET /analytics/requirements-report} ({@code JobReportService.build_all}):
 * one row per requisition with its owners and funnel counts.
 *
 * Python read everything from one database; here each part comes from its
 * owner. Job Service supplies the jobs and recruiter assignments,
 * application-service the per-job counts (one call), auth-service the display
 * names (one batched call). Both calls forward the caller's token, so every
 * service applies its own tenant scope to the same identity.
 *
 * Like Python, it is tenant-wide: no recruiter/hiring-manager filtering beyond
 * the {@code analytics.view} permission on the endpoint. If either downstream
 * call fails the whole report fails ({@link DownstreamDataUnavailableException},
 * 502) — zeros or blank owners would look authoritative.
 */
@Service
@Transactional(readOnly = true)
public class RequirementsReportService {

    private final JobRepository jobRepository;
    private final JobRecruiterRepository jobRecruiterRepository;
    private final ApplicationServiceClient applicationServiceClient;
    private final AuthUserLookupClient authUserLookupClient;
    private final CurrentRequestTokenResolver tokenResolver;

    public RequirementsReportService(JobRepository jobRepository,
                                     JobRecruiterRepository jobRecruiterRepository,
                                     ApplicationServiceClient applicationServiceClient,
                                     AuthUserLookupClient authUserLookupClient,
                                     CurrentRequestTokenResolver tokenResolver) {
        this.jobRepository = jobRepository;
        this.jobRecruiterRepository = jobRecruiterRepository;
        this.applicationServiceClient = applicationServiceClient;
        this.authUserLookupClient = authUserLookupClient;
        this.tokenResolver = tokenResolver;
    }

    public List<RequirementReportRow> buildAll(String tenantId) {
        List<Job> jobs = jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(tenantId);
        if (jobs.isEmpty()) {
            return List.of();
        }

        Map<UUID, List<Integer>> recruitersByJob = new HashMap<>();
        for (JobRecruiter assignment : jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(tenantId)) {
            recruitersByJob.computeIfAbsent(assignment.getJobId(), id -> new ArrayList<>())
                    .add(assignment.getRecruiterUserId());
        }

        String authorization = tokenResolver.currentBearerToken()
                .orElseThrow(() -> new DownstreamDataUnavailableException(
                        "No caller token to forward to application-service/auth-service"));

        Map<UUID, JobPipelineSummary> countsByJob = applicationServiceClient.jobPipelineSummaries(authorization)
                .stream()
                .filter(summary -> summary.jobId() != null)
                .collect(Collectors.toMap(JobPipelineSummary::jobId, summary -> summary, (a, b) -> a));

        Set<Integer> userIds = new LinkedHashSet<>();
        for (Job job : jobs) {
            addIfPresent(userIds, job.getHiringManagerUserId());
            addIfPresent(userIds, job.getCreatedByUserId());
            recruitersByJob.getOrDefault(job.getId(), List.of()).forEach(id -> addIfPresent(userIds, id));
        }
        Map<Integer, String> names = userIds.isEmpty()
                ? Map.of()
                : authUserLookupClient.findNames(userIds, authorization);

        List<RequirementReportRow> rows = new ArrayList<>(jobs.size());
        for (Job job : jobs) {
            JobPipelineSummary counts = countsByJob.getOrDefault(job.getId(), JobPipelineSummary.empty(job.getId()));
            String recruiters = recruitersByJob.getOrDefault(job.getId(), List.of()).stream()
                    .map(id -> nameOf(id, names))
                    .collect(Collectors.joining(", "));
            rows.add(new RequirementReportRow(
                    job.getId(),
                    job.getTitle(),
                    job.getClient(),
                    job.getDepartment(),
                    job.getHiringManagerUserId() == null ? "" : nameOf(job.getHiringManagerUserId(), names),
                    recruiters,
                    job.getCreatedByUserId() == null ? "" : nameOf(job.getCreatedByUserId(), names),
                    job.getStatus() == null ? null : job.getStatus().name(),
                    job.getNumberOfPositions(),
                    job.getCreatedAt() == null ? null : job.getCreatedAt().toLocalDate().toString(),
                    counts.total(),
                    Math.max(0, counts.inPipeline()),
                    counts.progressed(),
                    counts.rejected(),
                    counts.hired()));
        }
        return rows;
    }

    private static void addIfPresent(Set<Integer> ids, Integer id) {
        if (id != null) {
            ids.add(id);
        }
    }

    private static String nameOf(Integer userId, Map<Integer, String> names) {
        String name = names.get(userId);
        return name == null || name.isBlank() ? "User #" + userId : name;
    }
}
