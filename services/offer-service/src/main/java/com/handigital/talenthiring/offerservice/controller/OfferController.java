package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.client.audit.AuditClient;
import com.handigital.talenthiring.offerservice.client.audit.AuditEventPayload;

import com.handigital.talenthiring.offerservice.dto.ApiResponse;
import com.handigital.talenthiring.offerservice.dto.CreateOfferRequest;
import com.handigital.talenthiring.offerservice.dto.EmploymentTypeOption;
import com.handigital.talenthiring.offerservice.dto.OfferListResponse;
import com.handigital.talenthiring.offerservice.dto.OfferPublicLinkResponse;
import com.handigital.talenthiring.offerservice.dto.OfferResponse;
import com.handigital.talenthiring.offerservice.exception.ApplicationNotEligibleForOfferException;
import com.handigital.talenthiring.offerservice.exception.DuplicateOfferException;
import com.handigital.talenthiring.offerservice.exception.EmploymentTypeMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferDecisionException;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferRequestException;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferTransitionException;
import com.handigital.talenthiring.offerservice.exception.OfferAlreadyRespondedException;
import com.handigital.talenthiring.offerservice.exception.OfferExpiredException;
import com.handigital.talenthiring.offerservice.exception.OfferNotPendingException;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import com.handigital.talenthiring.offerservice.service.OfferService;
import com.handigital.talenthiring.offerservice.service.RateCardService;
import com.handigital.talenthiring.offerservice.service.PublicOfferService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Authenticated internal offer API. Tenant and creator always come from the
 * JWT; there is no endpoint that sets a status directly.
 */
@RestController
@RequestMapping("/api/v1/offers")
public class OfferController {

    private final OfferService offerService;
    private final PublicOfferService publicOfferService;
    private final RateCardService rateCardService;
    private final AuditClient auditClient;

    public OfferController(OfferService offerService, PublicOfferService publicOfferService,
                           RateCardService rateCardService) {
        this(offerService, publicOfferService, rateCardService, null);
    }

    public OfferController(OfferService offerService, PublicOfferService publicOfferService,
                           AuditClient auditClient) {
        this(offerService, publicOfferService, null, auditClient);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OfferController(OfferService offerService,
                           PublicOfferService publicOfferService,
                           RateCardService rateCardService,
                           @org.springframework.beans.factory.annotation.Autowired(required = false) AuditClient auditClient) {
        this.offerService = offerService;
        this.publicOfferService = publicOfferService;
        this.rateCardService = rateCardService;
        this.auditClient = auditClient;
    }

    /**
     * candidate.view is required too: the application and candidate are
     * resolved through application- and candidate-service with the caller's
     * own JWT, which needs it there.
     */
    @PostMapping
    @PreAuthorize("hasAuthority('offer.manage') and hasAuthority('candidate.view')")
    public ResponseEntity<ApiResponse<OfferResponse>> create(
            @Valid @RequestBody CreateOfferRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        try {
            OfferResponse response = offerService.create(request, principal);
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("OFFER_CREATED")
                        .module("OFFER")
                        .entityType("offer")
                        .entityId(response.id() != null ? response.id().toString() : null)
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .newValue(response.status() != null ? response.status().name() : null)
                        .sourceService("offer-service")
                        .detail("Offer created with salary: " + response.salary() + " " + response.currency())
                        .build());
            }
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(ApiResponse.ok("Offer created", response));
        } catch (ApplicationNotEligibleForOfferException | DuplicateOfferException | EmploymentTypeMismatchException | InvalidOfferRequestException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("OFFER_CREATION_FAILED")
                        .outcome("FAILED")
                        .module("OFFER")
                        .entityType("offer")
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .reason(ex.getMessage())
                        .detail("Offer creation failed: " + ex.getMessage())
                        .sourceService("offer-service")
                        .build());
            }
            throw ex;
        }
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('offer.view', 'offer.manage')")
    public ApiResponse<OfferListResponse> list(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(required = false) UUID applicationId,
            @RequestParam(required = false) Integer candidateId,
            @RequestParam(required = false) UUID jobId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer creatorUserId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(
                offerService.list(principal, applicationId, candidateId, jobId, status, creatorUserId, page, size));
    }

    /**
     * The employment-type vocabulary: Java value, HRMS master-data label (null
     * for TEMPORARY), rate-card category, intended commercial track and current
     * offer availability. A literal path, so it takes precedence over /{offerId}.
     */
    @GetMapping("/employment-types")
    @PreAuthorize("hasAnyAuthority('offer.view', 'offer.manage', 'ratecard.view', 'ratecard.manage')")
    public ApiResponse<List<EmploymentTypeOption>> employmentTypes() {
        return ApiResponse.ok(rateCardService.employmentTypes(offerService.freelancerRequiresRateCard()));
    }

    @GetMapping("/{offerId}")
    @PreAuthorize("hasAnyAuthority('offer.view', 'offer.manage')")
    public ApiResponse<OfferResponse> get(
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(offerService.get(offerId, principal));
    }

    /**
     * Issues the candidate's review link for a PENDING offer. Each call
     * replaces the previous link. No request body.
     */
    @PostMapping("/{offerId}/public-link")
    @PreAuthorize("hasAuthority('offer.manage')")
    public ApiResponse<OfferPublicLinkResponse> issuePublicLink(
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        try {
            OfferPublicLinkResponse response = publicOfferService.issueLink(offerId, principal);
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("OFFER_LINK_ISSUED")
                        .module("OFFER")
                        .entityType("offer")
                        .entityId(offerId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .sourceService("offer-service")
                        .detail("Offer public link issued")
                        .build());
            }
            return ApiResponse.ok("Offer review link issued", response);
        } catch (OfferNotPendingException | OfferExpiredException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("OFFER_STATUS_CHANGE_FAILED")
                        .outcome("FAILED")
                        .module("OFFER")
                        .entityType("offer")
                        .entityId(offerId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .reason(ex.getMessage())
                        .detail("Offer review link issue failed: " + ex.getMessage())
                        .sourceService("offer-service")
                        .build());
            }
            throw ex;
        }
    }

    /** Soft transition PENDING -> WITHDRAWN. No request body. */
    @PatchMapping("/{offerId}/withdraw")
    @PreAuthorize("hasAuthority('offer.manage')")
    public ApiResponse<OfferResponse> withdraw(
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        try {
            OfferResponse response = offerService.withdraw(offerId, principal);
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("OFFER_WITHDRAWN")
                        .module("OFFER")
                        .entityType("offer")
                        .entityId(offerId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .newValue("WITHDRAWN")
                        .sourceService("offer-service")
                        .detail("Offer withdrawn")
                        .build());
            }
            return ApiResponse.ok("Offer withdrawn", response);
        } catch (InvalidOfferTransitionException | OfferNotPendingException | OfferExpiredException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("OFFER_WITHDRAW_FAILED")
                        .outcome("FAILED")
                        .module("OFFER")
                        .entityType("offer")
                        .entityId(offerId.toString())
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .newValue("WITHDRAWN")
                        .reason(ex.getMessage())
                        .detail("Offer withdraw failed: " + ex.getMessage())
                        .sourceService("offer-service")
                        .build());
            }
            throw ex;
        }
    }

    /**
     * Candidate Portal: returns the offer for a specific application.
     * CANDIDATE-only — identity is the JWT's candidateId claim.
     */
    @GetMapping("/my-offers/by-application/{applicationId}")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<OfferResponse> getMyOfferForApplication(
            @PathVariable UUID applicationId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(offerService.getMyOfferForApplication(applicationId, principal));
    }

    /**
     * Candidate Portal: returns all offers for a specific application in descending order.
     * CANDIDATE-only.
     */
    @GetMapping("/my-offers/by-application/{applicationId}/all")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<List<OfferResponse>> getMyOffersListForApplication(
            @PathVariable UUID applicationId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(offerService.getMyOffersForApplication(applicationId, principal));
    }

    /**
     * Candidate Portal: candidate responds (ACCEPT or DECLINE) to their offer.
     * CANDIDATE-only.
     */
    @PostMapping("/my-offers/by-application/{applicationId}/respond")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<OfferResponse> respondToMyOffer(
            @PathVariable UUID applicationId,
            @Valid @RequestBody com.handigital.talenthiring.offerservice.dto.CandidateOfferRespondRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        try {
            OfferResponse result = offerService.respondToMyOffer(applicationId, request, principal);
            if (auditClient != null) {
                boolean isAccept = request != null && "ACCEPT".equalsIgnoreCase(request.decision());
                auditClient.emit(AuditEventPayload.builder()
                        .action(isAccept ? "OFFER_ACCEPTED" : "OFFER_DECLINED")
                        .module("OFFER")
                        .entityType("offer")
                        .entityId(result.id() != null ? result.id().toString() : null)
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .newValue(result.status() != null ? result.status().name() : null)
                        .sourceService("offer-service")
                        .detail(isAccept ? "Offer accepted by candidate" : "Offer declined by candidate: " + (request != null ? request.reason() : ""))
                        .build());
            }
            return ApiResponse.ok("ACCEPT".equalsIgnoreCase(request.decision()) ? "Offer accepted" : "Offer declined", result);
        } catch (OfferExpiredException | InvalidOfferDecisionException | InvalidOfferTransitionException | OfferAlreadyRespondedException ex) {
            if (auditClient != null) {
                String action = (request != null && "ACCEPT".equalsIgnoreCase(request.decision()))
                        ? "OFFER_ACCEPT_FAILED"
                        : (request != null && "DECLINE".equalsIgnoreCase(request.decision()))
                        ? "OFFER_REJECT_FAILED"
                        : "OFFER_STATUS_CHANGE_FAILED";
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action(action)
                        .outcome("FAILED")
                        .module("OFFER")
                        .entityType("offer")
                        .actorId(principal != null ? principal.userId() : null)
                        .actorName(resolveActorName(principal))
                        .actorRole(resolveActorRole(principal))
                        .tenantId(principal != null ? principal.tenantId() : "system")
                        .reason(ex.getMessage())
                        .detail("Offer response failed: " + ex.getMessage())
                        .sourceService("offer-service")
                        .build());
            }
            throw ex;
        }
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