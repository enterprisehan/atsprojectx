package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.CandidateJobView;
import com.handigital.talenthiring.jobservice.security.ServicePrincipal;
import com.handigital.talenthiring.jobservice.service.JobService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The candidate-safe view of one job, for Application Service only
 * (InternalSecurityConfig: an Application Service token with scope
 * job.candidate-view:read). Application Service calls it only after checking
 * that the job belongs to an application of the authenticated candidate, so a
 * candidate never names an arbitrary job here: candidate tokens cannot reach
 * this path, and GET /api/v1/jobs/{id} is staff-only. The tenant comes from the
 * service token alone; another tenant's job, or none at all, is the same 404.
 */
@RestController
public class InternalCandidateJobViewController {

    public static final String CANDIDATE_VIEW_PATH = "/internal/v1/jobs/{jobId}/candidate-view";

    private final JobService jobService;

    public InternalCandidateJobViewController(JobService jobService) {
        this.jobService = jobService;
    }

    @GetMapping(CANDIDATE_VIEW_PATH)
    public ResponseEntity<CandidateJobView> candidateView(@AuthenticationPrincipal ServicePrincipal caller,
                                                          @PathVariable UUID jobId) {
        if (caller == null) {
            throw new InsufficientAuthenticationException("Not authenticated.");
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(jobService.getCandidateJobView(jobId, caller.tenantId()));
    }
}
