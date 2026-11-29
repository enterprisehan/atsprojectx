package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.ApiResponse;
import com.handigital.talenthiring.jobservice.dto.RequirementReportRow;
import com.handigital.talenthiring.jobservice.security.AuthenticatedUser;
import com.handigital.talenthiring.jobservice.service.RequirementsReportService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Analytics routes hosted by Job Service. Only the requirements report is
 * migrated: Python's {@code GET /analytics/requirements-report}, same path,
 * same {@code analytics.view} permission, tenant-wide like the Python report.
 */
@RestController
@RequestMapping("/api/v1/analytics")
public class AnalyticsController {

    private final RequirementsReportService requirementsReportService;

    public AnalyticsController(RequirementsReportService requirementsReportService) {
        this.requirementsReportService = requirementsReportService;
    }

    @GetMapping("/requirements-report")
    @PreAuthorize("hasAuthority('analytics.view') and !principal.isCandidate()")
    public ResponseEntity<ApiResponse<List<RequirementReportRow>>> requirementsReport(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(ApiResponse.ok(requirementsReportService.buildAll(principal.tenantId())));
    }
}
