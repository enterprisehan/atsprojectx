// Dashboard overview read model.
//
// The legacy /dashboard/overview was one SQL query set over a single database.
// After the migration that data is owned by different services, so the overview
// is composed here from the services that own each piece — the same pattern as
// the Candidates page. No service reads another service's data.
//
//   Job Service          GET /jobs?status=…        active requisitions
//   Candidate Service    GET /candidates/search    candidate total
//   Application Service  GET /applications         pipeline status (authoritative)
//   Interview Service    GET /interviews           upcoming interviews (next 7 days)
//
// Sections with no Java owner yet (activity log, work queues,
// offers approval, candidate inflow by date) come back empty/null and are listed
// in `unavailable` so the page can say so instead of showing invented zeros.
import { api } from "./api.js";
import { loadUpcomingInterviews } from "./interviewApi.js";
import { getAuditEvents } from "./auditApi.js";
import {
  FUNNEL_STAGES,
  FUNNEL_STAGE_OF,
  rejectionBucket,
  OFFER_STATUSES,
  HIRED_STATUSES,
  AWAITING_REVIEW_STATUSES,
  TERMINAL_STATUSES,
} from "./statusCatalog.js";

const HOUR_MS = 3_600_000;
const DAY_MS = 86_400_000;

// Default operational SLA thresholds.
// NOTE: These are temporary frontend defaults, NOT administrator-configurable
// settings or environment configuration. Tenant-level, database-managed SLA configuration
// is a separate architectural requirement to be implemented on the backend.
export const DEFAULT_STALLED_REVIEW_HOURS = 48;
export const DEFAULT_DORMANT_REQ_DAYS = 14;

// Job Service lifecycle: a requisition is open for hiring while ACTIVE
// (HOLD pauses it; CLOSED and ARCHIVED end it).
export const ACTIVE_JOB_STATUSES = ["ACTIVE"];
const JOB_PAGE_SIZE = 200;
const MAX_JOB_PAGES = 25;

// Application Service status names (ApplicationStatus enum). The canonical
// status groupings live in one place — statusCatalog.js — so the Dashboard,
// Analytics and the Candidates/Requirements pages all classify identically.
const CLOSED = TERMINAL_STATUSES;
const OFFERS = OFFER_STATUSES;
const HIRED = HIRED_STATUSES;
const AWAITING_REVIEW = AWAITING_REVIEW_STATUSES;

// Re-exported so existing imports keep working; FUNNEL_STAGES now comes from
// the shared catalog ({ stage, statuses } objects).
export { FUNNEL_STAGES };
const STAGE_OF = FUNNEL_STAGE_OF;

// Sections no Java service owns yet — reported, never faked.
const NOT_MIGRATED = [
  { section: "candidates_trend", reason: "Candidate Service has no date-range count" },
  { section: "risks.pending_offers", reason: "No Offer service yet" },
  { section: "risks.overdue_feedback", reason: "Interview feedback is not migrated yet" },
];

const at = (v) => {
  if (!v) return NaN;
  const t = new Date(v).getTime();
  return Number.isFinite(t) ? t : NaN;
};

/**
 * Resolves the relevant review timestamp for an application:
 * 1. Uses updatedAt when valid.
 * 2. Otherwise falls back to createdAt.
 * 3. Returns NaN if both are invalid or missing (never falsely flagging review age).
 */
export function getApplicationReviewTimestamp(app) {
  if (!app || typeof app !== "object") return NaN;
  const updated = at(app.updatedAt);
  if (Number.isFinite(updated)) return updated;
  const created = at(app.createdAt);
  if (Number.isFinite(created)) return created;
  return NaN;
}

/**
 * Determines whether an application is currently stalled in review:
 * - Must be in AWAITING_REVIEW status ("SCREENING", "HIRING_MANAGER_REVIEW").
 * - Timestamp must be valid (if missing/invalid, does NOT falsely flag as stalled).
 * - Exact threshold: stalled when elapsed review time >= stalledHours.
 */
export function isApplicationStalled(app, now = Date.now(), stalledHours = DEFAULT_STALLED_REVIEW_HOURS) {
  if (!app || !AWAITING_REVIEW.has(app.status)) return false;
  const ts = getApplicationReviewTimestamp(app);
  if (!Number.isFinite(ts)) return false;
  return ts <= now - stalledHours * HOUR_MS;
}

/**
 * Resolves the candidate activity timestamp for an application:
 * 1. If an actual stage transition timestamp is available, use it.
 * 2. Otherwise uses latest valid createdAt / updatedAt as an activity proxy.
 * 3. Returns NaN if no valid timestamps exist.
 */
export function getApplicationActivityTimestamp(app) {
  if (!app || typeof app !== "object") return NaN;
  const transition = at(app.stageTransitionAt || app.statusChangedAt || app.transitionedAt);
  if (Number.isFinite(transition)) return transition;

  const updated = at(app.updatedAt);
  const created = at(app.createdAt);
  const hasU = Number.isFinite(updated);
  const hasC = Number.isFinite(created);
  if (hasU && hasC) return Math.max(updated, created);
  if (hasU) return updated;
  if (hasC) return created;
  return NaN;
}

/**
 * Validates whether a job is eligible for the dormant requisition warning:
 * - Strictly ACTIVE-only.
 * - Missing, null, empty, or unknown statuses must return false.
 */
export function isJobEligibleForDormantWarning(job) {
  if (!job || typeof job !== "object") return false;
  if (typeof job.status !== "string") return false;
  const st = job.status.trim().toUpperCase();
  return st === "ACTIVE";
}
const round1 = (n) => Math.round(n * 10) / 10;

export function normalizeWorkQueue(item) {
  if (!item || typeof item !== "object") return null;
  return {
    key: String(item.key || ""),
    label: String(item.label || item.key || ""),
    description: String(item.description || ""),
    blocking: Boolean(item.blocking),
    count: Number(item.count) || 0,
  };
}

/**
 * Pure: turns the service payloads into the overview shape the
 * Dashboard renders. `null` inputs mean that source could not be loaded.
 */
export function composeOverview({
  jobs,
  candidateTotal,
  applications,
  interviews = null,
  workQueues = null,
  activity = null,
  rangeDays,
  now = Date.now(),
  unavailable = [],
}) {
  const rangeStart = now - rangeDays * DAY_MS;
  const apps = applications || [];
  const count = (pred) => (applications ? apps.filter(pred).length : null);

  const offersAccepted = count((a) => HIRED.has(a.status));

  const metrics = {
    active_requirements: jobs ? jobs.length : null,
    active_requirements_trend: jobs ? jobs.filter((j) => at(j.createdAt) >= rangeStart).length : null,
    candidates: candidateTotal,
    candidates_trend: null,
    pipeline: count((a) => !CLOSED.has(a.status)),
    open_positions: jobs ? jobs.reduce((sum, j) => sum + (Number(j.numberOfPositions) || 0), 0) : null,
    interviews: interviews ? interviews.length : null,
    offers: count((a) => OFFERS.has(a.status)),
    offers_accepted: offersAccepted,
    // Needs both sources: a failed applications load must not read as 0%.
    hiring_rate:
      offersAccepted === null || candidateTotal === null
        ? null
        : candidateTotal > 0
        ? round1((offersAccepted / candidateTotal) * 100)
        : 0,
  };

  // Funnel: every status lands in a stage, a rejection bucket, or "paused".
  const stages = Object.fromEntries(FUNNEL_STAGES.map(({ stage }) => [stage, 0]));
  const rejections = {
    "SCREENING REJECTED": 0,
    "L1 REJECTED": 0,
    "L2 REJECTED": 0,
    "OTHER REJECTIONS": 0,
  };
  let paused = 0;
  for (const a of apps) {
    const stage = STAGE_OF.get(a.status);
    const rejected = stage ? null : rejectionBucket(a.status);
    if (stage) stages[stage] += 1;
    else if (rejected) rejections[rejected] += 1;
    else paused += 1;
  }
  if (paused) stages["Paused / Rescheduled"] = paused;

  const risks = [];
  if (applications) {
    const stalled = apps.filter((a) => isApplicationStalled(a, now, DEFAULT_STALLED_REVIEW_HOURS)).length;
    if (stalled) {
      risks.push({
        type: "stalled_review",
        label: `${stalled} applications waiting for review > ${DEFAULT_STALLED_REVIEW_HOURS}h`,
        urgency: "danger",
        link: "/candidates",
      });
    }
  }
  if (jobs && applications) {
    const recentActivityByJob = new Set(
      apps
        .filter((a) => {
          const ts = getApplicationActivityTimestamp(a);
          return Number.isFinite(ts) && ts >= now - DEFAULT_DORMANT_REQ_DAYS * DAY_MS;
        })
        .map((a) => String(a.jobId))
    );
    const noActivity = jobs.filter(
      (j) =>
        isJobEligibleForDormantWarning(j) &&
        Number.isFinite(at(j.createdAt)) &&
        at(j.createdAt) <= now - DEFAULT_DORMANT_REQ_DAYS * DAY_MS &&
        !recentActivityByJob.has(String(j.id))
    ).length;
    if (noActivity) {
      risks.push({
        type: "no_movement",
        label: `${noActivity} requirements have no candidate activity`,
        urgency: "warning",
        link: "/requirements",
      });
    }
  }

  // Last six calendar months, stepping back 30 days at a time like the legacy
  // service. This is APPLICATIONS created per month, not candidate
  // registrations (Candidate Service has no date-range count); hires are
  // applications now in a hired status, dated by their last status change.
  const months = [];
  for (let i = 5; i >= 0; i -= 1) {
    const d = new Date(now - i * 30 * DAY_MS);
    const start = new Date(d.getFullYear(), d.getMonth(), 1).getTime();
    const end = new Date(d.getFullYear(), d.getMonth() + 1, 1).getTime();
    months.push({ label: d.toLocaleString("en-US", { month: "short" }), start, end });
  }
  const inMonth = (t, m) => t >= m.start && t < m.end;
  const trends = {
    labels: months.map((m) => m.label),
    candidates: months.map((m) => apps.filter((a) => inMonth(at(a.createdAt), m)).length),
    hires: months.map(
      (m) => apps.filter((a) => HIRED.has(a.status) && inMonth(at(a.updatedAt), m)).length
    ),
  };

  return {
    metrics,
    work_queue: Array.isArray(workQueues)
      ? workQueues.map(normalizeWorkQueue).filter(Boolean)
      : [],
    risks,
    pipeline: { stages, rejections },
    interviews: interviews || [],
    activity: activity || [],
    trends,
    unavailable: [...NOT_MIGRATED, ...unavailable],
  };
}

async function fetchActiveJobs() {
  const jobs = [];
  for (const status of ACTIVE_JOB_STATUSES) {
    for (let page = 1; page <= MAX_JOB_PAGES; page += 1) {
      const r = await api.get(`/jobs?status=${status}&size=${JOB_PAGE_SIZE}&page=${page}`);
      const data = r.data || {};
      jobs.push(...(data.items || []));
      if (page >= (data.pages || 0)) break;
    }
  }
  return jobs;
}

async function fetchCandidateTotal() {
  const r = await api.get("/candidates/search?size=1&page=1");
  return r.data?.total ?? 0;
}

async function fetchApplications() {
  const r = await api.get("/applications");
  return r.data || [];
}

export async function fetchRecentActivity() {
  try {
    const events = await getAuditEvents({ limit: 10, offset: 0 });
    return (events || []).map((e) => ({
      id: e.id || e.eventId,
      actor_name: e.actorName || e.actor_name || "System",
      action: e.action || "",
      detail: e.detail || "",
      new_value: e.newValue || e.new_value || "",
      created_at: e.occurredAt || e.occurred_at || e.ingestedAt || e.ingested_at || "",
    }));
  } catch (err) {
    return [];
  }
}

export async function fetchWorkQueues() {
  const r = await api.get("/applications/queues");
  const list = Array.isArray(r?.data) ? r.data : (Array.isArray(r) ? r : []);
  return list.map(normalizeWorkQueue).filter(Boolean);
}

/**
 * Loads the overview. Each source is independent: one failing service marks
 * its sections unavailable instead of failing the whole dashboard.
 */
export async function loadDashboardOverview(rangeDays) {
  const [jobs, candidateTotal, applications, interviews, workQueues, activity] = await Promise.allSettled([
    fetchActiveJobs(),
    fetchCandidateTotal(),
    fetchApplications(),
    loadUpcomingInterviews(),
    fetchWorkQueues(),
    fetchRecentActivity(),
  ]);

  const unavailable = [];
  const value = (result, section) => {
    if (result.status === "fulfilled") return result.value;
    unavailable.push({ section, reason: result.reason?.message || "Request failed" });
    return null;
  };

  const loadedJobs = value(jobs, "jobs");
  const overview = composeOverview({
    jobs: loadedJobs,
    candidateTotal: value(candidateTotal, "candidates"),
    applications: value(applications, "applications"),
    interviews: value(interviews, "interviews"),
    workQueues: value(workQueues, "work_queue"),
    activity: value(activity, "activity"),
    rangeDays: Number(rangeDays) || 30,
    unavailable,
  });

  return {
    ...overview,
    recent_jobs: loadedJobs || [],
  };
}
