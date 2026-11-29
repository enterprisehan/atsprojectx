package com.handigital.talenthiring.applicationservice.dto;

import java.util.UUID;

/** Response shape for the candidate-facing public-token endpoints. */
public record PublicActionResponse(UUID applicationId, String status, String message) {
}
