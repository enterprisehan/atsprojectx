package com.handigital.talenthiring.interviewservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record CandidateSummary(
        Integer id,
        String name,
        String email
) {
}
