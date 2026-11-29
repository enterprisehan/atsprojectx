import { render, screen, fireEvent } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
vi.mock("../lib/api.js", () => ({
  api: { get: (...a) => get(...a) },
  unwrap: (r) => (r && r.data !== undefined ? r.data : r),
}));

import Analytics from "./Analytics.jsx";

const MOCK_JOBS = {
  status: "success",
  data: {
    items: [
      { id: "job-1", client: "Google", status: "ACTIVE", numberOfPositions: 5 },
      { id: "job-2", client: "Microsoft", status: "ACTIVE", numberOfPositions: 3 },
      { id: "job-3", client: "Meta", status: "CLOSED", numberOfPositions: 2 },
    ],
  },
};

const MOCK_APPLICATIONS = {
  status: "success",
  data: [
    { id: "app-1", jobId: "job-1", recruiter: "Priya Sharma", recruiterUserId: 24, status: "SCREENING" },
    { id: "app-2", jobId: "job-1", recruiter: "Rahul Verma", recruiterUserId: 25, status: "L1_SELECTED" },
    { id: "app-3", jobId: "job-2", recruiter: "Priya Sharma", recruiterUserId: 24, status: "SCREEN_REJECTED" },
    { id: "app-4", jobId: "job-2", recruiter: "Priya Sharma", recruiterUserId: 24, status: "OFFER_ACCEPTED" },
  ],
};

const MOCK_RECRUITERS = {
  options: [
    { id: 24, name: "Priya Sharma" },
    { id: 25, name: "Rahul Verma" },
  ],
};

describe("Analytics Page", () => {
  beforeEach(() => {
    get.mockReset();
    get.mockImplementation((url) => {
      if (url === "/analytics/overview") {
        return Promise.reject(new Error("ENDPOINT_NOT_MIGRATED"));
      }
      if (url.startsWith("/jobs")) {
        return Promise.resolve(MOCK_JOBS);
      }
      if (url.startsWith("/applications")) {
        return Promise.resolve(MOCK_APPLICATIONS);
      }
      if (url.startsWith("/users/recruiter-options")) {
        return Promise.resolve(MOCK_RECRUITERS);
      }
      return Promise.resolve({ data: null });
    });
  });

  it("renders aggregated overview metrics when /analytics/overview is not migrated", async () => {
    render(<Analytics />);

    expect(await screen.findByText("Recruitment Analytics & Insights")).toBeInTheDocument();
    // Total jobs: 3, Active: 2, Open positions: 8
    expect(screen.getByText("Total Jobs")).toBeInTheDocument();
    expect(screen.getByText("Active Jobs")).toBeInTheDocument();
    expect(screen.getByText("Open Positions")).toBeInTheDocument();
    expect(screen.getByText("8")).toBeInTheDocument(); // open positions (5+3)
    expect(screen.getAllByText("4").length).toBeGreaterThanOrEqual(1); // total candidates
  });

  it("switches tabs and displays pipeline and recruiter distribution", async () => {
    render(<Analytics />);

    expect(await screen.findByText("Recruitment Analytics & Insights")).toBeInTheDocument();

    const pipelineTab = screen.getByRole("button", { name: "pipeline" });
    fireEvent.click(pipelineTab);
    expect(screen.getByText("Pipeline Funnel")).toBeInTheDocument();
    expect(screen.getByText("Candidates by Status")).toBeInTheDocument();

    const recruitersTab = screen.getByRole("button", { name: "recruiters" });
    fireEvent.click(recruitersTab);
    expect(screen.getByText("Candidates by Recruiter")).toBeInTheDocument();
    expect(screen.getByText("Recruiter Performance Benchmarks")).toBeInTheDocument();

    const sourcesTab = screen.getByRole("button", { name: "sources" });
    fireEvent.click(sourcesTab);
    expect(screen.getByText("Sourcing Channels")).toBeInTheDocument();
    expect(screen.getByText("Channel Efficiency Insights")).toBeInTheDocument();
    expect(screen.getAllByText("Direct / Recruiter Sourced").length).toBeGreaterThan(0);
    expect(screen.queryByText("Candidate Portal")).not.toBeInTheDocument();

    const slaTab = screen.getByRole("button", { name: "sla" });
    fireEvent.click(slaTab);
    expect(screen.getByText("SLA Timeframes")).toBeInTheDocument();
    expect(screen.getByText("SLA Progression Notes")).toBeInTheDocument();

    const forecastTab = screen.getByRole("button", { name: "forecast" });
    fireEvent.click(forecastTab);
    expect(screen.getByText("Hiring Forecast Model")).toBeInTheDocument();
    expect(screen.getByText("Predictive Analysis Rules")).toBeInTheDocument();
  });
});
