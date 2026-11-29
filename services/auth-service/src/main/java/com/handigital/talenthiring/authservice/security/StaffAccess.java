package com.handigital.talenthiring.authservice.security;

/**
 * {@code @PreAuthorize} expressions for staff-only endpoints. Candidate-portal
 * accounts (userType CANDIDATE) are authenticated too, and their permissions
 * come from the tenant's editable role matrix, so a permission alone is not
 * enough: a candidate account is refused even if its role is (mistakenly)
 * granted a staff permission.
 *
 * In the combined expressions the authority check comes first, so the
 * principal is only inspected once it is known to be an authenticated user.
 */
public final class StaffAccess {

    /** Any staff account; never a candidate account. */
    public static final String STAFF_ONLY = "!principal.isCandidate()";

    /** Staff with {@code user.manage}: user, staff and role administration. */
    public static final String USER_MANAGE = "hasAuthority('user.manage') and !principal.isCandidate()";

    /** Staff who may provision a candidate's portal account. */
    public static final String CANDIDATE_PROVISION =
            "(hasAuthority('candidate.screen') or hasAuthority('candidate.create') or hasAuthority('user.manage'))"
                    + " and !principal.isCandidate()";

    private StaffAccess() {
    }
}
