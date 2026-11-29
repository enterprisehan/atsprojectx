package com.handigital.talenthiring.offerservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/**
 * The subset of application-service's {@code ApplicationResponse} Offer
 * Service needs: the candidate and job an offer is for, and the application's
 * current pipeline status (application-service owns it; read-only here).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ApplicationSummary(
        @JsonProperty("id") UUID applicationId,
        String tenantId,
        Integer candidateId,
        UUID jobId,
        String status
) {
}
