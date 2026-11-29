package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.InterviewPanelOutcomeRequest;
import com.handigital.talenthiring.applicationservice.dto.InterviewPanelOutcomeResponse;
import com.handigital.talenthiring.applicationservice.security.ServicePrincipal;
import com.handigital.talenthiring.applicationservice.service.InterviewPanelOutcomeService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Service-to-service boundary for Interview Service (P1 Part B; see
 * SecurityConfig's internal filter chain). Never part of the /api/v1 surface
 * the frontend uses.
 */
@RestController
@RequestMapping("/internal/v1/applications")
public class InternalInterviewPanelOutcomeController {

    private final InterviewPanelOutcomeService interviewPanelOutcomeService;

    public InternalInterviewPanelOutcomeController(InterviewPanelOutcomeService interviewPanelOutcomeService) {
        this.interviewPanelOutcomeService = interviewPanelOutcomeService;
    }

    @PostMapping("/{applicationId}/interview-panel-outcome")
    public InterviewPanelOutcomeResponse receiveInterviewPanelOutcome(
            @PathVariable UUID applicationId,
            @Valid @RequestBody InterviewPanelOutcomeRequest request,
            @AuthenticationPrincipal ServicePrincipal caller) {
        return interviewPanelOutcomeService.receive(caller, applicationId, request);
    }
}
