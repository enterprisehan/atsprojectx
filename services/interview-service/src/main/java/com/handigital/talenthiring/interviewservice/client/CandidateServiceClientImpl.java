package com.handigital.talenthiring.interviewservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Optional;

@Component
public class CandidateServiceClientImpl implements CandidateServiceClient {

    private static final Logger log = LoggerFactory.getLogger(CandidateServiceClientImpl.class);

    private final RestClient restClient;

    public CandidateServiceClientImpl(RestClient candidateServiceRestClient) {
        this.restClient = candidateServiceRestClient;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CandidateEnvelope(CandidateSummary data) {
    }

    @Override
    public Optional<CandidateSummary> findCandidate(Integer candidateId, String authorization) {
        if (candidateId == null) {
            return Optional.empty();
        }
        try {
            CandidateEnvelope envelope = restClient
                    .get()
                    .uri("/api/v1/candidates/{candidateId}", candidateId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(CandidateEnvelope.class);
            return Optional.ofNullable(envelope).map(CandidateEnvelope::data);
        } catch (Exception ex) {
            log.warn("Could not retrieve candidate details for candidateId {}: {}", candidateId, ex.getMessage());
            return Optional.empty();
        }
    }
}
