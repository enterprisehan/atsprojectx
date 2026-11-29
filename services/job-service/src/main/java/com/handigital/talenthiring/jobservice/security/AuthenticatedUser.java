package com.handigital.talenthiring.jobservice.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The caller identity derived from a validated Auth Service access token.
 *
 * This is the only source of {@code userId}/{@code tenantId}/{@code permissions}
 * trusted by job-service. Nothing in this service reads {@code X-User-Id} or
 * {@code X-Tenant-Id} request headers as identity any more.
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

    public static final String CANDIDATE_USER_TYPE = "CANDIDATE";

    public boolean hasPermission(String permission) {
        return permission != null && permissions.contains(permission);
    }

    /** A candidate-portal account (an applicant), not a staff user. */
    public boolean isCandidate() {
        return CANDIDATE_USER_TYPE.equalsIgnoreCase(userType);
    }
}
