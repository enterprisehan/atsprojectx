package com.handigital.talenthiring.documentservice.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Mirrors application-service's own {@code AuthenticatedUser} — document-service
 * independently validates the Auth Service JWT (never trusts application-service
 * simply because it already authenticated the caller) and derives tenant/permissions
 * from that same token.
 */
public record AuthenticatedUser(
        Integer userId,
        String username,
        String userType,
        String tenantId,
        Set<String> permissions
) {

    public AuthenticatedUser(Integer userId, String username, String userType, String tenantId) {
        this(userId, username, userType, tenantId, Set.of());
    }

    public AuthenticatedUser {
        permissions = permissions == null
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(permissions));
    }

    public boolean hasPermission(String permission) {
        return permission != null && !permission.isBlank() && permissions.contains(permission);
    }
}
