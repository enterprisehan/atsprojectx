package com.handigital.talenthiring.interviewservice.client;

import java.util.Optional;
import java.util.UUID;

/**
 * Read-only lookup against job-service. REST only, per the
 * no-cross-service-database rule.
 */
public interface JobServiceClient {

    /**
     * Calls {@code GET /api/v1/jobs/{jobId}}, which is tenant scoped to the
     * forwarded JWT.
     *
     * @param authorization the caller's own {@code Authorization} header value
     *                      (forwarded as-is) — never a service account
     * @return empty if job-service reports no such job for this caller (404),
     *         or refuses the caller (401, 403)
     * @throws com.handigital.talenthiring.interviewservice.exception.ExternalServiceException
     *         if job-service is unreachable or fails. Callers must treat this as
     *         "not authorized", never as a reason to continue.
     */
    Optional<JobSummary> findJob(UUID jobId, String authorization);
}
