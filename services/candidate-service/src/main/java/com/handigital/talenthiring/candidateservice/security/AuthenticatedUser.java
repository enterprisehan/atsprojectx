package com.handigital.talenthiring.candidateservice.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The caller identity derived from a validated Auth Service access token.
 *
 * {@code permissions} is the sole source of Spring authorities — mirrors
 * job-service/application-service's {@code AuthenticatedUser}. {@code userType}
 * is retained for non-authorization use (e.g. business rules that key off the
 * caller's role label) but never feeds authority derivation.
 */
public record AuthenticatedUser(
        Integer userId,
        String username,
        String userType,
        String tenantId,
        Set<String> permissions
) {

    public AuthenticatedUser {
        permissions = permissions == null
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(permissions));
    }

    public boolean hasPermission(String permission) {
        return permission != null && permissions.contains(permission);
    }
}
