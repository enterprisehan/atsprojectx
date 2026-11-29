package com.handigital.talenthiring.candidateservice.security;

import java.util.Set;

/**
 * A calling service authenticated by a service token on /internal/**. Every
 * field comes from the verified token. There are no permissions or user
 * fields, so a service principal can never reach a staff code path.
 */
public record ServicePrincipal(String serviceName, Set<String> scopes, String tenantId) {

    public ServicePrincipal {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
