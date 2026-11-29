import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
vi.mock("./api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a) },
}));

vi.mock("./interviewApi.js", () => ({
  loadUpcomingInterviews: vi.fn().mockResolvedValue([]),
}));

vi.mock("./auditApi.js", () => ({
  getAuditEvents: vi.fn().mockResolvedValue([]),
}));

import {
  composeOverview,
  fetchRecentActivity,
  fetchWorkQueues,
  loadDashboardOverview,
  normalizeWorkQueue,
  getApplicationReviewTimestamp,
  isApplicationStalled,
  getApplicationActivityTimestamp,
  isJobEligibleForDormantWarning,
  DEFAULT_STALLED_REVIEW_HOURS,
  DEFAULT_DORMANT_REQ_DAYS,
} from "./dashboardOverview.js";

const NOW = Date.UTC(2026, 8, 30);
const daysAgo = (n) => new Date(NOW - n * 86_400_000).toISOString();

const jobs = [
  { id: "j1", status: "ACTIVE", numberOfPositions: 3, createdAt: daysAgo(5) },
  { id: "j2", status: "ACTIVE", numberOfPositions: 2, createdAt: daysAgo(40) },
];

const applications = [
  { jobId: "j1", status: "SCREENING", createdAt: daysAgo(3), updatedAt: daysAgo(3) },
  { jobId: "j1", status: "L1_SELECTED", createdAt: daysAgo(2), updatedAt: daysAgo(1) },
  { jobId: "j1", status: "OFFER_ACCEPTED", createdAt: daysAgo(10), updatedAt: daysAgo(1) },
  { jobId: "j1", status: "L2_REJECTED", createdAt: daysAgo(20), updatedAt: daysAgo(9) },
  { jobId: "j1", status: "HOLD", createdAt: daysAgo(20), updatedAt: daysAgo(9) },
];

const compose = (overrides = {}) =>
  composeOverview({ jobs, candidateTotal: 10, applications, rangeDays: 30, now: NOW, ...overrides });

beforeEach(() => {
  get.mockReset();
});

describe("normalizeWorkQueue", () => {
  it("normalizes a Java QueueSummaryResponse object", () => {
    const javaItem = {
      key: "screening",
      label: "Pending Screening",
      description: "New applications waiting on a recruiter's screening decision.",
      blocking: true,
      count: 5,
    };
    expect(normalizeWorkQueue(javaItem)).toEqual({
      key: "screening",
      label: "Pending Screening",
      description: "New applications waiting on a recruiter's screening decision.",
      blocking: true,
      count: 5,
    });
  });

  it("handles coerced types and defaults", () => {
    expect(
      normalizeWorkQueue({
        key: "feedback",
        blocking: 1,
        count: "12",
      })
    ).toEqual({
      key: "feedback",
      label: "feedback",
      description: "",
      blocking: true,
      count: 12,
    });
  });

  it("returns null for non-objects or null", () => {
    expect(normalizeWorkQueue(null)).toBeNull();
    expect(normalizeWorkQueue("not an object")).toBeNull();
  });
});

describe("composeOverview", () => {
  it("calculates metrics from the owning services' data", () => {
    expect(compose().metrics).toEqual({
      active_requirements: 2,
      active_requirements_trend: 1,
      candidates: 10,
      candidates_trend: null,
      pipeline: 2, // SCREENING, L1_SELECTED — the rest are closed
      open_positions: 5,
      interviews: null,
      offers: 1,
      offers_accepted: 1,
      hiring_rate: 10,
    });
  });

  it("maps statuses to funnel stages", () => {
    const { stages } = compose({
      applications: [
        { status: "SCREENING" },
        { status: "SCREENING_SELECTED" },
        { status: "HIRING_MANAGER_REVIEW" },
        { status: "L1_FEEDBACK" },
        { status: "L2_SCHEDULE" },
        { status: "NEGOTIATION" },
        { status: "RATE_CARD_SENT" },
        { status: "OFFER_ACCEPTED" },
        { status: "MOVED_TO_HRMS" },
      ],
    }).pipeline;

    expect(stages).toEqual({
      Applications: 1,
      Screening: 1,
      "Hiring Manager Review": 1,
      "L1 Interview": 1,
      "L2 Interview": 1,
      "HR / Managerial": 1,
      Selected: 1,
      Offer: 1,
      Joined: 1,
    });
  });

  it("maps rejected statuses to rejection buckets", () => {
    const { rejections } = compose({
      applications: [
        { status: "SCREEN_REJECTED" },
        { status: "L1_REJECTED" },
        { status: "L2_REJECTED" },
        { status: "OFFER_REJECTED" },
        { status: "OFFER_DECLINED" },
        { status: "JD_DECLINED" },
        { status: "NO_SHOW" },
        { status: "CANDIDATE_NO_SHOW" },
        { status: "DROP" },
        { status: "DUPLICATE" },
      ],
    }).pipeline;

    expect(rejections).toEqual({
      "SCREENING REJECTED": 1,
      "L1 REJECTED": 1,
      "L2 REJECTED": 1,
      "OTHER REJECTIONS": 7,
    });
  });

  it("counts unmapped statuses as paused", () => {
    const { stages } = compose({
      applications: [
        { status: "HOLD" },
        { status: "CANDIDATE_HOLD" },
        { status: "PANEL_RESCHEDULE" },
        { status: "JD_SHARED" },
      ],
    }).pipeline;

    expect(stages["Paused / Rescheduled"]).toBe(4);
  });

  it("omits the paused stage when nothing is paused", () => {
    const { stages } = compose({ applications: [{ status: "SCREENING" }] }).pipeline;
    expect(stages).not.toHaveProperty("Paused / Rescheduled");
  });

  it("flags published requirements with no recent movement", () => {
    const risk = compose().risks.find((r) => r.type === "no_movement");
    expect(risk).toEqual({
      type: "no_movement",
      label: "1 requirements have no candidate activity",
      urgency: "warning",
      link: "/requirements",
    });
  });

  it("flags applications waiting for review longer than 48h", () => {
    const risk = compose().risks.find((r) => r.type === "stalled_review");
    expect(risk).toEqual({
      type: "stalled_review",
      label: "1 applications waiting for review > 48h",
      urgency: "danger",
      link: "/candidates",
    });
  });

  it("returns six monthly trend points of applications created and hires", () => {
    const { trends } = compose();
    expect(trends.labels).toHaveLength(6);
    expect(trends.candidates).toHaveLength(6);
    expect(trends.hires).toHaveLength(6);
    expect(trends.candidates.reduce((a, b) => a + b, 0)).toBe(applications.length);
    expect(trends.hires.reduce((a, b) => a + b, 0)).toBe(1);
  });

  it("returns the full shape with empty data", () => {
    const o = compose({ jobs: [], candidateTotal: 0, applications: [], rangeDays: 7 });

    expect(Object.keys(o).sort()).toEqual(
      ["activity", "interviews", "metrics", "pipeline", "risks", "trends", "unavailable", "work_queue"]
    );
    expect(o.metrics).toMatchObject({
      active_requirements: 0,
      candidates: 0,
      pipeline: 0,
      open_positions: 0,
      hiring_rate: 0,
    });
    expect(o.risks).toEqual([]);
    expect(o.work_queue).toEqual([]);
    expect(o.interviews).toEqual([]);
    expect(o.activity).toEqual([]);
    expect(o.trends.candidates).toEqual([0, 0, 0, 0, 0, 0]);
  });

  it("lists sections that have no Java owner yet as unavailable (work_queue and activity are now migrated)", () => {
    expect(compose().unavailable).toEqual([
      { section: "candidates_trend", reason: "Candidate Service has no date-range count" },
      { section: "risks.pending_offers", reason: "No Offer service yet" },
      { section: "risks.overdue_feedback", reason: "Interview feedback is not migrated yet" },
    ]);
  });

  it("populates activity when activity list is provided", () => {
    const activity = [
      { id: 1, action: "JOB_CREATED", actor_name: "Recruiter One", detail: "Requisition created" },
    ];
    const o = compose({ activity });
    expect(o.activity).toHaveLength(1);
    expect(o.activity[0].action).toBe("JOB_CREATED");
  });

  it("populates work_queue when workQueues are provided", () => {
    const workQueues = [
      { key: "screening", label: "Pending Screening", description: "Desc", blocking: true, count: 3 },
      { key: "offers", label: "Offers Outstanding", description: "Desc 2", blocking: false, count: 1 },
    ];
    const o = compose({ workQueues });
    expect(o.work_queue).toHaveLength(2);
    expect(o.work_queue[0]).toEqual({
      key: "screening",
      label: "Pending Screening",
      description: "Desc",
      blocking: true,
      count: 3,
    });
    expect(o.work_queue[1].blocking).toBe(false);
  });

  it("uses Interview Service's upcoming interviews for the list and the metric", () => {
    const interviews = [
      { id: "iv-1", start_date: "2026-09-30", start_time: "10:00", candidate: "Priya S", subject: "L1" },
      { id: "iv-2", start_date: "2026-10-02", start_time: "15:30", candidate: "Arun K", subject: "HR" },
    ];
    const o = compose({ interviews });

    expect(o.interviews).toEqual(interviews);
    expect(o.metrics.interviews).toBe(2);
    expect(o.unavailable.map((u) => u.section)).not.toContain("interviews");
  });

  it("keeps the interview metric null (not zero) when interviews could not be loaded", () => {
    const o = compose({
      interviews: null,
      unavailable: [{ section: "interviews", reason: "Request failed (503)" }],
    });

    expect(o.metrics.interviews).toBeNull();
    expect(o.interviews).toEqual([]);
    expect(o.unavailable).toContainEqual({ section: "interviews", reason: "Request failed (503)" });
  });

  it("represents failed sources as null and unavailable, never as zero", () => {
    const o = compose({
      jobs: null,
      candidateTotal: null,
      applications: null,
      unavailable: [
        { section: "jobs", reason: "Request failed (503)" },
        { section: "candidates", reason: "Request failed (500)" },
        { section: "applications", reason: "Network error" },
        { section: "work_queue", reason: "Request failed (500)" },
      ],
    });

    expect(o.metrics).toEqual({
      active_requirements: null,
      active_requirements_trend: null,
      candidates: null,
      candidates_trend: null,
      pipeline: null,
      open_positions: null,
      interviews: null,
      offers: null,
      offers_accepted: null,
      hiring_rate: null,
    });
    expect(o.risks).toEqual([]);
    expect(o.unavailable.map((u) => u.section)).toEqual(
      expect.arrayContaining(["jobs", "candidates", "applications", "work_queue"])
    );
  });

  it("keeps hiring rate null when only the candidate total failed", () => {
    expect(compose({ candidateTotal: null }).metrics.hiring_rate).toBeNull();
  });
});

describe("fetchWorkQueues & loadDashboardOverview integration", () => {
  it("fetches work queues from /applications/queues, never /candidates/queues", async () => {
    get.mockResolvedValueOnce({
      status: "success",
      data: [
        {
          key: "screening",
          label: "Pending Screening",
          description: "Screening queue",
          blocking: true,
          count: 4,
        },
      ],
    });

    const queues = await fetchWorkQueues();

    expect(get).toHaveBeenCalledWith("/applications/queues");
    expect(get.mock.calls.some(([url]) => url.startsWith("/candidates/queues"))).toBe(false);
    expect(queues).toEqual([
      {
        key: "screening",
        label: "Pending Screening",
        description: "Screening queue",
        blocking: true,
        count: 4,
      },
    ]);
  });

  it("loadDashboardOverview successfully loads and integrates work queues into dashboard", async () => {
    get.mockImplementation((path) => {
      if (path.startsWith("/jobs?")) return Promise.resolve({ data: { items: [], pages: 1 } });
      if (path.startsWith("/candidates/search?")) return Promise.resolve({ data: { total: 5 } });
      if (path === "/applications") return Promise.resolve({ data: [] });
      if (path === "/applications/queues") {
        return Promise.resolve({
          status: "success",
          data: [
            { key: "screening", label: "Screening", description: "Desc", blocking: true, count: 2 },
          ],
        });
      }
      return Promise.reject(new Error(`unexpected ${path}`));
    });

    const overview = await loadDashboardOverview(30);

    expect(overview.work_queue).toEqual([
      { key: "screening", label: "Screening", description: "Desc", blocking: true, count: 2 },
    ]);
    expect(overview.unavailable.map((u) => u.section)).not.toContain("work_queue");
  });

  it("loadDashboardOverview handles work queue failure gracefully without failing dashboard", async () => {
    get.mockImplementation((path) => {
      if (path.startsWith("/jobs?")) return Promise.resolve({ data: { items: [], pages: 1 } });
      if (path.startsWith("/candidates/search?")) return Promise.resolve({ data: { total: 5 } });
      if (path === "/applications") return Promise.resolve({ data: [] });
      if (path === "/applications/queues") {
        return Promise.reject(new Error("Network error"));
      }
      return Promise.reject(new Error(`unexpected ${path}`));
    });

    const overview = await loadDashboardOverview(30);

    expect(overview.work_queue).toEqual([]);
    expect(overview.unavailable).toContainEqual({
      section: "work_queue",
      reason: "Network error",
    });
  });

  it("loadDashboardOverview handles empty work queue response", async () => {
    get.mockImplementation((path) => {
      if (path.startsWith("/jobs?")) return Promise.resolve({ data: { items: [], pages: 1 } });
      if (path.startsWith("/candidates/search?")) return Promise.resolve({ data: { total: 5 } });
      if (path === "/applications") return Promise.resolve({ data: [] });
      if (path === "/applications/queues") {
        return Promise.resolve({ status: "success", data: [] });
      }
      return Promise.reject(new Error(`unexpected ${path}`));
    });

    const overview = await loadDashboardOverview(30);

    expect(overview.work_queue).toEqual([]);
    expect(overview.unavailable.map((u) => u.section)).not.toContain("work_queue");
  });
});

describe("SLA risk boundary calculations and timestamp handling", () => {
  it("does not flag review as stalled at 47h 59m (below 48h threshold)", () => {
    const app = {
      status: "SCREENING",
      updatedAt: new Date(NOW - (48 * 3600000 - 60000)).toISOString(),
    };
    expect(isApplicationStalled(app, NOW, 48)).toBe(false);
  });

  it("flags review as stalled at exactly 48h (boundary threshold)", () => {
    const app = {
      status: "SCREENING",
      updatedAt: new Date(NOW - 48 * 3600000).toISOString(),
    };
    expect(isApplicationStalled(app, NOW, 48)).toBe(true);
  });

  it("flags review as stalled at 48h 1m (exceeds 48h threshold)", () => {
    const app = {
      status: "HIRING_MANAGER_REVIEW",
      updatedAt: new Date(NOW - (48 * 3600000 + 60000)).toISOString(),
    };
    expect(isApplicationStalled(app, NOW, 48)).toBe(true);
  });

  it("falls back to createdAt when updatedAt is null and respects 48h threshold", () => {
    const recent = {
      status: "SCREENING",
      updatedAt: null,
      createdAt: new Date(NOW - 24 * 3600000).toISOString(),
    };
    expect(isApplicationStalled(recent, NOW, 48)).toBe(false);

    const stalled = {
      status: "SCREENING",
      updatedAt: null,
      createdAt: new Date(NOW - 49 * 3600000).toISOString(),
    };
    expect(isApplicationStalled(stalled, NOW, 48)).toBe(true);
  });

  it("uses updatedAt when createdAt is missing", () => {
    const app = {
      status: "SCREENING",
      updatedAt: new Date(NOW - 50 * 3600000).toISOString(),
    };
    expect(isApplicationStalled(app, NOW, 48)).toBe(true);
  });

  it("never falsely classifies application as stalled when timestamps are invalid or missing", () => {
    expect(isApplicationStalled({ status: "SCREENING", updatedAt: null, createdAt: null }, NOW, 48)).toBe(false);
    expect(isApplicationStalled({ status: "SCREENING", updatedAt: "invalid-date", createdAt: "invalid-date" }, NOW, 48)).toBe(false);
    expect(isApplicationStalled({ status: "SCREENING" }, NOW, 48)).toBe(false);
    expect(isApplicationStalled(null, NOW, 48)).toBe(false);
  });

  it("does not flag applications in non-review stages even if old", () => {
    const oldNonReview = {
      status: "OFFER_ACCEPTED",
      updatedAt: new Date(NOW - 100 * 3600000).toISOString(),
    };
    expect(isApplicationStalled(oldNonReview, NOW, 48)).toBe(false);
  });
});

describe("isJobEligibleForDormantWarning", () => {
  it("returns true strictly for ACTIVE status (case-insensitive and trimmed)", () => {
    expect(isJobEligibleForDormantWarning({ status: "ACTIVE" })).toBe(true);
    expect(isJobEligibleForDormantWarning({ status: "active" })).toBe(true);
    expect(isJobEligibleForDormantWarning({ status: "Active" })).toBe(true);
    expect(isJobEligibleForDormantWarning({ status: "  ACTIVE  " })).toBe(true);
    expect(isJobEligibleForDormantWarning({ status: "  active  " })).toBe(true);
  });

  it("returns false for explicit non-active lifecycle statuses", () => {
    expect(isJobEligibleForDormantWarning({ status: "DRAFT" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "CLOSED" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "CANCELLED" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "ARCHIVED" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "HOLD" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "draft" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "closed" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "cancelled" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "archived" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "hold" })).toBe(false);
  });

  it("returns false for unknown, unexpected, or non-hiring statuses", () => {
    expect(isJobEligibleForDormantWarning({ status: "UNKNOWN" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "PENDING" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "IN_REVIEW" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "COMPLETED" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "INACTIVE" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "ACTIVE_PENDING" })).toBe(false);
  });

  it("returns false for missing, undefined, null, empty, or whitespace status", () => {
    expect(isJobEligibleForDormantWarning({})).toBe(false);
    expect(isJobEligibleForDormantWarning({ id: "j1" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: undefined })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: null })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "" })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: "   " })).toBe(false);
  });

  it("returns false for non-string status types", () => {
    expect(isJobEligibleForDormantWarning({ status: 123 })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: true })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: false })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: {} })).toBe(false);
    expect(isJobEligibleForDormantWarning({ status: ["ACTIVE"] })).toBe(false);
  });

  it("returns false for null, undefined, or non-object jobs", () => {
    expect(isJobEligibleForDormantWarning(null)).toBe(false);
    expect(isJobEligibleForDormantWarning(undefined)).toBe(false);
    expect(isJobEligibleForDormantWarning("ACTIVE")).toBe(false);
    expect(isJobEligibleForDormantWarning(123)).toBe(false);
    expect(isJobEligibleForDormantWarning(true)).toBe(false);
  });
});

describe("Dormant requirement filtering and candidate activity proxy", () => {
  it("only flags ACTIVE requirements and excludes DRAFT, CLOSED, CANCELLED, ARCHIVED, and HOLD", () => {
    const testJobs = [
      { id: "j_active", status: "ACTIVE", createdAt: daysAgo(20) },
      { id: "j_draft", status: "DRAFT", createdAt: daysAgo(20) },
      { id: "j_closed", status: "CLOSED", createdAt: daysAgo(20) },
      { id: "j_cancelled", status: "CANCELLED", createdAt: daysAgo(20) },
      { id: "j_archived", status: "ARCHIVED", createdAt: daysAgo(20) },
      { id: "j_hold", status: "HOLD", createdAt: daysAgo(20) },
    ];
    const o = composeOverview({ jobs: testJobs, candidateTotal: 0, applications: [], rangeDays: 30, now: NOW });
    const risk = o.risks.find((r) => r.type === "no_movement");
    expect(risk).toBeDefined();
    expect(risk.label).toBe("1 requirements have no candidate activity");
  });

  it("excludes missing, null, empty, and unknown statuses from dormant warning risk", () => {
    const testJobs = [
      { id: "j_active", status: "ACTIVE", createdAt: daysAgo(20) },
      { id: "j_missing", createdAt: daysAgo(20) },
      { id: "j_null", status: null, createdAt: daysAgo(20) },
      { id: "j_undefined", status: undefined, createdAt: daysAgo(20) },
      { id: "j_empty", status: "", createdAt: daysAgo(20) },
      { id: "j_whitespace", status: "   ", createdAt: daysAgo(20) },
      { id: "j_unknown", status: "UNKNOWN_STATUS", createdAt: daysAgo(20) },
      { id: "j_pending", status: "PENDING", createdAt: daysAgo(20) },
    ];
    const o = composeOverview({ jobs: testJobs, candidateTotal: 0, applications: [], rangeDays: 30, now: NOW });
    const risk = o.risks.find((r) => r.type === "no_movement");
    expect(risk).toBeDefined();
    expect(risk.label).toBe("1 requirements have no candidate activity");
  });

  it("uses latest valid updatedAt as candidate activity proxy preventing dormancy", () => {
    const testJobs = [
      { id: "j_active", status: "ACTIVE", createdAt: daysAgo(25) },
    ];
    // Candidate applied 25 days ago, but application was updated (activity proxy) 2 days ago
    const testApps = [
      { jobId: "j_active", status: "L1_SELECTED", createdAt: daysAgo(25), updatedAt: daysAgo(2) },
    ];
    const o = composeOverview({ jobs: testJobs, candidateTotal: 1, applications: testApps, rangeDays: 30, now: NOW });
    const risk = o.risks.find((r) => r.type === "no_movement");
    expect(risk).toBeUndefined();
  });

  it("prefers actual stage transition timestamp when present over generic timestamps", () => {
    const appWithTransition = {
      stageTransitionAt: daysAgo(1),
      updatedAt: daysAgo(20),
      createdAt: daysAgo(30),
    };
    expect(getApplicationActivityTimestamp(appWithTransition)).toBe(new Date(daysAgo(1)).getTime());
  });
});
