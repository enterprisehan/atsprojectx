package com.handigital.talenthiring.jobservice.client;

import java.util.UUID;

/**
 * One job's pipeline counts as returned by application-service's
 * {@code GET /api/v1/applications/job-summary}.
 */
public record JobPipelineSummary(
        UUID jobId,
        long total,
        long inPipeline,
        long progressed,
        long rejected,
        long hired
) {
    public static JobPipelineSummary empty(UUID jobId) {
        return new JobPipelineSummary(jobId, 0, 0, 0, 0, 0);
    }
}
