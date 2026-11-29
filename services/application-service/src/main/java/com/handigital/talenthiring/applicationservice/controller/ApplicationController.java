package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.client.DownloadedDocument;
import com.handigital.talenthiring.applicationservice.dto.ApiResponse;
import com.handigital.talenthiring.applicationservice.dto.ApplicationResponse;
import com.handigital.talenthiring.applicationservice.dto.ApplicationTimelineEntryResponse;
import com.handigital.talenthiring.applicationservice.dto.CandidatePortalApplicationResponse;
import com.handigital.talenthiring.applicationservice.dto.BulkApplicationStatusRequest;
import com.handigital.talenthiring.applicationservice.dto.CreateApplicationRequest;
import com.handigital.talenthiring.applicationservice.dto.UpdateApplicationStatusRequest;
import com.handigital.talenthiring.applicationservice.service.ApplicationService;
import jakarta.validation.Valid;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/applications")
public class ApplicationController {

    private final ApplicationService applicationService;

    public ApplicationController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('candidate.create')")
    public ApiResponse<ApplicationResponse> create(
            @Valid @RequestBody CreateApplicationRequest request
    ) {
        return ApiResponse.ok(applicationService.create(request));
    }

    @RequestMapping(value = "/{applicationId}/status", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ApiResponse<ApplicationResponse> updateStatus(
            @PathVariable UUID applicationId,
            @Valid @RequestBody UpdateApplicationStatusRequest request
    ) {
        if (request.getAction() != null && !request.getAction().isBlank()) {
            return ApiResponse.ok(
                    applicationService.updateStatus(
                            applicationId,
                            request.getAction(),
                            request.getReason()
                    )
            );
        }

        return ApiResponse.ok(
                applicationService.updateStatus(
                        applicationId,
                        request.getStatus(),
                        request.getReason()
                )
        );
    }

    /*
     * Move many applications to one target status.
     *
     * Replaces the legacy candidate-level "bulk status" action: pipeline
     * status is owned here, so a bulk move is an Application Service
     * operation. Each row still passes the full transition/permission/reason
     * checks; rows the workflow refuses are reported in data.skipped.
     */
    @PostMapping("/bulk-status")
    @PreAuthorize("hasAuthority('bulk.manage')")
    public ApiResponse<Map<String, Object>> bulkUpdateStatus(
            @Valid @RequestBody BulkApplicationStatusRequest request
    ) {
        Map<String, Object> result =
                applicationService.bulkUpdateStatus(
                        request.getApplicationIds(),
                        request.getStatus()
                );

        return ApiResponse.ok(
                result.get("affected") + " application(s) updated",
                result
        );
    }

    @GetMapping("/{applicationId}/actions")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<Map<String, Object>>> getAvailableActions(
            @PathVariable UUID applicationId
    ) {
        return ApiResponse.ok(
                applicationService.getAvailableActions(applicationId)
        );
    }

    /*
     * Resolve the Application Service application for a candidate/job pair.
     *
     * Candidate Service owns candidate identity.
     * Job Service owns the job.
     * Application Service owns the candidateId <-> jobId relationship.
     *
     * Therefore the frontend must not try to construct an application UUID
     * from the candidate record itself.
     */
    @GetMapping("/by-candidate/{candidateId}/job/{jobId}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<ApplicationResponse> getByCandidateAndJob(
            @PathVariable Integer candidateId,
            @PathVariable UUID jobId
    ) {
        return ApiResponse.ok(
                applicationService.getByCandidateAndJob(
                        candidateId,
                        jobId
                )
        );
    }

    /**
     * Candidate portal: returns all applications belonging to the authenticated candidate.
     * CANDIDATE-only — identity is the JWT's candidateId claim (see ApplicationService).
     */
    @GetMapping("/my-applications")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<List<CandidatePortalApplicationResponse>> getMyApplications() {
        return ApiResponse.ok(
                applicationService.getMyApplications()
        );
    }

    /**
     * Candidate portal: returns a single application belonging to the authenticated candidate.
     * CANDIDATE-only — identity is the JWT's candidateId claim (see ApplicationService).
     */
    @GetMapping("/my-applications/{applicationId}")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<CandidatePortalApplicationResponse> getMyApplication(
            @PathVariable UUID applicationId
    ) {
        return ApiResponse.ok(
                applicationService.getMyApplication(applicationId)
        );
    }

    /**
     * Candidate portal: responds to JD confirmation directly from the candidate portal.
     * CANDIDATE-only.
     */
    @PostMapping("/my-applications/{applicationId}/jd-confirmation")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<com.handigital.talenthiring.applicationservice.dto.PublicActionResponse> respondToMyJdConfirmation(
            @PathVariable UUID applicationId,
            @Valid @RequestBody com.handigital.talenthiring.applicationservice.dto.JdConfirmationRequest request
    ) {
        return ApiResponse.ok(
                applicationService.respondToMyJdConfirmation(applicationId, request)
        );
    }

    /*
     * Return applications filtered by their pipeline status.
     *
     * Application Service owns pipeline status, so this filter belongs here
     * rather than in Candidate Service.
     */
    @GetMapping("/by-status/{status}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationResponse>> getByStatus(
            @PathVariable String status
    ) {
        return ApiResponse.ok(
                applicationService.getByStatus(status)
        );
    }

    /*
     * Return applications associated with a specific job.
     */
    @GetMapping("/by-job/{jobId}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationResponse>> getByJobId(
            @PathVariable UUID jobId
    ) {
        return ApiResponse.ok(
                applicationService.getByJobId(jobId)
        );
    }

    /*
     * Return applications associated with a specific candidate.
     */
    @GetMapping("/by-candidate/{candidateId}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationResponse>> getByCandidateId(
            @PathVariable Integer candidateId
    ) {
        return ApiResponse.ok(
                applicationService.getByCandidateId(candidateId)
        );
    }

    /*
     * Return all applications belonging to the supplied candidate IDs.
     *
     * This is intentionally a batch endpoint so consumers can enrich a
     * candidate page with application data using one HTTP request instead
     * of one request per candidate.
     *
     * A candidate may have multiple applications, so the response contains
     * every matching application rather than assuming one application per
     * candidate.
     *
     * Example:
     * GET /api/v1/applications/by-candidates?ids=101,102,103
     */
    @GetMapping("/by-candidates")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationResponse>> getByCandidateIds(
            @RequestParam String ids
    ) {
        if (ids == null || ids.isBlank()) {
            throw new IllegalArgumentException("ids is required");
        }

        List<Integer> candidateIds = Arrays.stream(ids.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(value -> {
                    try {
                        return Integer.valueOf(value);
                    } catch (NumberFormatException exception) {
                        throw new IllegalArgumentException(
                                "All candidate IDs must be valid integers"
                        );
                    }
                })
                .distinct()
                .toList();

        if (candidateIds.isEmpty()) {
            throw new IllegalArgumentException("At least one candidate ID is required");
        }

        return ApiResponse.ok(
                applicationService.getByCandidateIds(candidateIds)
        );
    }

    @GetMapping("/by-recruiter/{recruiter}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationResponse>> getByRecruiter(
            @PathVariable String recruiter
    ) {
        return ApiResponse.ok(
                applicationService.getByRecruiter(recruiter)
        );
    }

    @GetMapping("/by-recruiter-user/{recruiterUserId}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationResponse>> getByRecruiterUserId(
            @PathVariable Integer recruiterUserId
    ) {
        return ApiResponse.ok(
                applicationService.getByRecruiterUserId(recruiterUserId)
        );
    }

    @GetMapping("/{applicationId}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<ApplicationResponse> getById(
            @PathVariable UUID applicationId
    ) {
        return ApiResponse.ok(
                applicationService.getById(applicationId)
        );
    }

    @GetMapping
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationResponse>> getAll() {
        return ApiResponse.ok(applicationService.getAll());
    }

    @GetMapping("/{applicationId}/resume")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ResponseEntity<Resource> getResume(
            @PathVariable UUID applicationId
    ) {
        DownloadedDocument response =
                applicationService.getResume(applicationId);

        HttpHeaders headers = new HttpHeaders();

        headers.setContentDispositionFormData(
                "attachment",
                response.originalFilename()
        );

        headers.setContentType(
                MediaType.parseMediaType(response.contentType())
        );

        headers.setContentLength(response.fileSize());

        return ResponseEntity
                .ok()
                .headers(headers)
                .body(new ByteArrayResource(response.content()));
    }

    @GetMapping("/{applicationId}/timeline")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<ApplicationTimelineEntryResponse>> getTimeline(
            @PathVariable UUID applicationId
    ) {
        return ApiResponse.ok(
                applicationService.getTimeline(applicationId)
        );
    }
}