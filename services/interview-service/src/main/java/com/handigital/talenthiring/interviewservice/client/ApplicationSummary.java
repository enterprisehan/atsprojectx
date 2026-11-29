package com.handigital.talenthiring.interviewservice.client;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/**
 * The minimal subset of application-service's {@code ApplicationResponse}
 * Interview Service needs: the candidate and job an interview is for.
 * tenantId is kept only to double-check the tenant application-service
 * already enforced for the forwarded JWT.
 */
public record ApplicationSummary(
        @JsonProperty("id") UUID applicationId,
        String tenantId,
        Integer candidateId,
        UUID jobId,
        @JsonProperty("status") String status
) {
    public ApplicationSummary(UUID applicationId, String tenantId, Integer candidateId, UUID jobId) {
        this(applicationId, tenantId, candidateId, jobId, null);
    }
}
