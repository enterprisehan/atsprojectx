package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.ApiResponse;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent.Status;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.repository.CandidateAccountProvisioningOutboxRepository;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Operator visibility into candidate account provisioning (Candidate Lifecycle
 * Step 4): what is pending, what was delivered, and what FAILED and why.
 * Admin-only (user.manage) and scoped to the caller's JWT tenant. Shows
 * identifiers, status, attempts, timing and the last safe error — never the
 * candidate's name, email or any token.
 */
@RestController
@RequestMapping("/api/v1/applications")
public class AccountProvisioningStatusController {

    static final int MAX_LIMIT = 200;

    public record ProvisioningStatusResponse(
            UUID eventId,
            UUID applicationId,
            Integer candidateId,
            String status,
            String triggerStatus,
            int attempts,
            OffsetDateTime nextAttemptAt,
            String lastError,
            String outcome,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            OffsetDateTime deliveredAt
    ) {
        static ProvisioningStatusResponse from(CandidateAccountProvisioningEvent event) {
            return new ProvisioningStatusResponse(event.getId(), event.getApplicationId(), event.getCandidateId(),
                    event.getStatus().name(), event.getTriggerStatus(), event.getAttempts(),
                    event.getStatus() == Status.PENDING ? event.getNextAttemptAt() : null,
                    event.getLastError(), event.getOutcome(), event.getCreatedAt(), event.getUpdatedAt(),
                    event.getDeliveredAt());
        }
    }

    private final CandidateAccountProvisioningOutboxRepository repository;

    public AccountProvisioningStatusController(CandidateAccountProvisioningOutboxRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/account-provisioning")
    @PreAuthorize("hasAuthority('user.manage')")
    public ApiResponse<List<ProvisioningStatusResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit) {
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, MAX_LIMIT)));
        List<CandidateAccountProvisioningEvent> events = status == null || status.isBlank()
                ? repository.findByTenantIdOrderByUpdatedAtDesc(caller.tenantId(), page)
                : repository.findByTenantIdAndStatusOrderByUpdatedAtDesc(caller.tenantId(), parse(status), page);
        return ApiResponse.ok(events.stream().map(ProvisioningStatusResponse::from).toList());
    }

    @GetMapping("/{applicationId}/account-provisioning")
    @PreAuthorize("hasAuthority('user.manage')")
    public ApiResponse<ProvisioningStatusResponse> forApplication(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID applicationId) {
        return ApiResponse.ok(repository.findByTenantIdAndApplicationId(caller.tenantId(), applicationId)
                .map(ProvisioningStatusResponse::from)
                .orElseThrow(() -> new ApplicationNotFoundException(
                        "No account provisioning for application " + applicationId)));
    }

    private static Status parse(String status) {
        try {
            return Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("status must be PENDING, DELIVERED or FAILED");
        }
    }
}
