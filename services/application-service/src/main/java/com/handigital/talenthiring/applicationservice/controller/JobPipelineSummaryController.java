package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.ApiResponse;
import com.handigital.talenthiring.applicationservice.dto.JobPipelineSummaryResponse;
import com.handigital.talenthiring.applicationservice.service.JobPipelineSummaryService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Per-job pipeline counts backing Job Service's requirements report (Python
 * {@code GET /analytics/requirements-report}). Requires {@code analytics.view},
 * the permission the Python report route required.
 */
@RestController
@RequestMapping("/api/v1/applications/job-summary")
public class JobPipelineSummaryController {

    private final JobPipelineSummaryService jobPipelineSummaryService;

    public JobPipelineSummaryController(JobPipelineSummaryService jobPipelineSummaryService) {
        this.jobPipelineSummaryService = jobPipelineSummaryService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('analytics.view')")
    public ApiResponse<List<JobPipelineSummaryResponse>> jobSummary() {
        return ApiResponse.ok(jobPipelineSummaryService.summarize());
    }
}
