import { isMonthlyPay } from "./employmentTypes.js";

// Pipeline statuses (mirror backend app/services/pipeline.py).
//
// ON-BOARDED is deliberately absent: it asserts that HRMS or the Freelancer
// Portal has the hire queued, so only a successful handoff may set it
// (offer_service.onboard). Picking it by hand would let the ATS claim someone
// was onboarded when no peer system ever heard of them. Existing ON-BOARDED
// rows still display and filter normally — see STATUS_FILTERS below.
export const STATUSES = [
  "SCREENING", "SCREENING SELECTED", "SCREEN REJECTED", "HIRING MANAGER REVIEW",
  "INTERVIEW READY",
  "JD SHARED", "JD CONFIRMED", "JD DECLINED", "L1-SCHEDULE", "L1-FEEDBACK",
  "L1-SELECTED", "L1-REJECTED", "L2-SCHEDULE", "L2-FEEDBACK", "L2-SELECTED", "L2-REJECTED",
  "HR-ROUND", "MANAGERIAL ROUND", "NEGOTIATION", "SELECTED", "OFFER ACCEPTED",
  "OFFER-REJECTED", "OFFER-DECLINED", "CANDIDATE HOLD", "CANDIDATE RESCHEDULE",
  "PANEL RESCHEDULE", "NO SHOW", "CANDIDATE NO-SHOW", "DUPLICATE", "DROP", "HOLD",
];

// Statuses offered in the *filter* dropdown — every value a candidate row can
// hold, including the handoff-only ON-BOARDED.
export const STATUS_FILTERS = [...STATUSES, "ON-BOARDED"];

// Application Service pipeline statuses. Application Service owns pipeline
// state and stores its ApplicationStatus enum NAME (L1_SELECTED), so that is
// the value sent to filters and bulk moves; `label` is the legacy display
// string, which keeps statusColor() and existing badges reading as before.
export const APPLICATION_STATUSES = [
  ["SCREENING", "SCREENING"],
  ["SCREENING_SELECTED", "SCREENING SELECTED"],
  ["SCREEN_REJECTED", "SCREEN REJECTED"],
  ["HIRING_MANAGER_REVIEW", "HIRING MANAGER REVIEW"],
  ["INTERVIEW_READY", "INTERVIEW READY"],
  ["JD_SHARED", "JD SHARED"],
  ["JD_CONFIRMED", "JD CONFIRMED"],
  ["JD_DECLINED", "JD DECLINED"],
  ["L1_SCHEDULE", "L1-SCHEDULE"],
  ["L1_FEEDBACK", "L1-FEEDBACK"],
  ["L1_SELECTED", "L1-SELECTED"],
  ["L1_REJECTED", "L1-REJECTED"],
  ["L2_SCHEDULE", "L2-SCHEDULE"],
  ["L2_FEEDBACK", "L2-FEEDBACK"],
  ["L2_SELECTED", "L2-SELECTED"],
  ["L2_REJECTED", "L2-REJECTED"],
  ["HR_ROUND", "HR-ROUND"],
  ["MANAGERIAL_ROUND", "MANAGERIAL ROUND"],
  ["NEGOTIATION", "NEGOTIATION"],
  ["SELECTED", "SELECTED"],
  ["OFFER_ACCEPTED", "OFFER ACCEPTED"],
  ["OFFER_REJECTED", "OFFER-REJECTED"],
  ["OFFER_DECLINED", "OFFER-DECLINED"],
  ["OFFERED_DECLINED", "OFFERED-DECLINED"],
  ["CANDIDATE_HOLD", "CANDIDATE HOLD"],
  ["CANDIDATE_RESCHEDULE", "CANDIDATE RESCHEDULE"],
  ["PANEL_RESCHEDULE", "PANEL RESCHEDULE"],
  ["NO_SHOW", "NO SHOW"],
  ["CANDIDATE_NO_SHOW", "CANDIDATE NO-SHOW"],
  ["DUPLICATE", "DUPLICATE"],
  ["DROP", "DROP"],
  ["HOLD", "HOLD"],
  ["RATE_CARD_SENT", "RATE CARD SENT"],
  ["RATE_CARD_ACCEPTED", "RATE CARD ACCEPTED"],
  ["ON_BOARDED", "ON-BOARDED"],
  ["MOVED_TO_HRMS", "MOVED TO HRMS"],
  ["MOVED_TO_FREELANCER", "MOVED TO FREELANCER"],
].map(([value, label]) => ({ value, label }));

// Targets offered for a bulk move: the same hand-pickable set as STATUSES.
// Application Service still validates every row against the transition graph.
export const BULK_APPLICATION_STATUSES = APPLICATION_STATUSES.filter((s) =>
  STATUSES.includes(s.label)
);

const APPLICATION_STATUS_LABELS = new Map(
  APPLICATION_STATUSES.map((s) => [s.value, s.label])
);

export const applicationStatusLabel = (value) =>
  APPLICATION_STATUS_LABELS.get(value) || String(value || "").replaceAll("_", " ");

// Permission action constants (mirror backend app/permissions/roles.py).
export const PERM = {
  JOB: "job.manage", C_CREATE: "candidate.create", C_EDIT: "candidate.edit",
  C_MOVE: "candidate.move", C_VIEW: "candidate.view", C_SCREEN: "candidate.screen",
  C_HM_REVIEW: "candidate.hm_review", C_NEGOTIATE: "candidate.negotiate",
  BULK: "bulk.manage", ANALYTICS: "analytics.view", AUDIT: "audit.view",
  USERS: "user.manage", IV_SCHED: "interview.schedule", IV_FB: "interview.feedback",
  OFFER: "offer.manage", RATECARD: "ratecard.manage",
};

export function statusColor(s) {
  s = (s || "").toUpperCase();
  if (["SELECTED", "OFFER ACCEPTED", "OFFER_ACCEPTED", "L1-SELECTED", "L2-SELECTED", "SCREENING SELECTED", "ON-BOARDED", "SHORTLISTED"].includes(s)) return "green";
  if (s.includes("REJECT") || s.includes("DECLINE") || ["DROP", "NO SHOW", "CANDIDATE NO-SHOW", "DUPLICATE", "NOT_SELECTED", "NOT SELECTED"].includes(s)) return "red";
  if (s.includes("HOLD") || s.includes("RESCHEDULE") || ["NEGOTIATION", "ACTION_REQUIRED", "ACTION REQUIRED", "OFFER_DISCUSSION", "OFFER DISCUSSION"].includes(s)) return "amber";
  if (s.includes("L1") || s.includes("L2") || s.includes("SCHEDULE") || s.includes("ROUND") || s.includes("FEEDBACK") || ["INTERVIEW", "FINAL_REVIEW", "FINAL REVIEW", "INTERVIEW_READY", "INTERVIEW READY"].includes(s)) return "blue";
  if (["SCREENING", "HIRING MANAGER REVIEW", "UNDER_REVIEW", "UNDER REVIEW"].includes(s)) return "violet";
  if (s === "JD SHARED") return "amber";
  if (s === "JD CONFIRMED") return "green";
  return "gray";
}
// Job Service internal job status. ACTIVE / HOLD / CLOSED is the business
// lifecycle (a new job is ACTIVE at once; there is no approval step);
// ARCHIVED is the separate soft-delete marker. Internal status says nothing
// about external publication — that is the per-channel distribution status.
export const JOB_STATUS_LABELS = {
  ACTIVE: "Active",
  HOLD: "On hold",
  CLOSED: "Closed",
  ARCHIVED: "Archived",
};
const JOB_STATUS_COLORS = { ACTIVE: "green", HOLD: "amber", CLOSED: "gray", ARCHIVED: "gray" };
export const jobStatusLabel = (s) => JOB_STATUS_LABELS[s] || s || "";
export const jobStatusColor = (s) => JOB_STATUS_COLORS[s] || "gray";

// --- requisition shape helpers -------------------------------------------
// The budget columns store one figure; employment type carries the period it
// is quoted in. Contract and internship money is monthly, salaried is annual —
// so anywhere a budget is displayed has to say which, or "25,000" is ambiguous.
// Takes the enum value (Job Service) or the label (older payloads).
export const payPeriod = (jobType) => (isMonthlyPay(jobType) ? "/mo" : "/yr");

// A stored band of 0–(≤2) years is a fresher requisition — no separate flag is
// kept, because the band already says it. The low ceiling matters as much as
// the zero floor: "0–8 years" is an open band that accepts freshers, not a
// fresher role.
export const FRESHER_MAX_YEARS = 2;
export const isFresherReq = (min, max) => {
  const lo = Number(min), hi = Number(max);
  return String(min ?? "").trim() !== "" && lo === 0
    && String(max ?? "").trim() !== "" && !Number.isNaN(hi) && hi <= FRESHER_MAX_YEARS;
};

// Employment types a requisition can be raised for, as labels: all seven Job
// Service types, from lib/employmentTypes.js. A shorter list meant a type
// could not be chosen when posting, and opening a requisition of a missing
// type to edit silently reset it to Full-time.
// JOB_TYPES (V20): removed — employment types come from Job Service's
// GET /jobs/reference (lib/employmentTypes.js employmentTypeLabels()).

// --- list filters ---------------------------------------------------------
// These mirror app/domain/experience.py. Values are what the API receives;
// labels are what the user reads. Keeping the pair together is the point: a
// dropdown whose label and query disagree is worse than no filter.
//
// The bands PARTITION — each one starts just above the previous ceiling, so a
// candidate appears under exactly one. Written the obvious way (0–2, 2–5, …)
// both edges are inclusive and anyone sitting on a boundary is counted twice.
export const EXPERIENCE_BANDS = [
  { value: "fresher", label: `Fresher (0–${FRESHER_MAX_YEARS} yrs)` },
  { value: "2-5", label: "2–5 yrs" },
  { value: "5-8", label: "5–8 yrs" },
  { value: "8-12", label: "8–12 yrs" },
  { value: "12-plus", label: "12+ yrs" },
];

// A requisition holds a BAND, not a value, so "fresher" here means the band was
// written for freshers — not merely that it would accept one.
export const HIRING_LEVELS = [
  { value: "fresher", label: `Fresher (0–${FRESHER_MAX_YEARS} yrs band)` },
  { value: "experienced", label: "Experienced (2+ yrs)" },
];
export const offerColor = (s) => ({ Accepted: "green", Declined: "red", Withdrawn: "gray", Pending: "amber" }[s] || "gray");
export const actionLabel = (a) => ({
  created: "Created", status_changed: "Status changed", offer_made: "Offer made",
  accepted: "Offer accepted", declined: "Offer declined", deleted: "Deleted",
  assigned: "Assigned", transferred: "Transferred",
}[a] || a);

/**
 * Route resolution for work queues: interview queues route directly to /my-interviews,
 * while other pipeline queues route to /queues/:key.
 */
export function getQueueRoute(key) {
  if (key === "interviews_assigned" || key === "interview_scheduling") {
    return "/my-interviews";
  }
  if (key === "feedback_pending") {
    return "/my-interviews?feedback=pending";
  }
  return `/queues/${key}`;
}
