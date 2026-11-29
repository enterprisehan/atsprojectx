package com.handigital.talenthiring.candidateservice.security;

import org.springframework.security.access.AccessDeniedException;

import java.util.Locale;

/**
 * Self-only access rule for candidate-portal callers.
 *
 * A CANDIDATE JWT may only resolve its own candidate record. Until the JWT
 * carries a candidateId, the only identity binding available is the token's
 * {@code username}, which Auth Service sets to the candidate's normalized
 * email at provisioning — so the requested email must equal it.
 *
 * A CANDIDATE is held to this rule regardless of the permissions on its
 * token, so an edited CANDIDATE role can never widen it to staff reads.
 * Staff callers need {@code candidate.view}; {@code candidate_portal.view}
 * alone is never enough to read someone else's record.
 *
 * Refusals are thrown before any lookup and carry one fixed message, so the
 * response is identical whether or not the requested candidate exists.
 */
public final class CandidateSelfAccess {

    public static final String CANDIDATE_USER_TYPE = "CANDIDATE";
    static final String STAFF_VIEW_PERMISSION = "candidate.view";

    private CandidateSelfAccess() {
    }

    public static boolean isCandidate(AuthenticatedUser user) {
        return user != null && CANDIDATE_USER_TYPE.equalsIgnoreCase(user.userType());
    }

    public static void requireEmailAccess(String requestedEmail, AuthenticatedUser user) {
        if (user == null) {
            throw new AccessDeniedException("Access denied");
        }
        if (isCandidate(user)) {
            String own = normalize(user.username());
            if (own.isEmpty() || !own.equals(normalize(requestedEmail))) {
                throw new AccessDeniedException("Access denied");
            }
            return;
        }
        if (!user.hasPermission(STAFF_VIEW_PERMISSION)) {
            throw new AccessDeniedException("Access denied");
        }
    }

    /** Same normalization CandidateServiceImpl.getByEmail applies to the lookup. */
    static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
