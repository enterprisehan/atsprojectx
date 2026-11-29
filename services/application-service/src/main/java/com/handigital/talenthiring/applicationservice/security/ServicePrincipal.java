package com.handigital.talenthiring.applicationservice.security;

import java.util.Set;
import java.util.UUID;

/**
 * A calling service, authenticated by a service token on /internal/**.
 *
 * Deliberately not an {@link AuthenticatedUser}: it is no human, has no
 * integer user ID and no staff permissions, so it can never reach a staff
 * code path. Every field comes from the verified, signed token — tenantId,
 * applicationId and eventId bind the token to one tenant, one application
 * and one event.
 */
public record ServicePrincipal(
        String serviceName,
        Set<String> scopes,
        String tenantId,
        UUID applicationId,
        UUID eventId
) {

    public ServicePrincipal {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
