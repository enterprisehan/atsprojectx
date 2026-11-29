package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.security.ServicePrincipal;
import com.handigital.talenthiring.authservice.service.CandidateAccountProvisioningService;
import com.handigital.talenthiring.authservice.service.CandidateAccountProvisioningService.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class InternalCandidateAccountController {

    private static final Logger log = LoggerFactory.getLogger(InternalCandidateAccountController.class);

    public static final String PROVISION_PATH = "/internal/v1/candidate-accounts/provision";

    public record ProvisionRequest(
            @NotNull UUID eventId,
            @NotNull @Positive Integer candidateId,
            @NotBlank @Email @Size(max = 100) String email,
            @NotBlank @Size(max = 100) String name
    ) {

        @Override
        public String toString() {
            return "ProvisionRequest[eventId=" + eventId + ", candidateId=" + candidateId + ", email and name redacted]";
        }
    }

    private final CandidateAccountProvisioningService provisioningService;

    public InternalCandidateAccountController(CandidateAccountProvisioningService provisioningService) {
        this.provisioningService = provisioningService;
    }

    @PostMapping(path = PROVISION_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Result> provision(org.springframework.security.core.Authentication authentication,
                                            @AuthenticationPrincipal Object rawCaller,
                                            @Valid @RequestBody ProvisionRequest request) {
        Object principalObj = rawCaller != null ? rawCaller : (authentication != null ? authentication.getPrincipal() : null);
        if (principalObj == null && SecurityContextHolder.getContext().getAuthentication() != null) {
            principalObj = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        }

        ServicePrincipal principal = null;
        if (principalObj instanceof ServicePrincipal sp) {
            principal = sp;
        } else if (principalObj != null && principalObj.getClass().getName().endsWith("ServicePrincipal")) {
            try {
                String sName = (String) principalObj.getClass().getMethod("serviceName").invoke(principalObj);
                String tId = (String) principalObj.getClass().getMethod("tenantId").invoke(principalObj);
                @SuppressWarnings("unchecked")
                java.util.Set<String> sc = (java.util.Set<String>) principalObj.getClass().getMethod("scopes").invoke(principalObj);
                principal = new ServicePrincipal(sName, sc, tId);
            } catch (Exception e) {
                log.error("Failed to extract ServicePrincipal", e);
            }
        }
        if (principal == null) {
            throw new InsufficientAuthenticationException("Not authenticated.");
        }
        return ResponseEntity.ok(provisioningService.provision(principal.serviceName(), principal.tenantId(),
                request.eventId(), request.candidateId(), request.email(), request.name()));
    }
}
