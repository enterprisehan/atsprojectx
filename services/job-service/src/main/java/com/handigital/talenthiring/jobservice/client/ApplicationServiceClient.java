package com.handigital.talenthiring.jobservice.client;

import java.util.List;

/**
 * Job-service's HTTP client to application-service, which owns pipeline
 * status. Forwards the caller's own {@code Authorization} value, so
 * application-service applies its own tenant and permission checks to the same
 * identity — never a service account. Job-service never reads
 * application-service's database.
 */
public interface ApplicationServiceClient {

    /**
     * Per-job pipeline counts for the caller's tenant. Jobs without
     * applications are absent. Throws
     * {@link com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException}
     * when the counts cannot be obtained.
     */
    List<JobPipelineSummary> jobPipelineSummaries(String authorization);
}
