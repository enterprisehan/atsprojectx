// Thin wrappers around the existing candidate-facing PUBLIC backend endpoints
// (no session cookie expected — the token in the URL is the credential).
// Reuses the same `api` fetch wrapper as the rest of the app so loading /
// error / envelope handling stays identical; no new backend surface here.
import { api } from "./api.js";
import { getPublicRateCardReview, respondToPublicRateCard } from "./rateCardApi.js";

// --- Logistics (Step 9A) ----------------------------------------------------
export const getLogistics = (token) => api.get(`/application-logistics/${encodeURIComponent(token)}`);
export const submitLogistics = (token, payload) =>
  api.post(`/application-logistics/${encodeURIComponent(token)}`, payload);


// --- Offer review/response --------------------------------------------------
// Moved to offerApi.js (Offer Service, Phase 5 contract: decision ACCEPT/DECLINE,
// no session involved).

// --- Rate card review/response ----------------------------------------------
export const getRateCard = (token) => getPublicRateCardReview(token);
export const acceptRateCard = (token, signatureName = "Candidate") =>
  respondToPublicRateCard(token, "ACCEPT", { signatureName });
export const requestRateCardRevision = (token, notes) =>
  respondToPublicRateCard(token, "REQUEST_REVISION", { notes });
