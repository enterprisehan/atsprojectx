package com.handigital.talenthiring.offerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * What the candidate asked to change. Mandatory: an empty return cannot be told
 * apart from a misclick, as legacy put it.
 */
public record RateCardRevisionRequest(
        @NotBlank(message = "notes is required")
        @Size(max = 2000, message = "notes must be at most 2000 characters")
        String notes
) {
}
