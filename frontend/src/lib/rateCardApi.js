// Staff rate-card API (Offer Service, migration plan Batch 2).
//
//   GET  /rate-cards/card-rules                      → { data: { employmentTypes, autoInvoiceable,
//                                                        capRequiredFor, byEmploymentType } }
//   GET  /rate-cards?candidateId&page&size            → { data: { items, total, page, size, pages } }
//   POST /rate-cards                                  → 201 { data: RateCardResponse }
//   PUT  /rate-cards/{id}                             → full replacement of the terms
//   POST /rate-cards/{id}/send | /accept-on-behalf    → no body
//   POST /rate-cards/{id}/withdraw                    → { reason }
//   POST /rate-cards/{id}/request-revision-on-behalf  → { notes }
//
// The candidate-facing token review (/rate-card-response/**) is still the
// legacy backend's and lives in candidateApi.js.
import { api, publicApi } from "./api.js";

const unwrap = (r) => r?.data;

/**
 * The two hiring flows (Spec v1.0) are decided by the JOB's employment type: a
 * FREELANCER job's hire is agreed through a rate card (no offer); every other
 * type through an offer. Exact match: legacy freelance requisitions stored as
 * TEMPORARY stay on the offer flow.
 */
export const isFreelancerJob = (job) => job?.employmentType === "FREELANCER";
const path = (id, action = "") => `/rate-cards/${encodeURIComponent(id)}${action ? `/${action}` : ""}`;

export async function getRateCardRules() {
  return unwrap(await api.get("/rate-cards/card-rules"));
}

/** This candidate's rate cards (first 100, newest first). */
export async function listCandidateRateCards(candidateId) {
  const params = new URLSearchParams({ candidateId: String(candidateId), page: "1", size: "100" });
  const body = unwrap(await api.get(`/rate-cards?${params}`)) || {};
  return Array.isArray(body.items) ? body.items : [];
}

export const createRateCard = (body) => api.post("/rate-cards", body);
export const updateRateCard = (id, body) => api.put(path(id), body);
export const sendRateCard = (id) => api.post(path(id, "send"));
export const withdrawRateCard = (id, reason) => api.post(path(id, "withdraw"), { reason });
export const acceptRateCardOnBehalf = (id) => api.post(path(id, "accept-on-behalf"));
export const requestRateCardRevisionOnBehalf = (id, notes) =>
  api.post(path(id, "request-revision-on-behalf"), { notes });

// --- Candidate Portal (logged-in candidate) ----------------------------------
export async function getMyRateCardsForApplication(applicationId) {
  try {
    const res = await api.get(`/rate-cards/my-rate-cards/by-application/${applicationId}`);
    const data = unwrap(res);
    if (Array.isArray(data)) return data;
    if (data) return [data];
    return [];
  } catch (err) {
    if (err.status === 404 || err.status === 403) return [];
    return [];
  }
}

export async function respondToMyRateCard(applicationId, decision, reason) {
  const res = await api.post(`/rate-cards/my-rate-cards/by-application/${applicationId}/respond`, {
    decision,
    reason: reason || undefined
  });
  return unwrap(res);
}

// --- Public Candidate Review & Response -------------------------------------
// No session required; credentials omitted; token is the sole credential.
export const getPublicRateCardReview = (token) =>
  publicApi.get(`/rate-cards/public/review?token=${encodeURIComponent(token)}`).then(unwrap);

export const respondToPublicRateCard = (token, decision, payload = {}) =>
  publicApi.post("/rate-cards/public/respond", { token, decision, ...payload }).then(unwrap);
