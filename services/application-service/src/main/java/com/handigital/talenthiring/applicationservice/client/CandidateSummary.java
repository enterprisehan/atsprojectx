package com.handigital.talenthiring.applicationservice.client;

/**
 * The minimal subset of candidate-service's {@code CandidateResponse} this
 * service needs to validate a candidateId at application-creation time, plus
 * {@code name} — captured once into {@code Application.candidateName} as a
 * display-only snapshot for the public logistics/JD-confirmation pages,
 * which have no staff JWT available to look this up live (see
 * V9__add_candidate_and_job_display_snapshot.sql). Unknown JSON fields are
 * ignored by the configured Jackson mapper.
 *
 * candidate-service's response does carry a {@code tenantId} field, but this
 * record intentionally omits it — the GET itself is already scoped to the
 * caller's own JWT tenant (a candidate in another tenant 404s there, never
 * leaks a cross-tenant row). Forwarding that same JWT is therefore sufficient
 * for the "belongs to the correct tenant" check.
 */
public record CandidateSummary(Integer id, String name, String email, String tenantId) {

    public CandidateSummary(Integer id, String name) {
        this(id, name, null, null);
    }
}
