package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.client.audit.AuditClient;
import com.handigital.talenthiring.candidateservice.client.audit.AuditEventPayload;

import com.handigital.talenthiring.candidateservice.dto.ApiResponse;
import com.handigital.talenthiring.candidateservice.dto.request.SingleCandidateTransferRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateCreateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateUpdateRequest;
import com.handigital.talenthiring.candidateservice.dto.response.CandidateResponse;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.exception.DuplicateCandidateException;
import com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException;
import com.handigital.talenthiring.candidateservice.mapper.CandidateDtoMapper;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.CandidateSelfAccess;
import com.handigital.talenthiring.candidateservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.candidateservice.security.TenantResolver;
import com.handigital.talenthiring.candidateservice.service.CandidateResumeMigrationService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/candidates")
public class CandidateController {

    private final CandidateService candidateService;
    private final CandidateDtoMapper candidateDtoMapper;
    private final CurrentRequestTokenResolver tokenResolver;
    private final CandidateResumeMigrationService resumeMigrationService;
    private final AuditClient auditClient;

    public CandidateController(
            CandidateService candidateService,
            CandidateDtoMapper candidateDtoMapper,
            CurrentRequestTokenResolver tokenResolver,
            CandidateResumeMigrationService resumeMigrationService
    ) {
        this(candidateService, candidateDtoMapper, tokenResolver, resumeMigrationService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CandidateController(
            CandidateService candidateService,
            CandidateDtoMapper candidateDtoMapper,
            CurrentRequestTokenResolver tokenResolver,
            CandidateResumeMigrationService resumeMigrationService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) AuditClient auditClient
    ) {
        this.candidateService = candidateService;
        this.candidateDtoMapper = candidateDtoMapper;
        this.tokenResolver = tokenResolver;
        this.resumeMigrationService = resumeMigrationService;
        this.auditClient = auditClient;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('candidate.create')")
    public ResponseEntity<ApiResponse<CandidateResponse>> create(
            @Valid @RequestBody CandidateCreateRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        Candidate candidate =
                candidateDtoMapper.toCandidate(request, effectiveTenant);

        if ((candidate.getRecruiter() == null || candidate.getRecruiter().isBlank()) && authenticatedUser != null) {
            candidate.setRecruiter(authenticatedUser.username());
        }

        try {
            Candidate created = candidateService.create(
                    candidate,
                    request.getResume(),
                    forwardableAuthorization()
            );

            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("CANDIDATE_CREATED")
                        .module("CANDIDATE")
                        .entityType("candidate")
                        .entityId(created.getId() != null ? created.getId().toString() : null)
                        .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                        .actorName(resolveActorName(authenticatedUser))
                        .actorRole(resolveActorRole(authenticatedUser))
                        .tenantId(effectiveTenant)
                        .newValue(created.getName())
                        .sourceService("candidate-service")
                        .detail("Candidate created: " + created.getName())
                        .build());
            }

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(ApiResponse.ok(CandidateResponse.from(created)));
        } catch (DuplicateCandidateException ex) {
            if (auditClient != null) {
                String maskedEmail = maskEmail(request.getEmail());
                String reason = "Candidate already exists with email: " + maskedEmail;
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("CANDIDATE_CREATION_FAILED")
                        .outcome("FAILED")
                        .module("CANDIDATE")
                        .entityType("candidate")
                        .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                        .actorName(resolveActorName(authenticatedUser))
                        .actorRole(resolveActorRole(authenticatedUser))
                        .tenantId(effectiveTenant)
                        .sourceService("candidate-service")
                        .reason(reason)
                        .detail("Candidate registration failed: " + reason)
                        .build());
            }
            throw ex;
        }
    }

    @GetMapping("/{candidateId}/resume")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ResponseEntity<byte[]> downloadResume(
            @PathVariable Integer candidateId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        CandidateService.ResumeDownloadData resume =
                candidateService.getResume(
                        candidateId,
                        effectiveTenant,
                        forwardableAuthorization()
                );

        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("RESUME_DOWNLOADED")
                    .module("CANDIDATE")
                    .entityType("candidate")
                    .entityId(candidateId.toString())
                    .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                    .actorName(resolveActorName(authenticatedUser))
                    .actorRole(resolveActorRole(authenticatedUser))
                    .tenantId(effectiveTenant)
                    .detail("Candidate resume downloaded (filename=" + resume.filename() + ")")
                    .build());
        }

        HttpHeaders headers = new HttpHeaders();

        headers.setContentType(
                MediaType.parseMediaType(resume.mediaType())
        );

        headers.setContentDisposition(
                ContentDisposition.attachment()
                        .filename(resume.filename() + "." + resume.extension())
                        .build()
        );

        headers.setContentLength(resume.data().length);

        return ResponseEntity.ok()
                .headers(headers)
                .body(resume.data());
    }

    @GetMapping("/{candidateId}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ResponseEntity<ApiResponse<CandidateResponse>> getById(
            @PathVariable Integer candidateId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        Candidate candidate =
                candidateService.getById(candidateId, effectiveTenant);

        return ResponseEntity.ok(
                ApiResponse.ok(CandidateResponse.from(candidate))
        );
    }

    @GetMapping("/by-email")
    @PreAuthorize("hasAuthority('candidate.view') or hasAuthority('candidate_portal.view')")
    public ResponseEntity<ApiResponse<CandidateResponse>> getByEmail(
            @RequestParam String email,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        // Checked before any lookup, so a refusal never reveals whether
        // another candidate exists.
        CandidateSelfAccess.requireEmailAccess(email, authenticatedUser);

        Candidate candidate =
                candidateService.getByEmail(email, effectiveTenant);

        if (candidate == null) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(
                ApiResponse.ok(CandidateResponse.from(candidate))
        );
    }

    @PutMapping("/{candidateId}")
    @PreAuthorize("hasAuthority('candidate.edit')")
    public ResponseEntity<ApiResponse<CandidateResponse>> update(
            @PathVariable Integer candidateId,
            @Valid @RequestBody CandidateUpdateRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        Candidate candidate =
                candidateService.getById(candidateId, effectiveTenant);

        candidateDtoMapper.updateCandidate(candidate, request);

        try {
            Candidate updated = candidateService.update(
                    candidate,
                    effectiveTenant,
                    request.getResume(),
                    forwardableAuthorization()
            );
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("CANDIDATE_UPDATED")
                        .module("CANDIDATE")
                        .entityType("candidate")
                        .entityId(candidateId.toString())
                        .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                        .actorName(resolveActorName(authenticatedUser))
                        .actorRole(resolveActorRole(authenticatedUser))
                        .tenantId(effectiveTenant)
                        .newValue(updated.getName())
                        .sourceService("candidate-service")
                        .detail("Candidate profile updated: " + updated.getName())
                        .build());
            }
            return ResponseEntity.ok(
                    ApiResponse.ok(CandidateResponse.from(updated))
            );
        } catch (DuplicateCandidateException ex) {
            if (auditClient != null) {
                String email = request.getEmail() != null ? request.getEmail() : candidate.getEmail();
                String maskedEmail = maskEmail(email);
                String reason = "Candidate already exists with email: " + maskedEmail;
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("CANDIDATE_UPDATE_FAILED")
                        .outcome("FAILED")
                        .module("CANDIDATE")
                        .entityType("candidate")
                        .entityId(candidateId.toString())
                        .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                        .actorName(resolveActorName(authenticatedUser))
                        .actorRole(resolveActorRole(authenticatedUser))
                        .tenantId(effectiveTenant)
                        .sourceService("candidate-service")
                        .reason(reason)
                        .detail("Candidate update failed: " + reason)
                        .build());
            }
            throw ex;
        }
    }

    @PostMapping("/{candidateId}/transfer")
    @PreAuthorize("hasAuthority('candidate.edit')")
    public ResponseEntity<ApiResponse<CandidateResponse>> transferCandidate(
            @PathVariable Integer candidateId,
            @Valid @RequestBody SingleCandidateTransferRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        String targetRecruiter = request.getTargetRecruiter();

        try {
            Candidate updated = candidateService.transferSingle(
                    candidateId,
                    targetRecruiter,
                    effectiveTenant
            );

            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("CANDIDATE_TRANSFERRED")
                        .module("CANDIDATE")
                        .entityType("candidate")
                        .entityId(candidateId.toString())
                        .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                        .actorName(resolveActorName(authenticatedUser))
                        .actorRole(resolveActorRole(authenticatedUser))
                        .tenantId(effectiveTenant)
                        .newValue(targetRecruiter)
                        .sourceService("candidate-service")
                        .detail("Candidate transferred to recruiter: " + targetRecruiter)
                        .build());
            }

            return ResponseEntity.ok(
                    ApiResponse.ok(CandidateResponse.from(updated))
            );
        } catch (InvalidRecruiterTransferException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("CANDIDATE_TRANSFER_FAILED")
                        .outcome("FAILED")
                        .module("CANDIDATE")
                        .entityType("candidate")
                        .entityId(candidateId.toString())
                        .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                        .actorName(resolveActorName(authenticatedUser))
                        .actorRole(resolveActorRole(authenticatedUser))
                        .tenantId(effectiveTenant)
                        .newValue(targetRecruiter)
                        .sourceService("candidate-service")
                        .reason(ex.getMessage())
                        .detail("Candidate transfer failed: " + ex.getMessage())
                        .build());
            }
            throw ex;
        }
    }

    @DeleteMapping("/{candidateId}")
    @PreAuthorize("hasAuthority('candidate.delete')")
    public ResponseEntity<Void> deleteCandidate(
            @PathVariable Integer candidateId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        candidateService.delete(
                candidateId,
                effectiveTenant,
                authenticatedUser != null ? authenticatedUser.username() : "system",
                forwardableAuthorization()
        );

        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("CANDIDATE_DELETED")
                    .module("CANDIDATE")
                    .entityType("candidate")
                    .entityId(candidateId.toString())
                    .actorId(authenticatedUser != null ? authenticatedUser.userId() : null)
                    .actorName(resolveActorName(authenticatedUser))
                    .actorRole(resolveActorRole(authenticatedUser))
                    .tenantId(effectiveTenant)
                    .detail("Candidate deleted (id=" + candidateId + ")")
                    .build());
        }

        return ResponseEntity.noContent().build();
    }

    /**
     * Safe, restartable, one-batch-at-a-time migration of existing
     * candidates' legacy BYTEA resumes to Document Service.
     */
    @PostMapping("/migrate-resumes")
    @PreAuthorize("hasAuthority('candidate.delete')")
    public ResponseEntity<ApiResponse<CandidateResumeMigrationService.MigrationResult>> migrateResumes(
            @RequestParam(defaultValue = "50") int batchSize,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal AuthenticatedUser authenticatedUser
    ) {
        String effectiveTenant =
                TenantResolver.resolveTenant(tenantHeader, authenticatedUser);

        CandidateResumeMigrationService.MigrationResult result =
                resumeMigrationService.migrateBatch(
                        effectiveTenant,
                        batchSize,
                        forwardableAuthorization()
                );

        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    private String forwardableAuthorization() {
        return tokenResolver.currentBearerToken().orElse(null);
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

    private String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "***";
        }
        String trimmed = email.trim();
        int atIndex = trimmed.indexOf('@');
        if (atIndex <= 0) {
            return "***";
        }
        String local = trimmed.substring(0, atIndex);
        String domain = trimmed.substring(atIndex);
        if (local.length() <= 1) {
            return "*" + domain;
        }
        if (local.length() == 2) {
            return local.charAt(0) + "*" + domain;
        }
        return local.charAt(0) + "***" + local.charAt(local.length() - 1) + domain;
    }
}