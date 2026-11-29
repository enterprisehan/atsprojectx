package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.config.SecurityConfig;
import com.handigital.talenthiring.offerservice.dto.ApiResponse;
import com.handigital.talenthiring.offerservice.dto.PublicRateCardRespondRequest;
import com.handigital.talenthiring.offerservice.dto.PublicRateCardReviewResponse;
import com.handigital.talenthiring.offerservice.service.PublicRateCardService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Candidate-facing rate card review and response endpoints.
 * Authorized solely by the signed rate-card review token (no staff JWT).
 */
@RestController
public class PublicRateCardController {

    private final PublicRateCardService publicRateCardService;

    public PublicRateCardController(PublicRateCardService publicRateCardService) {
        this.publicRateCardService = publicRateCardService;
    }

    @GetMapping(SecurityConfig.PUBLIC_RATE_CARD_REVIEW_PATH)
    public ApiResponse<PublicRateCardReviewResponse> review(@RequestParam(required = false) String token) {
        return ApiResponse.ok(publicRateCardService.review(token));
    }

    @PostMapping(SecurityConfig.PUBLIC_RATE_CARD_RESPOND_PATH)
    public ApiResponse<PublicRateCardReviewResponse> respond(@RequestBody PublicRateCardRespondRequest request,
                                                             HttpServletRequest httpRequest) {
        PublicRateCardReviewResponse result = publicRateCardService.respond(request, httpRequest);
        String message = result.acceptedAt() != null ? "Rate card accepted" : "Revision request recorded";
        return ApiResponse.ok(message, result);
    }
}

