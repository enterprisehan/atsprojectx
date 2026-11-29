package com.handigital.talenthiring.offerservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/**
 * The subset of job-service's {@code JobResponse} Offer Service snapshots onto
 * an offer. employmentType and status stay strings (job-service's enum names,
 * e.g. FULL_TIME, OPEN) so a value job-service adds later cannot break
 * deserialisation here; mapping onto offer-service's own EmploymentType is the
 * caller's job.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JobSummary(
        @JsonProperty("id") UUID jobId,
        String tenantId,
        String title,
        String employmentType,
        String status
) {
}
