package com.handigital.talenthiring.offerservice.client;

/**
 * Read-only lookup against candidate-service. Never touches
 * candidate-service's database directly — REST only.
 */
public interface CandidateServiceClient {

    /**
     * Calls {@code GET /api/v1/candidates/{candidateId}} with the current
     * caller's JWT. candidate-service scopes it to that JWT's tenant and
     * requires {@code candidate.view}.
     *
     * @param callerTenantId the authenticated caller's tenant; the response
     *                       must belong to it
     * @throws com.handigital.talenthiring.offerservice.exception.ExternalServiceException
     *         same mapping as {@link ApplicationServiceClient#getApplication}
     */
    CandidateSummary getCandidate(Integer candidateId, String callerTenantId);
}
