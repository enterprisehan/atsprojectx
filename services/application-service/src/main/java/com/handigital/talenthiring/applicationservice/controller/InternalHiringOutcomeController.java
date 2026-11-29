package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.HiringOutcomeRequest;
import com.handigital.talenthiring.applicationservice.dto.HiringOutcomeResponse;
import com.handigital.talenthiring.applicationservice.security.ServicePrincipal;
import com.handigital.talenthiring.applicationservice.service.HiringOutcomeService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Service-to-service boundary for Offer Service's rate-card milestones
 * (Batch 3; see SecurityConfig's internal filter chain). Separate from
 * offer-outcome so the offer contract stays as it is. Never part of the
 * /api/v1 surface the frontend uses.
 */
@RestController
@RequestMapping("/internal/v1/applications")
public class InternalHiringOutcomeController {

    private final HiringOutcomeService hiringOutcomeService;

    public InternalHiringOutcomeController(HiringOutcomeService hiringOutcomeService) {
        this.hiringOutcomeService = hiringOutcomeService;
    }

    @PostMapping("/{applicationId}/hiring-outcome")
    public HiringOutcomeResponse receiveHiringOutcome(
            @PathVariable UUID applicationId,
            @Valid @RequestBody HiringOutcomeRequest request,
            @AuthenticationPrincipal ServicePrincipal caller) {
        return hiringOutcomeService.receive(caller, applicationId, request);
    }
}
