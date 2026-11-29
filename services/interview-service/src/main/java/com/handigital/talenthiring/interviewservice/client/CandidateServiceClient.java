package com.handigital.talenthiring.interviewservice.client;

import java.util.Optional;

public interface CandidateServiceClient {
    Optional<CandidateSummary> findCandidate(Integer candidateId, String authorization);
}
