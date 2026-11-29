package com.handigital.talenthiring.offerservice.client;

import java.util.UUID;

/**
 * Read-only lookup against application-service. Never touches
 * application-service's database directly — REST only, per the
 * no-cross-service-database rule.
 */
public interface ApplicationServiceClient {

    /**
     * Calls {@code GET /api/v1/applications/{applicationId}} with the current
     * caller's JWT. application-service scopes it to that JWT's tenant and
     * requires {@code candidate.view}.
     *
     * @param callerTenantId the authenticated caller's tenant; the response
     *                       must belong to it
     * @throws com.handigital.talenthiring.offerservice.exception.ExternalResourceNotFoundException      404
     * @throws com.handigital.talenthiring.offerservice.exception.ExternalServiceAuthenticationException 401
     * @throws com.handigital.talenthiring.offerservice.exception.ExternalServiceAccessDeniedException   403
     * @throws com.handigital.talenthiring.offerservice.exception.ExternalTenantMismatchException        other tenant
     * @throws com.handigital.talenthiring.offerservice.exception.ExternalServiceUnavailableException    5xx, unreachable, timeout
     * @throws com.handigital.talenthiring.offerservice.exception.InvalidExternalResponseException       unreadable or incomplete body
     */
    ApplicationSummary getApplication(UUID applicationId, String callerTenantId);
}
