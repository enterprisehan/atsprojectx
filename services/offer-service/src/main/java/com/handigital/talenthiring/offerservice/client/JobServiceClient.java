package com.handigital.talenthiring.offerservice.client;

import java.util.UUID;

/**
 * Read-only lookup against job-service. Never touches job-service's database
 * directly — REST only.
 */
public interface JobServiceClient {

    /**
     * Calls {@code GET /api/v1/jobs/{jobId}} with the current caller's JWT.
     * job-service scopes it to that JWT's tenant.
     *
     * @param callerTenantId the authenticated caller's tenant; the response
     *                       must belong to it
     * @throws com.handigital.talenthiring.offerservice.exception.ExternalServiceException
     *         same mapping as {@link ApplicationServiceClient#getApplication}
     */
    JobSummary getJob(UUID jobId, String callerTenantId);
}
