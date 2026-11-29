package com.handigital.talenthiring.offerservice.dto;

import jakarta.validation.constraints.NotBlank;

public record CandidateOfferRespondRequest(
        @NotBlank(message = "decision is required (ACCEPT or DECLINE)")
        String decision,
        String reason
) {
}
