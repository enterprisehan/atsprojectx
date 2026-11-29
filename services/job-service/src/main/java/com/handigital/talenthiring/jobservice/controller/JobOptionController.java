package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.client.audit.AuditClient;
import com.handigital.talenthiring.jobservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.jobservice.dto.ApiResponse;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.CategoryResponse;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.CreateOptionRequest;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.OptionResponse;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.UpdateOptionRequest;
import com.handigital.talenthiring.jobservice.dto.option.JobOptionDtos.UsageResponse;
import com.handigital.talenthiring.jobservice.security.AuthenticatedUser;
import com.handigital.talenthiring.jobservice.service.JobOptionService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Configurable business options for requirements (V19), always in the caller's
 * tenant (taken from the access token only).
 *
 * <ul>
 *   <li>Reads: any staff user, so every form loads its choices from here.</li>
 *   <li>Writes (P1): {@code job.manage} held by a tenant-wide role
 *       (SYSTEM_ADMIN, MANAGEMENT, HR_MANAGER). There is no DELETE: options are
 *       deactivated, and every change is audited.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/jobs")
public class JobOptionController {

    static final Set<String> OPTION_ADMIN_USER_TYPES = Set.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER");

    private final JobOptionService optionService;
    private final AuditClient auditClient;

    @Autowired
    public JobOptionController(JobOptionService optionService,
                               @Autowired(required = false) AuditClient auditClient) {
        this.optionService = optionService;
        this.auditClient = auditClient;
    }

    @GetMapping("/option-categories")
    @PreAuthorize(JobController.STAFF_ONLY)
    public ResponseEntity<ApiResponse<List<CategoryResponse>>> categories() {
        return ResponseEntity.ok(ApiResponse.ok(optionService.listCategories()));
    }

    /** Options grouped by category. {@code categories} is a comma list; omitted = all. */
    @GetMapping("/options")
    @PreAuthorize(JobController.STAFF_ONLY)
    public ResponseEntity<ApiResponse<Map<String, List<OptionResponse>>>> options(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(value = "categories", required = false) String categories,
            @RequestParam(value = "includeInactive", defaultValue = "false") boolean includeInactive) {
        optionService.provisionDefaults(principal.tenantId());
        List<String> wanted = categories == null || categories.isBlank() ? List.of()
                : Arrays.stream(categories.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        return ResponseEntity.ok(ApiResponse.ok(
                optionService.listOptions(principal.tenantId(), wanted, includeInactive)));
    }

    @GetMapping("/options/{category}/{code}/usage")
    @PreAuthorize(JobController.STAFF_JOB_MANAGE)
    public ResponseEntity<ApiResponse<UsageResponse>> usage(@AuthenticationPrincipal AuthenticatedUser principal,
                                                            @PathVariable String category,
                                                            @PathVariable String code) {
        requireOptionAdmin(principal);
        return ResponseEntity.ok(ApiResponse.ok(optionService.usage(principal.tenantId(), category, code)));
    }

    @PostMapping("/options/{category}")
    @PreAuthorize(JobController.STAFF_JOB_MANAGE)
    public ResponseEntity<ApiResponse<OptionResponse>> create(@AuthenticationPrincipal AuthenticatedUser principal,
                                                              @PathVariable String category,
                                                              @Valid @RequestBody CreateOptionRequest request) {
        requireOptionAdmin(principal);
        OptionResponse created = optionService.create(principal.tenantId(), category, request, principal.userId());
        audit(principal, "JOB_OPTION_CREATED", created, "Option created: " + category + "/" + created.code());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(created));
    }

    @PutMapping("/options/{category}/{code}")
    @PreAuthorize(JobController.STAFF_JOB_MANAGE)
    public ResponseEntity<ApiResponse<OptionResponse>> update(@AuthenticationPrincipal AuthenticatedUser principal,
                                                              @PathVariable String category,
                                                              @PathVariable String code,
                                                              @Valid @RequestBody UpdateOptionRequest request) {
        requireOptionAdmin(principal);
        OptionResponse updated = optionService.update(principal.tenantId(), category, code, request,
                principal.userId());
        audit(principal, "JOB_OPTION_UPDATED", updated, "Option updated: " + category + "/" + code);
        return ResponseEntity.ok(ApiResponse.ok(updated));
    }

    @PostMapping("/options/{category}/{code}/deactivate")
    @PreAuthorize(JobController.STAFF_JOB_MANAGE)
    public ResponseEntity<ApiResponse<OptionResponse>> deactivate(@AuthenticationPrincipal AuthenticatedUser principal,
                                                                  @PathVariable String category,
                                                                  @PathVariable String code) {
        requireOptionAdmin(principal);
        OptionResponse option = optionService.setActive(principal.tenantId(), category, code, false,
                principal.userId());
        audit(principal, "JOB_OPTION_DEACTIVATED", option, "Option deactivated: " + category + "/" + code);
        return ResponseEntity.ok(ApiResponse.ok(option));
    }

    @PostMapping("/options/{category}/{code}/activate")
    @PreAuthorize(JobController.STAFF_JOB_MANAGE)
    public ResponseEntity<ApiResponse<OptionResponse>> activate(@AuthenticationPrincipal AuthenticatedUser principal,
                                                                @PathVariable String category,
                                                                @PathVariable String code) {
        requireOptionAdmin(principal);
        OptionResponse option = optionService.setActive(principal.tenantId(), category, code, true,
                principal.userId());
        audit(principal, "JOB_OPTION_ACTIVATED", option, "Option activated: " + category + "/" + code);
        return ResponseEntity.ok(ApiResponse.ok(option));
    }

    /** P1: job.manage (checked by @PreAuthorize) AND a tenant-wide role. */
    private static void requireOptionAdmin(AuthenticatedUser principal) {
        String type = principal.userType() == null ? "" : principal.userType().trim().toUpperCase(Locale.ROOT);
        if (!OPTION_ADMIN_USER_TYPES.contains(type)) {
            throw new AccessDeniedException("Only System Admin, Management or HR Manager can manage requirement options.");
        }
    }

    private void audit(AuthenticatedUser principal, String action, OptionResponse option, String detail) {
        if (auditClient == null) {
            return;
        }
        auditClient.emit(AuditEventPayload.builder()
                .action(action)
                .module("JOB")
                .entityType("job_option")
                .entityId(option.category() + "/" + option.code())
                .actorId(principal.userId())
                .actorName(principal.username() == null || principal.username().isBlank()
                        ? "User #" + principal.userId() : principal.username())
                .actorRole(principal.userType())
                .tenantId(principal.tenantId())
                .newValue(option.label() + (option.active() ? "" : " (inactive)"))
                .detail(detail)
                .build());
    }
}
