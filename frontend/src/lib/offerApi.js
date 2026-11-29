// Offer Service (Java, :8087) — the calls the frontend makes today and the
// mapping from its camelCase contract.
//
// Public (candidate, token in the link is the only credential — publicApi):
//   GET  /offers/public/review?token=   → { ..., data: PublicOfferReviewResponse }
//   POST /offers/public/respond         → body { token, decision: "ACCEPT" | "DECLINE" }
// Staff (normal session — api):
//   GET   /offers?candidateId=&page&size → { ..., data: { items, total, page, size, pages } }
//   POST  /offers  (+ X-Offer-Api: java)  → 201 { ..., data: OfferResponse }
//   GET   /offers/{id}                    → { ..., data: OfferResponse }
//   PATCH /offers/{id}/withdraw           → { ..., data: OfferResponse }
//   POST  /offers/{id}/public-link        → { ..., data: { offerId, reviewUrl, linkExpiresAt } }
//
// The public token is never stored: it is read from the URL by the page and
// passed straight through. tenantId / candidateId / applicationId are never
// sent on the public calls — the backend resolves everything from the token.
import { api, publicApi, unwrap } from "./api.js";
import { EMPLOYMENT_TYPE_LABEL, employmentTypeValues } from "./employmentTypes.js";

export const OFFER_DECISIONS = { ACCEPT: "ACCEPT", DECLINE: "DECLINE" };

export const OFFER_STATUS_LABEL = {
  PENDING: "Pending",
  ACCEPTED: "Accepted",
  DECLINED: "Declined",
  WITHDRAWN: "Withdrawn",
};

// Offers carry the same seven types as jobs (lib/employmentTypes.js).
export { EMPLOYMENT_TYPE_LABEL };

// Candidate-safe wording for every Phase 5 public error code. The backend's
// own message is never shown for these, so no parser/token detail can leak.
const PUBLIC_ERROR_MESSAGES = {
  PUBLIC_TOKEN_MISSING: "This offer link is incomplete. Please use the link from your email exactly as sent.",
  PUBLIC_TOKEN_INVALID: "This offer link is invalid or is no longer available.",
  PUBLIC_TOKEN_EXPIRED: "This offer link has expired.",
  OFFER_WITHDRAWN: "This offer has been withdrawn.",
  OFFER_ALREADY_RESPONDED: "This offer has already been responded to.",
  OFFER_EXPIRED: "This offer has expired and can no longer be accepted or declined.",
  OFFER_NOT_PENDING: "This offer is no longer open for a response.",
  INVALID_DECISION: "Your response could not be recorded. Please try again.",
};

export const GENERIC_PUBLIC_ERROR = "Something went wrong on our side. Please try again in a moment.";

/** Codes after which the offer can no longer be answered from this page. */
export const FINAL_PUBLIC_ERROR_CODES = new Set([
  "PUBLIC_TOKEN_MISSING", "PUBLIC_TOKEN_INVALID", "PUBLIC_TOKEN_EXPIRED",
  "OFFER_WITHDRAWN", "OFFER_ALREADY_RESPONDED", "OFFER_EXPIRED", "OFFER_NOT_PENDING",
]);

export function publicOfferErrorMessage(error) {
  return PUBLIC_ERROR_MESSAGES[error?.code] || GENERIC_PUBLIC_ERROR;
}

/**
 * Backend review → the fields the page renders, and nothing more. Anything
 * else the backend might add (IDs, tenant, token data) is dropped here.
 */
export function toOfferReview(r) {
  const d = unwrap(r) || {};
  return {
    candidateName: d.candidateName ?? null,
    jobTitle: d.jobTitle ?? null,
    employmentType: d.employmentType ?? null,
    salary: d.salary ?? null,
    currency: d.currency ?? null,
    status: d.status ?? null,
    expiresAt: d.expiresAt ?? null,
    expired: d.expired === true,
    actionable: d.actionable === true,
    acceptedAt: d.acceptedAt ?? null,
    declinedAt: d.declinedAt ?? null,
    createdAt: d.createdAt ?? null,
  };
}

export async function getPublicOfferReview(token) {
  return toOfferReview(await publicApi.get(`/offers/public/review?token=${encodeURIComponent(token)}`));
}

export async function respondToPublicOffer(token, decision) {
  if (decision !== OFFER_DECISIONS.ACCEPT && decision !== OFFER_DECISIONS.DECLINE) {
    throw new Error(`Unsupported offer decision: ${decision}`);
  }
  return toOfferReview(await publicApi.post("/offers/public/respond", { token, decision }));
}

// --- Candidate Portal (Candidate authenticated session) --------------------
export async function getMyOfferForApplication(applicationId) {
  try {
    const res = await api.get(`/offers/my-offers/by-application/${applicationId}`);
    return unwrap(res);
  } catch (err) {
    if (err.status === 404) return null;
    throw err;
  }
}

export async function getMyOffersForApplication(applicationId) {
  try {
    const res = await api.get(`/offers/my-offers/by-application/${applicationId}/all`);
    const data = unwrap(res);
    if (Array.isArray(data)) return data;
    if (data) return [data];
    return [];
  } catch (err) {
    if (err.status === 404) return [];
    try {
      const single = await getMyOfferForApplication(applicationId);
      return single ? [single] : [];
    } catch {
      return [];
    }
  }
}

export async function respondToMyOffer(applicationId, decision, reason) {
  if (decision !== OFFER_DECISIONS.ACCEPT && decision !== OFFER_DECISIONS.DECLINE) {
    throw new Error(`Unsupported offer decision: ${decision}`);
  }
  const res = await api.post(`/offers/my-offers/by-application/${applicationId}/respond`, {
    decision,
    reason: reason || undefined
  });
  return unwrap(res);
}

// --- Staff (normal session, CSRF, 401 refresh — api) ------------------------

/**
 * POST /offers is also the legacy backend's Make Offer path. This header is
 * the only thing that tells the dev proxy (vite.config.js) to send the
 * request to the Offer Service; the Offer Service itself ignores it.
 */
export const OFFER_API_ROUTING_HEADER = "X-Offer-Api";
export const OFFER_API_ROUTING_VALUE = "java";

/** Employment types an offer can name: Job Service's reference list (V20). */
export const offerEmploymentTypes = () => employmentTypeValues();

// OFFER_CURRENCIES (V20, decision D1): removed — currencies are the tenant's
// configured CURRENCY options (lib/jobOptionsApi.js); Offer Service still
// accepts any 3-letter code.

/**
 * Application statuses the Offer Service currently accepts for a new offer.
 * Used only to narrow the picker — the backend re-checks every request and
 * answers 409 APPLICATION_NOT_ELIGIBLE if its rule ever differs from this.
 */
export const OFFER_STAGE_APPLICATION_STATUSES = ["SELECTED", "NEGOTIATION"];

/**
 * Backend OfferResponse → the fields the staff UI renders. tenantId,
 * creatorUserId and publicTokenJti (never sent anyway) are dropped here.
 */
export function toStaffOffer(o) {
  return {
    id: o.id,
    applicationId: o.applicationId ?? null,
    candidateName: o.candidateName ?? null,
    jobTitle: o.jobTitle ?? null,
    employmentType: o.employmentType ?? null,
    salary: o.salary ?? null,
    currency: o.currency ?? null,
    status: o.status ?? null,
    expiresAt: o.expiresAt ?? null,
    acceptedAt: o.acceptedAt ?? null,
    declinedAt: o.declinedAt ?? null,
    declineReason: o.declineReason ?? null,
    withdrawnAt: o.withdrawnAt ?? null,
    createdAt: o.createdAt ?? null,
    updatedAt: o.updatedAt ?? null,
  };
}

/** A PENDING offer past its expiresAt. Display only — there is no EXPIRED status. */
export function isOfferPastExpiry(offer, now = Date.now()) {
  if (offer?.status !== "PENDING" || !offer.expiresAt) return false;
  const t = new Date(offer.expiresAt).getTime();
  return Number.isFinite(t) && t <= now;
}

/** Staff: this candidate's Offer Service offers (first 100, newest first). */
export async function listCandidateOffers(candidateId) {
  const params = new URLSearchParams({ candidateId: String(candidateId), page: "1", size: "100" });
  const body = unwrap(await api.get(`/offers?${params}`)) || {};
  return Array.isArray(body.items) ? body.items.map(toStaffOffer) : [];
}

/** Staff: one offer, fresh from the backend. */
export async function getOffer(offerId) {
  return toStaffOffer(unwrap(await api.get(`/offers/${encodeURIComponent(offerId)}`)) || {});
}

/**
 * Staff: create an offer. Exactly the five fields of the Java contract —
 * candidate, job, tenant, creator and status are derived by the backend.
 */
export async function createOffer({ applicationId, salary, currency, employmentType, expiresAt }) {
  const body = { applicationId, salary, currency, employmentType, expiresAt };
  const r = await api.post("/offers", body, { [OFFER_API_ROUTING_HEADER]: OFFER_API_ROUTING_VALUE });
  return toStaffOffer(unwrap(r) || {});
}

/** Staff: PENDING → WITHDRAWN. The backend decides whether that is allowed. */
export async function withdrawOffer(offerId) {
  return toStaffOffer(unwrap(await api.patch(`/offers/${encodeURIComponent(offerId)}/withdraw`)) || {});
}

const STAFF_ERROR_MESSAGES = {
  DUPLICATE_OFFER: "This application already has a pending offer. Withdraw it before creating another.",
  APPLICATION_NOT_ELIGIBLE: "This application is not at the offer stage (Selected or Negotiation).",
  EMPLOYMENT_TYPE_MISMATCH: "The employment type must match the job's employment type. Choose the job's type, or Freelancer.",
  RATE_CARD_TRACK_REQUIRED: "Freelancer requirements use a Rate Card instead of an offer, so an offer can't be created for this application.",
  INVALID_OFFER_TRANSITION: "This offer is no longer pending, so it can't be withdrawn.",
  OFFER_NOT_PENDING: "Review links can only be generated for pending offers.",
  OFFER_EXPIRED: "This offer has expired, so a review link can't be generated.",
  OFFER_NOT_FOUND: "This offer could not be found. It may have been removed, or you may not have access to it.",
  INVALID_REQUEST_PARAMETER: "Some of the offer details are not valid. Please check them and try again.",
};

/** User-facing text for a staff Offer Service error — never a stack trace or raw exception. */
export function describeOfferError(err) {
  const details = Array.isArray(err?.details) ? err.details.filter(Boolean) : [];
  if (err?.code === "VALIDATION_FAILED") {
    return details.length ? details.join("; ") : "Some of the offer details are not valid.";
  }
  if (STAFF_ERROR_MESSAGES[err?.code]) return STAFF_ERROR_MESSAGES[err.code];
  if (err?.status === 401) return "Your session has expired. Please sign in again.";
  if (err?.status === 403) return "You don't have permission to do this.";
  if (err?.status === 404) return "The application or offer could not be found.";
  if (err?.status === 409) return "This conflicts with the offer's current state. Refresh and try again.";
  if (err?.status === 0 || err?.status >= 500) {
    return "The Offer Service is unavailable right now. Please try again shortly.";
  }
  return "Something went wrong. Please try again.";
}

/** Staff: issue (or re-issue) the candidate review link. Use the returned reviewUrl as is. */
export async function createOfferPublicLink(offerId) {
  const d = unwrap(await api.post(`/offers/${encodeURIComponent(offerId)}/public-link`)) || {};
  return { offerId: d.offerId, reviewUrl: d.reviewUrl, linkExpiresAt: d.linkExpiresAt };
}

/** "2400000.50" + "INR" → "₹24,00,000.50"; falls back to "INR 2400000.50" for an unknown code. */
export function formatOfferSalary(salary, currency) {
  if (salary === null || salary === undefined || salary === "") return "";
  const amount = Number(salary);
  if (!Number.isFinite(amount)) return `${currency || ""} ${salary}`.trim();
  try {
    return new Intl.NumberFormat("en-IN", {
      style: "currency", currency, minimumFractionDigits: 0, maximumFractionDigits: 2,
    }).format(amount);
  } catch {
    return `${currency || ""} ${amount.toLocaleString("en-IN")}`.trim();
  }
}

/** ISO OffsetDateTime → "20 Oct 2026, 6:30 pm" in the project timezone. */
export function formatOfferDateTime(iso) {
  if (!iso) return "";
  const t = new Date(iso);
  if (Number.isNaN(t.getTime())) return "";
  return new Intl.DateTimeFormat("en-IN", {
    timeZone: "Asia/Kolkata", day: "numeric", month: "short", year: "numeric",
    hour: "numeric", minute: "2-digit",
  }).format(t);
}
