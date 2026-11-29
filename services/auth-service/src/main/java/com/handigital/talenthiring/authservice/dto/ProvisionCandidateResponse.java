package com.handigital.talenthiring.authservice.dto;

public record ProvisionCandidateResponse(
        String status,
        Integer userId,
        String username,
        boolean tokenGenerated
) {
}
