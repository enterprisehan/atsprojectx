package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.security.CurrentRequestTokenResolver;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class CandidateServiceClientImpl implements CandidateServiceClient {

    private static final String SERVICE = "candidate-service";
    private static final String RESOURCE = "Candidate";

    private final ExternalServiceCalls calls;

    public CandidateServiceClientImpl(@Qualifier("candidateServiceRestClient") RestClient restClient,
                                      CurrentRequestTokenResolver tokenResolver) {
        this.calls = new ExternalServiceCalls(SERVICE, restClient, tokenResolver);
    }

    // candidate-service wraps responses in { status, message, data }.
    private record CandidateEnvelope(CandidateSummary data) {
    }

    @Override
    public CandidateSummary getCandidate(Integer candidateId, String callerTenantId) {
        ExternalServiceCalls.requireCallerTenant(callerTenantId);

        CandidateSummary candidate = calls.get(RESOURCE, candidateId,
                "/api/v1/candidates/{candidateId}", CandidateEnvelope.class, CandidateEnvelope::data);

        calls.requirePresent(RESOURCE, candidateId, candidate.candidateId(), candidate.tenantId(), candidate.name());
        calls.requireSameId(RESOURCE, candidateId, candidate.candidateId());
        calls.requireTenant(RESOURCE, candidateId, candidate.tenantId(), callerTenantId);
        return candidate;
    }
}
