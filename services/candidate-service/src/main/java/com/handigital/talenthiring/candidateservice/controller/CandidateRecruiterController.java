package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.client.audit.AuditClient;
import com.handigital.talenthiring.candidateservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.candidateservice.dto.ApiResponse;
import com.handigital.talenthiring.candidateservice.dto.request.BulkCandidateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateTransferRequest;
import com.handigital.talenthiring.candidateservice.dto.response.CandidateSummaryResponse;
import com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.TenantResolver;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/candidates")
public class CandidateRecruiterController {

    private final CandidateService candidateService;
    private final AuditClient auditClient;

    public CandidateRecruiterController(CandidateService candidateService) {
        this(candidateService, null);
    }

    @Autowired
    public CandidateRecruiterController(
            CandidateService candidateService,
            @Autowired(required = false) AuditClient auditClient
    ) {
        this.candidateService = candidateService;
        this.auditClient = auditClient;
    }

    @GetMapping("/by-recruiter/{recruiter}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ResponseEntity<ApiResponse<List<CandidateSummaryResponse>>> candidatesByRecruiter(
            @PathVariable String recruiter,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant = TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        List<CandidateSummaryResponse> response = candidateService
                .listByRecruiter(effectiveTenant, recruiter)
                .stream()
                .map(CandidateSummaryResponse::from)
                .toList();

        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @PostMapping("/transfer")
    @PreAuthorize("hasAuthority('candidate.edit')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> transferCandidates(
            @Valid @RequestBody CandidateTransferRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant = TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        try {
            Map<String, Object> result = candidateService.transfer(
                    effectiveTenant,
                    request.getFromRecruiter(),
                    request.getToRecruiter(),
                    request.getIds()
            );

            // Legacy wording; the frontend shows this message as the toast.
            String message = "Transferred " + result.get("affected") + " candidate(s) from "
                    + result.get("from") + " to " + result.get("to");
            return ResponseEntity.ok(ApiResponse.ok(message, result));
        } catch (InvalidRecruiterTransferException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("CANDIDATE_TRANSFER_FAILED")
                        .outcome("FAILED")
                        .module("CANDIDATE")
                        .entityType("candidate")
                        .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                        .actorName(resolveActorName(authenticatedUser))
                        .actorRole(resolveActorRole(authenticatedUser))
                        .tenantId(effectiveTenant)
                        .previousValue(request.getFromRecruiter())
                        .newValue(request.getToRecruiter())
                        .sourceService("candidate-service")
                        .reason(ex.getMessage())
                        .detail("Bulk candidate transfer failed: " + ex.getMessage())
                        .build());
            }
            throw ex;
        }
    }

    @PostMapping("/bulk")
    @PreAuthorize("hasAuthority('bulk.manage')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> bulkCandidates(
            @Valid @RequestBody BulkCandidateRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant = TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        Map<String, Object> result = candidateService.bulk(
                effectiveTenant,
                request.getAction(),
                request.getIds(),
                request.getValue()
        );

        return ResponseEntity.ok(ApiResponse.ok(result.get("affected") + " candidate(s) updated", result));
    }

    private String resolveActorName(AuthenticatedUser user) {
        if (user == null) return "system";
        if (user.username() != null && !user.username().isBlank()) return user.username();
        return user.userId() != null ? "User #" + user.userId() : "system";
    }

    private String resolveActorRole(AuthenticatedUser user) {
        if (user == null || user.userType() == null || user.userType().isBlank()) return "SYSTEM";
        return user.userType();
    }
}
