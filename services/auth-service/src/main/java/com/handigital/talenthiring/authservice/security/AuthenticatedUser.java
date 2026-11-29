package com.handigital.talenthiring.authservice.security;

/**
 * The authenticated caller, resolved once by {@link JwtAuthenticationFilter} from
 * the verified access token and set as the {@code Authentication} principal.
 * Controllers read it via {@code @AuthenticationPrincipal} instead of trusting
 * any request body/header for "who is acting" (ticket §9, §13).
 */
public record AuthenticatedUser(Integer userId, String username, String userType, String tenantId) {

    public static final String CANDIDATE_USER_TYPE = "CANDIDATE";

    /** A candidate-portal account (an applicant), not a staff user. */
    public boolean isCandidate() {
        return CANDIDATE_USER_TYPE.equalsIgnoreCase(userType);
    }
}
