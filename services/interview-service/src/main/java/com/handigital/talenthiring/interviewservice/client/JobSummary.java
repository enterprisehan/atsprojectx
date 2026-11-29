package com.handigital.talenthiring.interviewservice.client;

/**
 * The minimal subset of job-service's {@code JobResponse} Interview Service
 * needs: who the requisition's assigned hiring manager is. tenantId is kept
 * only to double-check the tenant job-service already enforced for the
 * forwarded JWT.
 */
public record JobSummary(
        String tenantId,
        Integer hiringManagerUserId
) {
}
