// P0-3 regression tests: Analytics must only show values traceable to the real
// Job / Application / Recruiter / Interview records loaded by loadAnalyticsOverview(),
// and show honest empty/unavailable states instead of fabricated names, trends or charts.
import React from "react";
import { render, screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
vi.mock("../lib/api.js", () => ({
  api: { get: (...a) => get(...a) },
  unwrap: (r) => (r && r.data !== undefined ? r.data : r),
}));

import Analytics from "./Analytics.jsx";
import * as analyticsOverviewModule from "../lib/analyticsOverview.js";
import { loadAnalyticsOverview } from "../lib/analyticsOverview.js";

const FABRICATED_NAMES = ["Priya Sharma", "Rohan Kumar", "Sneha Kulkarni"];
const FABRICATED_TRENDS = [/vs last period/i, /candidate inflow/i, /\+11%/, /\+29%/, /\+12%/, /\+22%/];
const FABRICATED_MONTHS = [/Aug \(\d+d\)/, /Sep \(\d+d\)/, /Oct \(\d+d\)/, /Nov \(\d+d\)/];

function mockApi({ jobs = [], apps = [], recruiters = [], interviews = [] } = {}) {
  get.mockImplementation((url) => {
    if (url.startsWith("/jobs")) return Promise.resolve({ status: "success", data: { items: jobs } });
    if (url.startsWith("/applications")) return Promise.resolve({ status: "success", data: apps });
    if (url.startsWith("/users/recruiter-options")) return Promise.resolve({ options: recruiters });
    if (url.startsWith("/interviews")) return Promise.resolve({ status: "success", data: interviews });
    return Promise.resolve({ data: null });
  });
}

const JOBS = [
  { id: "job-1", client: "Acme", status: "ACTIVE", numberOfPositions: 5, employmentType: "FULL_TIME" },
  { id: "job-2", client: "Globex", status: "ACTIVE", numberOfPositions: 3, employmentType: "FULL_TIME" },
  { id: "job-3", client: "Initech", status: "CLOSED", numberOfPositions: 2, employmentType: "FREELANCER" },
];

const APPS = [
  { id: "a1", jobId: "job-1", recruiter: "Test Recruiter A", recruiterUserId: 1, status: "SCREENING" },
  { id: "a2", jobId: "job-1", recruiter: "Test Recruiter A", recruiterUserId: 1, status: "L1_SELECTED" },
  { id: "a3", jobId: "job-2", recruiter: "Test Recruiter B", recruiterUserId: 2, status: "SCREEN_REJECTED" },
];

const RECRUITERS = [
  { id: 1, name: "Test Recruiter A" },
  { id: 2, name: "Test Recruiter B" },
];

function expectNoFabricatedContent() {
  const text = document.body.textContent;
  for (const name of FABRICATED_NAMES) expect(text).not.toContain(name);
  for (const re of FABRICATED_TRENDS) expect(text).not.toMatch(re);
  for (const re of FABRICATED_MONTHS) expect(text).not.toMatch(re);
}

beforeEach(() => {
  vi.restoreAllMocks();
  get.mockReset();
});

describe("Analytics — no fabricated data (P0-3)", () => {
  it("shows actual analytics values and no fabricated names, trends or months", async () => {
    mockApi({ jobs: JOBS, apps: APPS, recruiters: RECRUITERS });
    render(<Analytics />);

    expect(await screen.findByText("Recruitment Analytics & Insights")).toBeInTheDocument();
    expect(screen.getByText("8")).toBeInTheDocument(); // open positions 5 + 3 (ACTIVE only)
    // Real recruiter rows only.
    const perf = screen.getByTestId("recruiter-performance");
    expect(within(perf).getByText("Test Recruiter A")).toBeInTheDocument();
    expect(within(perf).getByText("Test Recruiter B")).toBeInTheDocument();
    expect(within(perf).getAllByTestId("recruiter-performance-row")).toHaveLength(2);
    expectNoFabricatedContent();
  });

  it("derives employment-type arcs from actual job counts (2 full-time : 1 freelancer)", async () => {
    mockApi({ jobs: JOBS, apps: APPS, recruiters: RECRUITERS });
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    const arcs = screen.getAllByTestId("employment-arc");
    expect(arcs.map((a) => a.getAttribute("data-label"))).toEqual(["Full-time", "Freelancer"]);
    const len = (a) => parseFloat(a.getAttribute("stroke-dasharray").split(" ")[0]);
    const circumference = 2 * Math.PI * 38;
    expect(len(arcs[0])).toBeCloseTo((2 / 3) * circumference, 5);
    expect(len(arcs[1])).toBeCloseTo((1 / 3) * circumference, 5);
    // Legend (scoped to the employment card): real 67% / 33%, never the legacy fixed 44/22/11/22 mix.
    const card = screen.getByText("Hiring by Employment Type").closest(".rounded-2xl");
    expect(within(card).queryByText("44%")).not.toBeInTheDocument();
    expect(within(card).queryByText("22%")).not.toBeInTheDocument();
    expect(within(card).getByText("67%")).toBeInTheDocument();
    expect(within(card).getByText("33%")).toBeInTheDocument();
  });

  it("shows the real hired total — zero stays zero even when offers exist", async () => {
    mockApi({ jobs: JOBS, apps: APPS, recruiters: RECRUITERS }); // a2 is L1_SELECTED (an offer/selection), nobody hired
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    expect(screen.getByTestId("analytics-hired-total")).toHaveTextContent(/^0$/);
  });

  it("labels funnel bars with their real percentage (a 0-count stage shows 0%, not a clamped 8%)", async () => {
    mockApi({ jobs: JOBS, apps: APPS, recruiters: RECRUITERS });
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    const funnel = screen.getByTestId("hiring-funnel");
    expect(within(funnel).getByText("100%")).toBeInTheDocument(); // Applied
    expect(within(funnel).queryByText("8%")).not.toBeInTheDocument();
    expect(within(funnel).getAllByText("0%").length).toBeGreaterThanOrEqual(1); // Hired = 0 of 3
  });

  it("shows time-to-hire as unavailable instead of a synthetic monthly trend", async () => {
    mockApi({ jobs: JOBS, apps: APPS, recruiters: RECRUITERS });
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    const tth = screen.getByTestId("time-to-hire");
    expect(within(tth).getByText(/Time-to-hire data is not available yet/i)).toBeInTheDocument();
    expect(tth.querySelector("svg")).toBeNull();
    expectNoFabricatedContent();
  });

  it("renders honest empty states for empty analytics responses", async () => {
    mockApi(); // no jobs, no applications, no recruiters
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    expect(screen.getByText(/No recruiter activity recorded yet/i)).toBeInTheDocument();
    expect(screen.queryAllByTestId("employment-arc")).toHaveLength(0);
    expect(screen.queryAllByTestId("recruiter-performance-row")).toHaveLength(0);
    expect(screen.getByTestId("analytics-hired-total")).toHaveTextContent(/^0$/);
    expect(document.body.innerHTML).not.toMatch(/NaN|Infinity/);
    expectNoFabricatedContent();
  });

  it("handles null / missing service payloads without inventing values", async () => {
    get.mockImplementation(() => Promise.resolve(null));
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    expect(screen.getByText(/No recruiter activity recorded yet/i)).toBeInTheDocument();
    expect(screen.getByText(/Time-to-hire data is not available yet/i)).toBeInTheDocument();
    expect(document.body.innerHTML).not.toMatch(/NaN|Infinity/);
    expectNoFabricatedContent();
  });

  it("degrades to empty (not invented) data when every analytics source call fails", async () => {
    get.mockImplementation(() => Promise.reject(new Error("Gateway down")));
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    expect(screen.getByText(/No recruiter activity recorded yet/i)).toBeInTheDocument();
    expectNoFabricatedContent();
  });

  it("shows the error state when the analytics overview itself fails", async () => {
    vi.spyOn(analyticsOverviewModule, "loadAnalyticsOverview").mockRejectedValue(new Error("Analytics unavailable"));
    render(<Analytics />);

    expect(await screen.findByText(/Analytics unavailable/i)).toBeInTheDocument();
    expect(screen.queryByText("Recruitment Analytics & Insights")).not.toBeInTheDocument();
  });

  it("shows empty states when the overview omits the derived sections entirely", async () => {
    vi.spyOn(analyticsOverviewModule, "loadAnalyticsOverview").mockResolvedValue({
      totals: { jobs: 0, active_jobs: 0, open_positions: 0, candidates: 0, in_pipeline: 0, offers: 0 },
      conversion: { positive: 0, negative: 0, positive_rate: 0, rejection_rate: 0 },
      by_client: [],
      funnel: [],
      by_status: [],
      by_recruiter: [],
      recruiter_benchmarks: [],
      sources: [],
      sla: { metrics: [] },
      forecast: {},
    });
    render(<Analytics />);
    await screen.findByText("Recruitment Analytics & Insights");

    expect(screen.getByText(/Funnel data is not available/i)).toBeInTheDocument();
    expect(screen.getByText(/Employment-type data is not available/i)).toBeInTheDocument();
    expect(screen.getByTestId("analytics-hired-total")).toHaveTextContent(/^—$/);
    expectNoFabricatedContent();
  });
});

describe("loadAnalyticsOverview — derivations (P0-3)", () => {
  it("returns no synthetic time-to-hire trend", async () => {
    mockApi({ jobs: JOBS, apps: APPS, recruiters: RECRUITERS });
    const data = await loadAnalyticsOverview();
    expect(data.time_to_hire_trend).toEqual([]);
  });

  it("derives the employment breakdown from actual job records", async () => {
    mockApi({ jobs: JOBS, apps: APPS, recruiters: RECRUITERS });
    const data = await loadAnalyticsOverview();
    const byLabel = Object.fromEntries(data.employment_breakdown.map((e) => [e.label, e.count]));
    expect(byLabel).toEqual({ "Full-time": 2, Contract: 0, Internship: 0, Freelancer: 1 });
  });

  it("returns zero-valued metrics (not substitutes) for an empty dataset", async () => {
    mockApi();
    const data = await loadAnalyticsOverview();
    expect(data.totals).toMatchObject({ jobs: 0, candidates: 0, offers: 0 });
    expect(data.hired_total).toBe(0);
    expect(data.recruiter_benchmarks).toEqual([]);
    expect(data.employment_breakdown.every((e) => e.count === 0 && e.pct === 0)).toBe(true);
  });
});
