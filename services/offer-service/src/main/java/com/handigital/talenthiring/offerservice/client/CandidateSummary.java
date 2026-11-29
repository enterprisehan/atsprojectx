package com.handigital.talenthiring.offerservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The subset of candidate-service's {@code CandidateResponse} Offer Service
 * snapshots onto an offer. email (Step 10B) comes from the same response
 * offer creation already fetches; it is used only as the recipient of the
 * candidate's review-link notification and is never stored on the offer.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CandidateSummary(
        @JsonProperty("id") Integer candidateId,
        String tenantId,
        String name,
        String email
) {

    /** A candidate without an email address — such an offer gets no review-link notification. */
    public CandidateSummary(Integer candidateId, String tenantId, String name) {
        this(candidateId, tenantId, name, null);
    }
}
