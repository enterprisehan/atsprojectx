package com.handigital.talenthiring.applicationservice.dto;

import java.util.UUID;

/**
 * Pipeline counts for one job, as classified by
 * {@link com.handigital.talenthiring.applicationservice.service.PipelineOutcome}.
 * {@code inPipeline + progressed + rejected == total}; {@code hired} is the
 * part of {@code progressed} that holds a seat.
 */
public record JobPipelineSummaryResponse(
        UUID jobId,
        long total,
        long inPipeline,
        long progressed,
        long rejected,
        long hired
) {
}
