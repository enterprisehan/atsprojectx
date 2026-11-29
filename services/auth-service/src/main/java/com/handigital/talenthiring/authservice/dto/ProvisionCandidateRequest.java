package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ProvisionCandidateRequest(
        // Bound to the account as its candidate identity (users.candidate_id).
        @NotNull @Positive Integer candidateId,
        @NotBlank @Email String email,
        @NotBlank String name,
        @NotBlank String tenantId
) {
}
