package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.OfferOutcomeRequest;
import com.handigital.talenthiring.applicationservice.dto.OfferOutcomeResponse;
import com.handigital.talenthiring.applicationservice.security.ServicePrincipal;
import com.handigital.talenthiring.applicationservice.service.OfferOutcomeService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Service-to-service boundary for Offer Service (see SecurityConfig's
 * internal filter chain). Never part of the /api/v1 surface the frontend uses.
 */
@RestController
@RequestMapping("/internal/v1/applications")
public class InternalOfferOutcomeController {

    private final OfferOutcomeService offerOutcomeService;

    public InternalOfferOutcomeController(OfferOutcomeService offerOutcomeService) {
        this.offerOutcomeService = offerOutcomeService;
    }

    @PostMapping("/{applicationId}/offer-outcome")
    public OfferOutcomeResponse receiveOfferOutcome(
            @PathVariable UUID applicationId,
            @Valid @RequestBody OfferOutcomeRequest request,
            @AuthenticationPrincipal ServicePrincipal caller) {
        return offerOutcomeService.receive(caller, applicationId, request);
    }
}
