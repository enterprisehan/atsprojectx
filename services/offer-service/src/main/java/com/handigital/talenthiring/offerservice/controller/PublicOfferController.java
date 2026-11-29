package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.config.SecurityConfig;
import com.handigital.talenthiring.offerservice.dto.ApiResponse;
import com.handigital.talenthiring.offerservice.dto.PublicOfferRespondRequest;
import com.handigital.talenthiring.offerservice.dto.PublicOfferReviewResponse;
import com.handigital.talenthiring.offerservice.service.PublicOfferService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Candidate-facing endpoints. No staff JWT — the signed offer token is the
 * only credential (SecurityConfig permits exactly these two method+path
 * pairs). Errors are 400/409/410, never 401, so the frontend never mistakes
 * a bad link for an expired staff session.
 */
@RestController
public class PublicOfferController {

    private final PublicOfferService publicOfferService;

    public PublicOfferController(PublicOfferService publicOfferService) {
        this.publicOfferService = publicOfferService;
    }

    @GetMapping(SecurityConfig.PUBLIC_OFFER_REVIEW_PATH)
    public ApiResponse<PublicOfferReviewResponse> review(@RequestParam(required = false) String token) {
        return ApiResponse.ok(publicOfferService.review(token));
    }

    @PostMapping(SecurityConfig.PUBLIC_OFFER_RESPOND_PATH)
    public ApiResponse<PublicOfferReviewResponse> respond(@RequestBody PublicOfferRespondRequest request) {
        PublicOfferReviewResponse result = publicOfferService.respond(request);
        return ApiResponse.ok(result.acceptedAt() != null ? "Offer accepted" : "Offer declined", result);
    }
}
