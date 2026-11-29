package com.handigital.talenthiring.interviewservice.client;

import java.util.Optional;
import java.util.UUID;

/**
 * Read-only lookup against application-service. Never touches
 * application-service's database directly — REST only, per the
 * no-cross-service-database rule.
 */
public interface ApplicationServiceClient {

    /**
     * Calls {@code GET /api/v1/applications/{applicationId}}, which is tenant
     * scoped to the forwarded JWT and requires {@code candidate.view}.
     *
     * @param authorization the caller's own {@code Authorization} header value
     *                      (forwarded as-is) — never a service account
     * @return empty if the application does not exist in the caller's tenant
     *         (application-service 404)
     * @throws com.handigital.talenthiring.interviewservice.exception.ApplicationAccessDeniedException
     *         if application-service refuses the caller (403)
     * @throws com.handigital.talenthiring.interviewservice.exception.ExternalServiceException
     *         if application-service is unreachable or fails
     */
    Optional<ApplicationSummary> findApplication(UUID applicationId, String authorization);

    /**
     * Calls {@code PATCH /api/v1/applications/{applicationId}/status} to advance the workflow.
     *
     * @param applicationId the application ID
     * @param action the transition action (e.g. l1.schedule, l2.schedule)
     * @param reason optional reason
     * @param authorization the caller's own Authorization header value
     */
    void updateApplicationStatus(UUID applicationId, String action, String reason, String authorization);
}
