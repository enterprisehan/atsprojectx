package com.handigital.talenthiring.applicationservice.client;

import java.util.Optional;
import java.util.UUID;

/**
 * Read-only lookup against job-service. Never touches job-service's database
 * or repositories directly — REST only, per the no-cross-service-database rule.
 */
public interface JobServiceClient {

    /**
     * @param authorization the caller's own {@code Authorization} header value
     *                      (forwarded as-is) — see {@link CandidateServiceClient}.
     * @return empty if the job does not exist (job-service 404)
     */
    Optional<JobSummary> findJob(UUID jobId, String authorization);

    /**
     * The candidate-safe view of a job (no salary budget or other internals),
     * fetched with an Application Service token — never the candidate's own.
     * Call it only for the job of an application the authenticated candidate
     * has been verified to own: job-service trusts this service to have done so.
     *
     * @return empty if the job does not exist in {@code tenantId} (job-service 404)
     */
    Optional<JobSummary> findCandidateJobView(UUID jobId, String tenantId, UUID applicationId);
}
