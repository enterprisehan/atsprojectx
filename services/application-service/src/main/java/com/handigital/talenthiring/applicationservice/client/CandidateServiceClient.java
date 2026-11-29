package com.handigital.talenthiring.applicationservice.client;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Read-only lookup against candidate-service. Never touches candidate-service's
 * database or repositories directly — REST only, per the no-cross-service-
 * database rule.
 */
public interface CandidateServiceClient {

    /**
     * @param authorization the caller's own {@code Authorization} header value
     *                      (forwarded as-is), so candidate-service enforces its
     *                      own tenant/permission checks on the same identity
     *                      that called application-service — never a service
     *                      account, never the caller's tenant re-derived from
     *                      anything but that same JWT.
     * @return empty if the candidate does not exist (candidate-service 404)
     */
    Optional<CandidateSummary> findCandidate(Integer candidateId, String authorization);

    /**
     * Candidates whose stored {@code recruiter} equals {@code recruiter} exactly,
     * in the caller's tenant ({@code GET /candidates/by-recruiter/{recruiter}}).
     * Used to scope a recruiter's work queues.
     */
    List<CandidateQueueRow> findByRecruiter(String recruiter, String authorization);

    /**
     * Display fields for a batch of candidates in the caller's tenant
     * ({@code GET /candidates/search?ids=...}). Ids not found are absent.
     */
    List<CandidateQueueRow> findByIds(Collection<Integer> candidateIds, String authorization);
}
