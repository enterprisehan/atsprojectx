// P0-2 regression tests: the Dashboard must never substitute invented numbers for
// real (zero / missing / null) API data, and the "Hiring at a Glance" donut must be
// derived from actual job records rather than fixed arc percentages.
import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import Dashboard from "../Dashboard.jsx";
import * as dashboardOverviewModule from "../../lib/dashboardOverview.js";
import * as authContextModule from "../../state/AuthContext.jsx";

vi.mock("react-router-dom", async () => {
  const actual = await vi.importActual("react-router-dom");
  return { ...actual, useNavigate: () => vi.fn() };
});

const adminAuth = {
  user: { name: "Admin User", username: "admin@example.com", email: "admin@example.com", user_type: "SYSTEM_ADMIN" },
  role: "SYSTEM_ADMIN",
  roleLabel: "System Administrator",
  isManagement: true,
  isAuthed: true,
  booting: false,
  has: (perm) => ["job.manage", "interview.schedule"].includes(perm),
};

function overview(overrides = {}) {
  return {
    metrics: {
      active_requirements: 4,
      candidates: 20,
      pipeline: 10,
      open_positions: 6,
      interviews: 6,
      offers: 2,
      offers_accepted: 3,
      hiring_rate: 15,
      ...(overrides.metrics || {}),
    },
    work_queue: overrides.work_queue ?? [
      { key: "feedback_pending", label: "Feedback to Finalise", description: "", blocking: true, count: 4 },
    ],
    risks: [],
    pipeline: { stages: {}, rejections: {} },
    interviews: [],
    activity: [],
    trends: { labels: [], candidates: [], hires: [] },
    recent_jobs: overrides.recent_jobs ?? [
      { id: "j1", title: "Backend Engineer", employmentType: "FULL_TIME", numberOfPositions: 2, status: "ACTIVE" },
      { id: "j2", title: "Data Annotator", employmentType: "FREELANCER", numberOfPositions: 5, status: "ACTIVE" },
      { id: "j3", title: "QA Contractor", employmentType: "CONTRACT", numberOfPositions: 1, status: "ACTIVE" },
      { id: "j4", title: "Platform Engineer", employmentType: "FULL_TIME", numberOfPositions: 1, status: "ACTIVE" },
    ],
    unavailable: overrides.unavailable ?? [],
  };
}

function renderDashboard() {
  return render(
    <MemoryRouter>
      <Dashboard />
    </MemoryRouter>
  );
}

const FABRICATED = ["12", "18"];

beforeEach(() => {
  vi.restoreAllMocks();
  vi.spyOn(authContextModule, "useAuth").mockReturnValue(adminAuth);
});

describe("Dashboard — no fabricated metrics (P0-2)", () => {
  it("shows real positive values from the API", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(overview());
    renderDashboard();

    expect(await screen.findByTestId("glance-interviews-scheduled")).toHaveTextContent(/^6$/);
    expect(screen.getByTestId("glance-pending-eval")).toHaveTextContent(/^4$/);
    expect(screen.getByTestId("glance-hired")).toHaveTextContent(/^3 Hired$/);
  });

  it("keeps a genuine zero as zero (never replaced by 12 / 5 / 18)", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(
      overview({
        metrics: { interviews: 0, offers_accepted: 0 },
        work_queue: [{ key: "feedback_pending", label: "Feedback", description: "", blocking: true, count: 0 }],
      })
    );
    renderDashboard();

    const scheduled = await screen.findByTestId("glance-interviews-scheduled");
    expect(scheduled).toHaveTextContent(/^0$/);
    expect(screen.getByTestId("glance-pending-eval")).toHaveTextContent(/^0$/);
    expect(screen.getByTestId("glance-hired")).toHaveTextContent(/^0 Hired$/);
    for (const v of FABRICATED) {
      expect(scheduled).not.toHaveTextContent(v);
      expect(screen.getByTestId("glance-hired")).not.toHaveTextContent(v);
    }
  });

  it("shows an explicit unavailable marker for missing / null values", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(
      overview({ metrics: { interviews: null, offers_accepted: undefined }, work_queue: [] })
    );
    renderDashboard();

    expect(await screen.findByTestId("glance-interviews-scheduled")).toHaveTextContent(/^—$/);
    expect(screen.getByTestId("glance-pending-eval")).toHaveTextContent(/^—$/);
    expect(screen.getByTestId("glance-hired")).toHaveTextContent(/^— Hired$/);
  });

  it("does not invent a reschedule count when no such work queue exists", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(overview());
    renderDashboard();

    expect(await screen.findByTestId("glance-reschedule")).toHaveTextContent(/^—$/);
  });

  it("shows a reschedule count only when the API actually returns such a queue", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(
      overview({
        work_queue: [{ key: "interview_reschedule", label: "Reschedule", description: "", blocking: false, count: 2 }],
      })
    );
    renderDashboard();

    expect(await screen.findByTestId("glance-reschedule")).toHaveTextContent(/^2$/);
  });

  it("marks work-queue tiles unavailable when the work-queue source failed", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(
      overview({ work_queue: [], unavailable: [{ section: "work_queue", reason: "timeout" }] })
    );
    renderDashboard();

    expect(await screen.findByTestId("glance-pending-eval")).toHaveTextContent(/^—$/);
    expect(screen.getByTestId("glance-reschedule")).toHaveTextContent(/^—$/);
  });

  it("derives donut arcs from actual job records (proportions sum to 100%)", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(overview());
    renderDashboard();

    await screen.findByTestId("glance-hired");
    const segments = screen.getAllByTestId("donut-segment");
    const byLabel = Object.fromEntries(
      segments.map((s) => [s.getAttribute("data-label"), parseFloat(s.getAttribute("stroke-dasharray"))])
    );
    // 2 Full-time, 1 Contract, 1 Freelancer, 0 Internship (no segment for zero).
    expect(byLabel).toEqual({ "Full-time": 50, Contract: 25, Freelancer: 25 });
    const total = Object.values(byLabel).reduce((a, b) => a + b, 0);
    expect(total).toBeCloseTo(100, 5);
    // No legacy fixed arcs.
    for (const s of segments) {
      expect(["44, 100", "22, 100", "11, 100"]).not.toContain(s.getAttribute("stroke-dasharray"));
    }
    expect(screen.getByText("2 (50%)")).toBeInTheDocument();
    expect(screen.getByText("0 (0%)")).toBeInTheDocument();
  });

  it("renders no donut segments (and no NaN) for an empty / zero-total dataset", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(overview({ recent_jobs: [] }));
    const { container } = renderDashboard();

    await screen.findByTestId("glance-hired");
    expect(screen.queryAllByTestId("donut-segment")).toHaveLength(0);
    expect(screen.getAllByText("0 (0%)")).toHaveLength(4);
    expect(container.innerHTML).not.toMatch(/NaN/);
  });

  it("shows the employment legend as unavailable (not as factual zeros) when jobs failed to load", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(
      overview({ recent_jobs: [], unavailable: [{ section: "jobs", reason: "timeout" }] })
    );
    renderDashboard();

    await screen.findByTestId("glance-hired");
    expect(screen.queryAllByTestId("donut-segment")).toHaveLength(0);
    expect(screen.queryByText("0 (0%)")).not.toBeInTheDocument();
  });

  it("shows a requirement's real position count and '—' when it is missing (never a default of 1)", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(
      overview({
        recent_jobs: [
          { id: "j1", title: "Backend Engineer", employmentType: "FULL_TIME", numberOfPositions: 7, status: "ACTIVE" },
          { id: "j2", title: "Unknown Headcount Role", employmentType: "FULL_TIME", status: "ACTIVE" },
        ],
      })
    );
    renderDashboard();

    const realRow = (await screen.findByText("Backend Engineer")).closest("tr");
    expect(realRow).toHaveTextContent("7");
    const missingRow = screen.getByText("Unknown Headcount Role").closest("tr");
    const cells = Array.from(missingRow.querySelectorAll("td")).map((td) => td.textContent.trim());
    expect(cells).toContain("—");
    expect(cells).not.toContain("1");
  });

  it("shows the loading state (no metric tiles) while the overview is pending", () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockReturnValue(new Promise(() => {}));
    const { container } = renderDashboard();

    expect(container.querySelector(".animate-pulse")).toBeTruthy();
    expect(screen.queryByTestId("glance-interviews-scheduled")).not.toBeInTheDocument();
  });

  it("shows the API failure state instead of any metrics", async () => {
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockRejectedValue(new Error("Gateway unavailable"));
    renderDashboard();

    expect(await screen.findByText(/Gateway unavailable/i)).toBeInTheDocument();
    expect(screen.queryByTestId("glance-hired")).not.toBeInTheDocument();
  });

  it("keeps the existing data loading unchanged (one load for the default 30-day range)", async () => {
    const load = vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(overview());
    renderDashboard();

    await screen.findByTestId("glance-hired");
    await waitFor(() => expect(load).toHaveBeenCalledWith(30));
  });
});
