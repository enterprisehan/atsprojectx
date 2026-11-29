package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.exception.ExternalServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
public class CandidateServiceClientImpl implements CandidateServiceClient {

    private final RestClient restClient;

    public CandidateServiceClientImpl(RestClient candidateServiceRestClient) {
        this.restClient = candidateServiceRestClient;
    }

    private record CandidateEnvelope(CandidateSummary data) {
    }

    @Override
    public Optional<CandidateSummary> findCandidate(Integer candidateId, String authorization) {
        try {
            CandidateEnvelope envelope = restClient
                    .get()
                    .uri("/api/v1/candidates/{candidateId}", candidateId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(CandidateEnvelope.class);
            return Optional.ofNullable(envelope).map(CandidateEnvelope::data);
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return Optional.empty();
            }
            throw new ExternalServiceException(
                    "candidate-service returned HTTP " + exception.getStatusCode().value()
                            + " while validating candidateId " + candidateId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "candidate-service is unavailable while validating candidateId " + candidateId, exception);
        }
    }

    // candidate-service wraps these responses in { status, message, data }.
    private record ListEnvelope(List<CandidateQueueRow> data) {
    }

    private record PageData(List<CandidateQueueRow> items) {
    }

    private record PageEnvelope(PageData data) {
    }

    @Override
    public List<CandidateQueueRow> findByRecruiter(String recruiter, String authorization) {
        try {
            ListEnvelope envelope = restClient
                    .get()
                    .uri("/api/v1/candidates/by-recruiter/{recruiter}", recruiter)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(ListEnvelope.class);
            return envelope == null || envelope.data() == null ? List.of() : envelope.data();
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "candidate-service is unavailable while resolving a recruiter's candidates", exception);
        }
    }

    @Override
    public List<CandidateQueueRow> findByIds(Collection<Integer> candidateIds, String authorization) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return List.of();
        }
        String ids = candidateIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        try {
            PageEnvelope envelope = restClient
                    .get()
                    .uri(uri -> uri.path("/api/v1/candidates/search")
                            .queryParam("ids", ids)
                            .queryParam("page", 1)
                            .queryParam("size", candidateIds.size())
                            .build())
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(PageEnvelope.class);
            return envelope == null || envelope.data() == null || envelope.data().items() == null
                    ? List.of()
                    : envelope.data().items();
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "candidate-service is unavailable while loading queue candidates", exception);
        }
    }
}
