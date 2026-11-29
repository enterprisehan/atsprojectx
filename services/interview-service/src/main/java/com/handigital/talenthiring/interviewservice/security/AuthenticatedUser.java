package com.handigital.talenthiring.interviewservice.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public record AuthenticatedUser(
        Integer userId,
        String username,
        String userType,
        String tenantId,
        Set<String> permissions,
        Integer candidateId,
        String email
) {

    public static final String CANDIDATE_USER_TYPE = "CANDIDATE";

    /** Full constructor with candidate identity but no email. */
    public AuthenticatedUser(
            Integer userId,
            String username,
            String userType,
            String tenantId,
            Set<String> permissions,
            Integer candidateId
    ) {
        this(userId, username, userType, tenantId, permissions, candidateId, null);
    }

    /** Principal without a candidate identity (every staff token). */
    public AuthenticatedUser(
            Integer userId,
            String username,
            String userType,
            String tenantId,
            Set<String> permissions
    ) {
        this(userId, username, userType, tenantId, permissions, null, null);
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
                Set.of(),
                null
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