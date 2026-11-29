package com.handigital.talenthiring.authservice.security;

import java.util.Set;

/**
 * A calling service, authenticated by a service token on /internal/**. Every
 * field comes from the verified token; there is no user, role or permission,
 * so a service principal can never reach a staff or candidate code path.
 */
public record ServicePrincipal(String serviceName, Set<String> scopes, String tenantId) {

    public ServicePrincipal {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
