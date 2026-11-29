// Single source of truth for interpreting backend status codes on the frontend.
//
// It does NOT invent statuses or hold configurable business options: every code
// below mirrors a backend enum (Application Service `ApplicationStatus`, Job
// Service `JobStatus`), and the labels/categories are display-only with safe
// fallbacks. Pipeline transitions themselves stay backend-enforced (via
// `/applications/{id}/actions`); this module only normalizes and groups the
// enum values the backend already sends, so every page classifies them the
// same way instead of each re-deriving its own (and disagreeing).

// --- Application Service: ApplicationStatus (enum NAMES) ---------------------
// The 37 values the backend can store. Kept in sync with
// services/application-service/.../entity/ApplicationStatus.java.
export const APPLICATION_STATUS_CODES = [
  "SCREENING", "SCREEN_REJECTED", "SCREENING_SELECTED", "HIRING_MANAGER_REVIEW",
  "INTERVIEW_READY", "JD_SHARED", "JD_CONFIRMED", "JD_DECLINED",
  "L1_SCHEDULE", "L1_FEEDBACK", "L1_SELECTED", "L1_REJECTED",
  "L2_SCHEDULE", "L2_FEEDBACK", "L2_SELECTED", "L2_REJECTED",
  "HR_ROUND", "MANAGERIAL_ROUND", "NEGOTIATION", "SELECTED",
  "OFFER_REJECTED", "OFFER_DECLINED", "OFFERED_DECLINED",
  "CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE", "NO_SHOW", "CANDIDATE_NO_SHOW",
  "HOLD", "CANDIDATE_HOLD", "DROP", "DUPLICATE",
  "OFFER_ACCEPTED", "RATE_CARD_SENT", "RATE_CARD_ACCEPTED",
  "ON_BOARDED", "MOVED_TO_HRMS", "MOVED_TO_FREELANCER",
];

const APPLICATION_STATUS_SET = new Set(APPLICATION_STATUS_CODES);

// Normalize any inbound status (code or legacy display label, any case,
// extra whitespace, hyphen- or space-separated) to the canonical enum NAME.
// Unknown and empty inputs return "" so callers never crash on null/undefined.
export function normalizeStatus(raw) {
  if (raw == null) return "";
  const code = String(raw)
    .trim()
    .toUpperCase()
    .replace(/[\s-]+/g, "_")
    .replace(/_+/g, "_")
    .replace(/^_|_$/g, "");
  return code;
}

// Is this a real, recognized ApplicationStatus?
export function isKnownStatus(raw) {
  return APPLICATION_STATUS_SET.has(normalizeStatus(raw));
}

// --- Funnel stages (ordered) ------------------------------------------------
// One linear funnel definition reused by the Dashboard and Analytics overviews.
export const FUNNEL_STAGES = [
  { stage: "Applications", statuses: ["SCREENING"] },
  { stage: "Screening", statuses: ["SCREENING_SELECTED"] },
  { stage: "Hiring Manager Review", statuses: ["HIRING_MANAGER_REVIEW"] },
  { stage: "L1 Interview", statuses: ["L1_SCHEDULE", "L1_FEEDBACK", "L1_SELECTED"] },
  { stage: "L2 Interview", statuses: ["L2_SCHEDULE", "L2_FEEDBACK", "L2_SELECTED"] },
  { stage: "HR / Managerial", statuses: ["HR_ROUND", "MANAGERIAL_ROUND", "NEGOTIATION"] },
  { stage: "Selected", statuses: ["SELECTED", "RATE_CARD_SENT", "RATE_CARD_ACCEPTED"] },
  { stage: "Offer", statuses: ["OFFER_ACCEPTED"] },
  { stage: "Joined", statuses: ["ON_BOARDED", "MOVED_TO_HRMS", "MOVED_TO_FREELANCER"] },
];

export const FUNNEL_STAGE_OF = new Map(
  FUNNEL_STAGES.flatMap(({ stage, statuses }) => statuses.map((s) => [s, stage]))
);

export const funnelStageOf = (raw) => FUNNEL_STAGE_OF.get(normalizeStatus(raw)) || null;

// "How far did this application get?" — a reached-stage index used for
// monotonic funnel counts (Applied ≥ Screened ≥ Interviewed ≥ Offered ≥ Hired).
// A rejection/decline carries the stage at which it happened. Side states
// (hold, reschedule, no-show, drop, duplicate) are left at 0 so they never
// inflate interviewed/offered counts.
export const STAGE = {
  APPLIED: 0, SCREENED: 1, L1: 2, L2: 3, HR: 4, SELECTED: 5, OFFER: 6, JOINED: 7,
};

const STAGE_INDEX = new Map([
  ["SCREENING", STAGE.APPLIED], ["SCREEN_REJECTED", STAGE.APPLIED],
  ["SCREENING_SELECTED", STAGE.SCREENED], ["HIRING_MANAGER_REVIEW", STAGE.SCREENED],
  ["INTERVIEW_READY", STAGE.SCREENED], ["JD_SHARED", STAGE.SCREENED],
  ["JD_CONFIRMED", STAGE.SCREENED], ["JD_DECLINED", STAGE.SCREENED],
  ["L1_SCHEDULE", STAGE.L1], ["L1_FEEDBACK", STAGE.L1], ["L1_SELECTED", STAGE.L1], ["L1_REJECTED", STAGE.L1],
  ["L2_SCHEDULE", STAGE.L2], ["L2_FEEDBACK", STAGE.L2], ["L2_SELECTED", STAGE.L2], ["L2_REJECTED", STAGE.L2],
  ["HR_ROUND", STAGE.HR], ["MANAGERIAL_ROUND", STAGE.HR], ["NEGOTIATION", STAGE.HR],
  ["SELECTED", STAGE.SELECTED], ["RATE_CARD_SENT", STAGE.SELECTED], ["RATE_CARD_ACCEPTED", STAGE.SELECTED],
  ["OFFER_ACCEPTED", STAGE.OFFER], ["OFFER_REJECTED", STAGE.OFFER],
  ["OFFER_DECLINED", STAGE.OFFER], ["OFFERED_DECLINED", STAGE.OFFER],
  ["ON_BOARDED", STAGE.JOINED], ["MOVED_TO_HRMS", STAGE.JOINED], ["MOVED_TO_FREELANCER", STAGE.JOINED],
  // Side states: progress unknown from the status alone → conservative 0.
  ["HOLD", STAGE.APPLIED], ["CANDIDATE_HOLD", STAGE.APPLIED],
  ["CANDIDATE_RESCHEDULE", STAGE.APPLIED], ["PANEL_RESCHEDULE", STAGE.APPLIED],
  ["NO_SHOW", STAGE.APPLIED], ["CANDIDATE_NO_SHOW", STAGE.APPLIED],
  ["DROP", STAGE.APPLIED], ["DUPLICATE", STAGE.APPLIED],
]);

export const stageIndexOf = (raw) => {
  const idx = STAGE_INDEX.get(normalizeStatus(raw));
  return idx == null ? -1 : idx;
};

// --- Semantic predicates (all null-safe) ------------------------------------
const REJECTED = new Set([
  "SCREEN_REJECTED", "L1_REJECTED", "L2_REJECTED", "JD_DECLINED",
  "OFFER_REJECTED", "OFFER_DECLINED", "OFFERED_DECLINED",
  "NO_SHOW", "CANDIDATE_NO_SHOW", "DROP", "DUPLICATE",
]);
const ON_HOLD = new Set(["HOLD", "CANDIDATE_HOLD", "CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"]);
const OFFERS = new Set(["SELECTED", "OFFER_ACCEPTED", "RATE_CARD_SENT", "RATE_CARD_ACCEPTED"]);
const HIRED = new Set(["OFFER_ACCEPTED", "ON_BOARDED", "MOVED_TO_HRMS", "MOVED_TO_FREELANCER"]);
const AWAITING_REVIEW = new Set(["SCREENING", "HIRING_MANAGER_REVIEW"]);
// Pipeline-exited: a real outcome was reached (hired path or a negative), so the
// application is no longer "in flight". Mirrors the Dashboard's prior CLOSED set.
const TERMINAL = new Set([
  "MOVED_TO_HRMS", "MOVED_TO_FREELANCER", "ON_BOARDED", "OFFER_ACCEPTED",
  "OFFER_REJECTED", "OFFER_DECLINED", "OFFERED_DECLINED", "SCREEN_REJECTED",
  "L1_REJECTED", "L2_REJECTED", "DROP", "DUPLICATE", "HOLD",
]);

export const isRejected = (raw) => REJECTED.has(normalizeStatus(raw));
export const isOnHold = (raw) => ON_HOLD.has(normalizeStatus(raw));
export const isOffer = (raw) => OFFERS.has(normalizeStatus(raw));
export const isHired = (raw) => HIRED.has(normalizeStatus(raw));
export const isAwaitingReview = (raw) => AWAITING_REVIEW.has(normalizeStatus(raw));
export const isTerminal = (raw) => TERMINAL.has(normalizeStatus(raw));
export const isInPipeline = (raw) => isKnownStatus(raw) && !TERMINAL.has(normalizeStatus(raw));
// Reached-stage predicates for the funnel (monotonic by construction).
export const isScreened = (raw) => stageIndexOf(raw) >= STAGE.SCREENED;
export const isInterviewed = (raw) => stageIndexOf(raw) >= STAGE.L1;
export const isOffered = (raw) => stageIndexOf(raw) >= STAGE.SELECTED;

// Dashboard-compatible sets (named exports so dashboardOverview keeps one source).
export const OFFER_STATUSES = OFFERS;
export const HIRED_STATUSES = HIRED;
export const AWAITING_REVIEW_STATUSES = AWAITING_REVIEW;
export const TERMINAL_STATUSES = TERMINAL;

export function rejectionBucket(raw) {
  const s = normalizeStatus(raw);
  if (s === "SCREEN_REJECTED") return "SCREENING REJECTED";
  if (s === "L1_REJECTED") return "L1 REJECTED";
  if (s === "L2_REJECTED") return "L2 REJECTED";
  if (REJECTED.has(s)) return "OTHER REJECTIONS";
  return null;
}

// --- Kanban / pipeline board columns ----------------------------------------
// Every ApplicationStatus maps to exactly one column; nothing is dropped and
// rejections never show as active. The freelancer lifecycle (NEGOTIATION →
// RATE_CARD_SENT → RATE_CARD_ACCEPTED) is visible under Interview / Offer.
export const BOARD_COLUMNS = ["Screening", "Interview", "Offer / Hired", "Closed"];

export function boardColumnOf(raw) {
  const s = normalizeStatus(raw);
  if (!s) return "Screening"; // an unstarted application sits at the entry column
  if (REJECTED.has(s) || ON_HOLD.has(s)) return "Closed";
  const idx = STAGE_INDEX.get(s);
  if (idx == null) return "Screening"; // unknown but non-rejected → entry column
  if (idx >= STAGE.SELECTED) return "Offer / Hired";
  if (idx >= STAGE.L1) return "Interview";
  return "Screening";
}

// --- Job Service: JobStatus -------------------------------------------------
export const JOB_STATUS_CODES = ["ACTIVE", "HOLD", "CLOSED", "ARCHIVED"];
const JOB_STATUS_SET = new Set(JOB_STATUS_CODES);

export function normalizeJobStatus(raw) {
  const s = normalizeStatus(raw);
  return JOB_STATUS_SET.has(s) ? s : s; // same normalization; unknown passes through
}

// Requisition quick-tabs derived from the real JobStatus values (no invented
// IN_PROGRESS/SOURCING). Each tab filters by one backend status, so its count
// equals exactly what the filter returns. `status: null` means "no filter".
export const JOB_STATUS_TABS = [
  { key: "all", label: "All", status: null },
  { key: "active", label: "Open", status: "ACTIVE" },
  { key: "hold", label: "On hold", status: "HOLD" },
  { key: "closed", label: "Closed", status: "CLOSED" },
];

export const jobHasStatus = (job, status) =>
  normalizeJobStatus(job?.status ?? job?.job_status) === status;

// --- Candidate quick-tabs ---------------------------------------------------
// Each tab resolves to candidates via Application Service `/applications/by-status/{status}`
// (one status per request), so a tab maps to exactly ONE ApplicationStatus and
// its count is the distinct candidates in that status — count and filter agree.
export const CANDIDATE_STATUS_TABS = [
  { key: "all", label: "All", status: null },
  { key: "active", label: "Active", status: "SCREENING" },
  { key: "shortlisted", label: "Shortlisted", status: "L1_SELECTED" },
  { key: "hired", label: "Hired", status: "OFFER_ACCEPTED" },
];
