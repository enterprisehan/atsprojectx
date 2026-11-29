package com.handigital.talenthiring.applicationservice.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * {@code candidateId} is the JWT's candidateId claim — present only on a
 * CANDIDATE token whose account Auth Service has bound to a candidate. It is
 * the candidate portal's sole identity; staff principals leave it null.
 */
public record AuthenticatedUser(
        Integer userId,
        String username,
        String userType,
        String tenantId,
        Set<String> permissions,
        Integer candidateId
) {

    public static final String CANDIDATE_USER_TYPE = "CANDIDATE";

    /** Principal without a candidate identity (every staff token). */
    public AuthenticatedUser(
            Integer userId,
            String username,
            String userType,
            String tenantId,
            Set<String> permissions
    ) {
        this(userId, username, userType, tenantId, permissions, null);
    }

    /** A CANDIDATE token that carries a bound candidate identity. */
    public boolean isBoundCandidate() {
        return CANDIDATE_USER_TYPE.equals(userType) && candidateId != null;
    }

    /**
     * Backward-compatible constructor.
     *
     * Existing tests/code that create AuthenticatedUser with
     * only the original four fields will continue to work.
     */
    public AuthenticatedUser(
            Integer userId,
            String username,
            String userType,
            String tenantId
    ) {
        this(
                userId,
                username,
                userType,
                tenantId,
                Set.of()
        );
    }

    /**
     * Defensive copy so the authenticated user's permissions
     * cannot be modified after authentication.
     */
    public AuthenticatedUser {
        permissions =
                permissions == null
                        ? Set.of()
                        : Collections.unmodifiableSet(
                        new LinkedHashSet<>(permissions)
                );
    }

    /**
     * Checks whether this authenticated user has the supplied
     * permission.
     */
    public boolean hasPermission(String permission) {

        if (permission == null || permission.isBlank()) {
            return false;
        }

        return permissions.contains(permission);
    }
}