package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.dto.ApiResponse;
import com.handigital.talenthiring.offerservice.dto.CreateRateCardRequest;
import com.handigital.talenthiring.offerservice.dto.RateCardListResponse;
import com.handigital.talenthiring.offerservice.dto.RateCardResponse;
import com.handigital.talenthiring.offerservice.dto.RateCardRevisionRequest;
import com.handigital.talenthiring.offerservice.dto.RateCardRulesResponse;
import com.handigital.talenthiring.offerservice.dto.RateCardWithdrawRequest;
import com.handigital.talenthiring.offerservice.dto.UpdateRateCardRequest;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import com.handigital.talenthiring.offerservice.service.RateCardService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

import java.util.List;
import java.util.UUID;

/**
 * Staff rate-card API (migration plan Batch 2). Tenant and actor always come
 * from the JWT; there is no endpoint that sets a status directly. Candidate
 * tokens hold none of these authorities, so every route answers them 403.
 */
@RestController
@RequestMapping("/api/v1/rate-cards")
public class RateCardController {

    private final RateCardService rateCardService;

    public RateCardController(RateCardService rateCardService) {
        this.rateCardService = rateCardService;
    }

    /** Everything the form needs to shape itself; offer.manage may read it too. */
    @GetMapping("/card-rules")
    @PreAuthorize("hasAnyAuthority('ratecard.view', 'ratecard.manage', 'offer.manage')")
    public ApiResponse<RateCardRulesResponse> cardRules() {
        return ApiResponse.ok(rateCardService.rules());
    }

    @GetMapping("/billing-types")
    @PreAuthorize("hasAnyAuthority('ratecard.view', 'ratecard.manage', 'offer.manage')")
    public ApiResponse<List<String>> billingTypes(@RequestParam(required = false) String employmentType) {
        return ApiResponse.ok(rateCardService.billingTypes(employmentType));
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('ratecard.view', 'ratecard.manage')")
    public ApiResponse<RateCardListResponse> list(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(required = false) Integer candidateId,
            @RequestParam(required = false) UUID offerId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(rateCardService.list(principal, candidateId, offerId, status, page, size));
    }

    @GetMapping("/{rateCardId}")
    @PreAuthorize("hasAnyAuthority('ratecard.view', 'ratecard.manage')")
    public ApiResponse<RateCardResponse> get(
            @PathVariable UUID rateCardId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(rateCardService.get(rateCardId, principal));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ratecard.manage')")
    public ResponseEntity<ApiResponse<RateCardResponse>> create(
            @Valid @RequestBody CreateRateCardRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Rate card created", rateCardService.create(request, principal)));
    }

    /** Full replacement of the terms; DRAFT or REVISION_REQUESTED only. */
    @PutMapping("/{rateCardId}")
    @PreAuthorize("hasAuthority('ratecard.manage')")
    public ApiResponse<RateCardResponse> update(
            @PathVariable UUID rateCardId,
            @Valid @RequestBody UpdateRateCardRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok("Rate card updated", rateCardService.update(rateCardId, request, principal));
    }

    /** DRAFT or REVISION_REQUESTED -> SENT. State only in this batch: no email is sent yet. */
    @PostMapping("/{rateCardId}/send")
    @PreAuthorize("hasAuthority('ratecard.manage')")
    public ApiResponse<RateCardResponse> send(
            @PathVariable UUID rateCardId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok("Rate card sent", rateCardService.send(rateCardId, principal));
    }

    @PostMapping("/{rateCardId}/withdraw")
    @PreAuthorize("hasAuthority('ratecard.manage')")
    public ApiResponse<RateCardResponse> withdraw(
            @PathVariable UUID rateCardId,
            @Valid @RequestBody RateCardWithdrawRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok("Rate card withdrawn", rateCardService.withdraw(rateCardId, request.reason(), principal));
    }

    @PostMapping("/{rateCardId}/accept-on-behalf")
    @PreAuthorize("hasAuthority('ratecard.manage')")
    public ApiResponse<RateCardResponse> acceptOnBehalf(
            @PathVariable UUID rateCardId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok("Acceptance recorded", rateCardService.acceptOnBehalf(rateCardId, principal));
    }

    @PostMapping("/{rateCardId}/request-revision-on-behalf")
    @PreAuthorize("hasAuthority('ratecard.manage')")
    public ApiResponse<RateCardResponse> requestRevisionOnBehalf(
            @PathVariable UUID rateCardId,
            @Valid @RequestBody RateCardRevisionRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok("Revision request recorded",
                rateCardService.requestRevisionOnBehalf(rateCardId, request.notes(), principal));
    }

    /**
     * Candidate Portal: returns all rate cards for a specific application.
     * CANDIDATE-only — identity is the JWT's candidateId claim.
     */
    @GetMapping("/my-rate-cards/by-application/{applicationId}")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<java.util.List<RateCardResponse>> getMyRateCardsForApplication(
            @PathVariable UUID applicationId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(rateCardService.getMyRateCardsForApplication(applicationId, principal));
    }

    /**
     * Candidate Portal: candidate responds (ACCEPT or REQUEST_REVISION) to their rate card.
     * CANDIDATE-only.
     */
    @PostMapping("/my-rate-cards/by-application/{applicationId}/respond")
    @PreAuthorize("hasAuthority('candidate_portal.view')")
    public ApiResponse<RateCardResponse> respondToMyRateCard(
            @PathVariable UUID applicationId,
            @Valid @RequestBody com.handigital.talenthiring.offerservice.dto.CandidateOfferRespondRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ApiResponse.ok(rateCardService.respondToMyRateCard(applicationId, request, principal));
    }
}
