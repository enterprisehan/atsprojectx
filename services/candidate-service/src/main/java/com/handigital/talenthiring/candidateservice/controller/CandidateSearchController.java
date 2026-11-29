package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.dto.ApiResponse;
import com.handigital.talenthiring.candidateservice.dto.PagedResponse;
import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.dto.response.CandidateSummaryResponse;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteria;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteriaParser;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.TenantResolver;
import com.handigital.talenthiring.candidateservice.service.CandidateExportService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/candidates")
public class CandidateSearchController {

    private final CandidateService candidateService;
    private final CandidateExportService candidateExportService;
    private final CandidateSearchCriteriaParser criteriaParser;

    public CandidateSearchController(
            CandidateService candidateService,
            CandidateExportService candidateExportService,
            CandidateSearchCriteriaParser criteriaParser
    ) {
        this.candidateService = candidateService;
        this.candidateExportService = candidateExportService;
        this.criteriaParser = criteriaParser;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('candidate.view')")
    public ResponseEntity<ApiResponse<PagedResponse<CandidateSummaryResponse>>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant = TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        if (page < 1) {
            throw new IllegalArgumentException("Page must be greater than or equal to 1");
        }
        if (size <= 0) {
            throw new IllegalArgumentException("Size must be greater than 0");
        }

        Pageable pageable = PageRequest.of(page - 1, size);
        Page<Candidate> candidates = candidateService.listAll(effectiveTenant, pageable);
        Page<CandidateSummaryResponse> response = candidates.map(CandidateSummaryResponse::from);

        return ResponseEntity.ok(ApiResponse.ok(toPagedResponse(response, page, size)));
    }

    @GetMapping("/search")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ResponseEntity<ApiResponse<PagedResponse<CandidateSummaryResponse>>> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String recruiter,
            @RequestParam(required = false) String client,
            @RequestParam(required = false) String ids,
            @RequestParam(required = false) String experienceBand,
            @RequestParam(required = false) Double experienceMin,
            @RequestParam(required = false) Double experienceMax,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant = TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        if (page < 1) {
            throw new IllegalArgumentException("Page must be greater than or equal to 1");
        }
        if (size <= 0) {
            throw new IllegalArgumentException("Size must be greater than 0");
        }

        CandidateSearchCriteria criteria = criteriaParser.parse(
                q, recruiter, client, ids, experienceBand, experienceMin, experienceMax, page, size
        );

        Pageable pageable = PageRequest.of(page - 1, size);
        Page<Candidate> candidates = candidateService.search(
                effectiveTenant,
                criteria.q(),
                criteria.recruiter(),
                criteria.client(),
                criteria.ids(),
                criteria.experienceMin(),
                criteria.experienceMax(),
                criteria.experienceMinExclusive(),
                pageable
        );

        Page<CandidateSummaryResponse> response = candidates.map(CandidateSummaryResponse::from);
        return ResponseEntity.ok(ApiResponse.ok(toPagedResponse(response, page, size)));
    }

    private static <T> PagedResponse<T> toPagedResponse(Page<T> page, int externalPage, int size) {
        long total = page.getTotalElements();
        int pages = total == 0 ? 0 : page.getTotalPages();
        return new PagedResponse<>(page.getContent(), total, externalPage, size, pages);
    }

    @GetMapping(value = "/export", produces = "text/csv")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ResponseEntity<byte[]> exportCandidates(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String recruiter,
            @RequestParam(required = false) String client,
            @RequestParam(required = false) String ids,
            @RequestParam(required = false) String experienceBand,
            @RequestParam(required = false) Double experienceMin,
            @RequestParam(required = false) Double experienceMax,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant = TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        CandidateSearchCriteria criteria = criteriaParser.parse(
                q, recruiter, client, ids, experienceBand, experienceMin, experienceMax, 0, 10_000
        );

        ExportResult exportResult = candidateExportService.exportCsv(effectiveTenant, criteria);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"candidates.csv\"");
        headers.set("X-Total-Rows", String.valueOf(exportResult.totalRows()));

        if (criteria.ids() != null && exportResult.missingIds() != null && !exportResult.missingIds().isEmpty()) {
            headers.set(
                    "X-Missing-Ids",
                    exportResult.missingIds().stream()
                            .map(String::valueOf)
                            .collect(Collectors.joining(","))
            );
        }

        return ResponseEntity.ok()
                .headers(headers)
                .body(exportResult.data());
    }
}
