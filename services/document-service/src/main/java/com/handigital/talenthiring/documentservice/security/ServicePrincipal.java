package com.handigital.talenthiring.documentservice.security;

import java.util.Set;
import java.util.UUID;

/**
 * A calling service authenticated by a service token on /internal/**. Every
 * field comes from the verified token: {@code tenantId} from its tenantId
 * claim and {@code applicationId} from its eventId claim (see
 * {@link ApplicationServiceTokenVerifier}). There are no permissions or user
 * fields, so a service principal can never reach a staff code path, and
 * {@code DocumentController} — which only accepts {@link AuthenticatedUser} —
 * treats it as unauthenticated.
 */
public record ServicePrincipal(String serviceName, Set<String> scopes, String tenantId, UUID applicationId) {

    public ServicePrincipal {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
