package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.dto.JobPipelineSummaryResponse;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Per-job pipeline counts for the requirements report (Python
 * {@code JobReportService.build_all}'s candidates / in_pipeline / progressed /
 * rejected / hired). Application.status is the authority — Python counted its
 * {@code Candidate.status} compatibility mirror, which its own model documents
 * as advisory for anything job-specific.
 *
 * Tenant-wide within the caller's JWT tenant, like Python's org-wide report:
 * no recruiter/hiring-manager scoping. Jobs with no applications are simply
 * absent; the caller treats a missing job as all zeros.
 */
@Service
@Transactional(readOnly = true)
public class JobPipelineSummaryService {

    private final ApplicationRepository applicationRepository;

    public JobPipelineSummaryService(ApplicationRepository applicationRepository) {
        this.applicationRepository = applicationRepository;
    }

    public List<JobPipelineSummaryResponse> summarize() {
        Map<UUID, long[]> byJob = new LinkedHashMap<>();
        for (ApplicationRepository.JobStatusCount row : applicationRepository.countByJobAndStatus(currentTenant())) {
            long count = row.getCount() == null ? 0 : row.getCount();
            // [total, progressed, rejected, hired]
            long[] totals = byJob.computeIfAbsent(row.getJobId(), id -> new long[4]);
            totals[0] += count;
            switch (PipelineOutcome.of(row.getStatus())) {
                case PROGRESSED -> totals[1] += count;
                case REJECTED -> totals[2] += count;
                case IN_PIPELINE -> { }
            }
            if (PipelineOutcome.isFilled(row.getStatus())) {
                totals[3] += count;
            }
        }
        return byJob.entrySet().stream()
                .map(e -> {
                    long[] t = e.getValue();
                    return new JobPipelineSummaryResponse(
                            e.getKey(), t[0], Math.max(0, t[0] - t[1] - t[2]), t[1], t[2], t[3]);
                })
                .sorted(Comparator.comparing(r -> r.jobId().toString()))
                .toList();
    }

    private static String currentTenant() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new IllegalStateException("Authenticated user is required");
        }
        if (user.tenantId() == null || user.tenantId().isBlank()) {
            throw new IllegalStateException("Authenticated user has no tenant");
        }
        return user.tenantId();
    }
}
