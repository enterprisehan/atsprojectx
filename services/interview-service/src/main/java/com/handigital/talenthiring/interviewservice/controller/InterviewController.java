package com.handigital.talenthiring.interviewservice.controller;

import com.handigital.talenthiring.interviewservice.client.audit.AuditClient;
import com.handigital.talenthiring.interviewservice.client.audit.AuditEventPayload;

import com.handigital.talenthiring.interviewservice.dto.ApiResponse;
import com.handigital.talenthiring.interviewservice.dto.CreateInterviewRequest;
import com.handigital.talenthiring.interviewservice.dto.InterviewResponse;
import com.handigital.talenthiring.interviewservice.dto.PagedResponse;
import com.handigital.talenthiring.interviewservice.dto.RescheduleInterviewRequest;
import com.handigital.talenthiring.interviewservice.exception.InvalidCancellationException;
import com.handigital.talenthiring.interviewservice.exception.InvalidInterviewRequestException;
import com.handigital.talenthiring.interviewservice.exception.InvalidScheduleException;
import com.handigital.talenthiring.interviewservice.exception.PanelOutcomeConflictException;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.service.InterviewService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

import com.handigital.talenthiring.interviewservice.dto.FeedbackResponse;
import com.handigital.talenthiring.interviewservice.dto.PanelOutcomeResponse;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.service.InterviewFeedbackService;
import com.handigital.talenthiring.interviewservice.service.InterviewPanelOutcomeService;

@RestController
@RequestMapping("/api/v1/interviews")
public class InterviewController {

    private final InterviewService interviewService;
    private final InterviewFeedbackService interviewFeedbackService;
    private final InterviewPanelOutcomeService panelOutcomeService;
    private final AuditClient auditClient;

    public InterviewController(InterviewService interviewService,
                               InterviewFeedbackService interviewFeedbackService,
                               InterviewPanelOutcomeService panelOutcomeService) {
        this(interviewService, interviewFeedbackService, panelOutcomeService, null);
    }

    public InterviewController(InterviewService interviewService,
                               InterviewFeedbackService interviewFeedbackService,
                               AuditClient auditClient) {
        this(interviewService, interviewFeedbackService, null, auditClient);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public InterviewController(InterviewService interviewService,
                               InterviewFeedbackService interviewFeedbackService,
                               InterviewPanelOutcomeService panelOutcomeService,
                               @org.springframework.beans.factory.annotation.Autowired(required = false) AuditClient auditClient) {
        this.interviewService = interviewService;
        this.interviewFeedbackService = interviewFeedbackService;
        this.panelOutcomeService = panelOutcomeService;
        this.auditClient = auditClient;
    }

    /**
     * candidate.view is required too: the applicationId is resolved through
     * application-service with the caller's own JWT, which needs it there.
     */
    @PostMapping
    @PreAuthorize("hasAuthority('interview.schedule') and hasAuthority('candidate.view')")
    public ResponseEntity<ApiResponse<InterviewResponse>> create(
            @Valid @RequestBody CreateInterviewRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        try {
            InterviewResponse response = interviewService.create(request, principal);
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("INTERVIEW_SCHEDULED")
                        .module("INTERVIEW")
                        .entityType("interview")
                        .entityId(response.id() != null ? response.id().toString() : null)
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .newValue(response.round())
                        .sourceService("interview-service")
                        .detail("Interview scheduled for round: " + response.round())
                        .build());
            }
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(ApiResponse.ok("Interview scheduled", response));
        } catch (InvalidScheduleException | InvalidInterviewRequestException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("INTERVIEW_SCHEDULING_FAILED")
                        .outcome("FAILED")
                        .module("INTERVIEW")
                        .entityType("interview")
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .reason(ex.getMessage())
                        .detail("Interview scheduling failed: " + ex.getMessage())
                        .sourceService("interview-service")
                        .build());
            }
            throw ex;
        }
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('interview.schedule', 'interview.feedback')")
    public ApiResponse<PagedResponse<InterviewResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(required = false) UUID applicationId,
            @RequestParam(required = false) Integer candidateId,
            @RequestParam(required = false) UUID jobId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(
                interviewService.list(principal, applicationId, candidateId, jobId, status, page, size));
    }

    @GetMapping("/{interviewId}")
    @PreAuthorize("hasAnyAuthority('interview.schedule', 'interview.feedback')")
    public ApiResponse<InterviewResponse> get(
            @PathVariable UUID interviewId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(interviewService.get(interviewId, principal));
    }

    /** Soft cancel, not a delete. No request body; an optional ?reason= is recorded. */
    @DeleteMapping("/{interviewId}")
    @PreAuthorize("hasAuthority('interview.schedule')")
    public ApiResponse<InterviewResponse> cancel(
            @PathVariable UUID interviewId,
            @RequestParam(required = false) String reason,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        try {
            InterviewResponse response = interviewService.cancel(interviewId, reason, principal);
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("INTERVIEW_CANCELLED")
                        .module("INTERVIEW")
                        .entityType("interview")
                        .entityId(interviewId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .reason(reason)
                        .sourceService("interview-service")
                        .detail("Interview cancelled" + (reason != null ? ": " + reason : ""))
                        .build());
            }
            return ApiResponse.ok("Interview cancelled", response);
        } catch (InvalidCancellationException | InvalidInterviewRequestException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("INTERVIEW_CANCELLATION_FAILED")
                        .outcome("FAILED")
                        .module("INTERVIEW")
                        .entityType("interview")
                        .entityId(interviewId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .reason(ex.getMessage())
                        .detail("Interview cancellation failed: " + ex.getMessage())
                        .sourceService("interview-service")
                        .build());
            }
            throw ex;
        }
    }

    @PutMapping("/{interviewId}/reschedule")
    @PreAuthorize("hasAuthority('interview.schedule')")
    public ApiResponse<InterviewResponse> reschedule(
            @PathVariable UUID interviewId,
            @Valid @RequestBody RescheduleInterviewRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        try {
            InterviewResponse response = interviewService.reschedule(interviewId, request, principal);
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("INTERVIEW_RESCHEDULED")
                        .module("INTERVIEW")
                        .entityType("interview")
                        .entityId(interviewId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .sourceService("interview-service")
                        .detail("Interview rescheduled")
                        .build());
            }
            return ApiResponse.ok("Interview rescheduled", response);
        } catch (InvalidScheduleException | InvalidCancellationException | InvalidInterviewRequestException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("INTERVIEW_RESCHEDULE_FAILED")
                        .outcome("FAILED")
                        .module("INTERVIEW")
                        .entityType("interview")
                        .entityId(interviewId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .reason(ex.getMessage())
                        .detail("Interview reschedule failed: " + ex.getMessage())
                        .sourceService("interview-service")
                        .build());
            }
            throw ex;
        }
    }

    /**
     * Candidate Portal: retrieves all interviews scheduled for a specific application.
     * CANDIDATE-only — verified against JWT candidateId.
     */
    @GetMapping("/my-interviews/by-application/{applicationId}")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<java.util.List<InterviewResponse>> getMyInterviewsForApplication(
            @PathVariable UUID applicationId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(interviewService.getMyInterviewsForApplication(applicationId, principal));
    }

    @PostMapping("/{interviewId}/feedback")
    @PreAuthorize("hasAuthority('interview.feedback')")
    public ResponseEntity<ApiResponse<FeedbackResponse>> submitFeedback(
            @PathVariable UUID interviewId,
            @Valid @RequestBody SubmitFeedbackRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        FeedbackResponse response = interviewFeedbackService.submitFeedback(interviewId, request, principal);
        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("INTERVIEW_FEEDBACK_SUBMITTED")
                    .module("INTERVIEW")
                    .entityType("interview")
                    .entityId(interviewId.toString())
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(resolveActorName(principal))
                    .actorRole(resolveActorRole(principal))
                    .tenantId(principal != null ? principal.tenantId() : "system")
                    .newValue(response.recommendation() != null ? response.recommendation().name() : null)
                    .detail("Interview feedback submitted with recommendation: " + response.recommendation())
                    .build());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Feedback submitted", response));
    }

    @PutMapping("/{interviewId}/feedback")
    @PreAuthorize("hasAuthority('interview.feedback')")
    public ApiResponse<FeedbackResponse> updateFeedback(
            @PathVariable UUID interviewId,
            @Valid @RequestBody SubmitFeedbackRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        FeedbackResponse response = interviewFeedbackService.updateFeedback(interviewId, request, principal);
        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("INTERVIEW_FEEDBACK_UPDATED")
                    .module("INTERVIEW")
                    .entityType("interview")
                    .entityId(interviewId.toString())
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(resolveActorName(principal))
                    .actorRole(resolveActorRole(principal))
                    .tenantId(principal != null ? principal.tenantId() : "system")
                    .newValue(response.recommendation() != null ? response.recommendation().name() : null)
                    .detail("Interview feedback updated with recommendation: " + response.recommendation())
                    .build());
        }
        return ApiResponse.ok("Feedback updated", response);
    }

    @GetMapping("/{interviewId}/feedback")
    @PreAuthorize("hasAnyAuthority('interview.feedback', 'interview.schedule')")
    public ApiResponse<FeedbackResponse> getFeedback(
            @PathVariable UUID interviewId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(interviewFeedbackService.getFeedback(interviewId, principal));
    }

    /**
     * Every panelist's feedback. The permissions below only get a caller this
     * far: the service decides from the interview's creator, the tenant-wide
     * roles and the job's assigned hiring manager.
     */
    @GetMapping("/{interviewId}/feedbacks")
    @PreAuthorize("hasAnyAuthority('interview.feedback', 'interview.schedule')")
    public ApiResponse<java.util.List<FeedbackResponse>> listFeedback(
            @PathVariable UUID interviewId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(interviewFeedbackService.listFeedback(interviewId, principal));
    }

    @GetMapping("/{interviewId}/panel-outcome")
    @PreAuthorize("hasAuthority('interview.schedule')")
    public ApiResponse<PanelOutcomeResponse> getPanelOutcome(
            @PathVariable UUID interviewId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(panelOutcomeService.get(interviewId, principal));
    }

    @PostMapping("/{interviewId}/panel-outcome/retry")
    @PreAuthorize("hasAuthority('interview.schedule')")
    public ApiResponse<PanelOutcomeResponse> retryPanelOutcome(
            @PathVariable UUID interviewId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok("Panel outcome queued", panelOutcomeService.retry(interviewId, principal));
    }

    private String resolveActorName(AuthenticatedUser principal) {
        if (principal == null) return "system";
        if (principal.username() != null && !principal.username().isBlank()) return principal.username();
        return principal.userId() != null ? "User #" + principal.userId() : "system";
    }

    private String resolveActorRole(AuthenticatedUser principal) {
        if (principal == null || principal.userType() == null || principal.userType().isBlank()) return "SYSTEM";
        return principal.userType();
    }
}
