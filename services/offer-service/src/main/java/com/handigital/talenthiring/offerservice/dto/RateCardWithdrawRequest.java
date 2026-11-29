package com.handigital.talenthiring.offerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why the card is withdrawn. Mandatory, as in legacy. */
public record RateCardWithdrawRequest(
        @NotBlank(message = "reason is required")
        @Size(max = 2000, message = "reason must be at most 2000 characters")
        String reason
) {
}
