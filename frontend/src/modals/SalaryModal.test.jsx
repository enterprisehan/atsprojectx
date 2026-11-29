import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import SalaryModal from "./SalaryModal.jsx";
import { api } from "../lib/api.js";
import { ToastProvider } from "../state/ToastContext.jsx";

// Candidate Service CandidateResponse (camelCase). It carries no job:
// a Java candidate's jobs hang off its applications.
const CANDIDATE = {
  id: 7, name: "Priya S", position: "Annotator", experience: "3", skills: "Labelling, QA",
  currentJobLocation: "Chennai", preferredJobLocation: "Bengaluru",
  currentCtc: "6 LPA", expectedCtc: "8 LPA",
};

function renderModal(cand = CANDIDATE) {
  const get = vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === "/candidates/7") return Promise.resolve({ status: "success", message: null, data: cand });
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  const post = vi.spyOn(api, "post").mockResolvedValue({ data: { available: false, message: "Market data unavailable." } });
  render(
    <ToastProvider>
      <SalaryModal id={7} onClose={vi.fn()} />
    </ToastProvider>
  );
  return { get, post };
}

beforeEach(() => {
  vi.restoreAllMocks();
});

describe("SalaryModal — no candidate.job_id in Java", () => {
  it("makes no /jobs request at all, even if a stray job_id were present", async () => {
    const { get } = renderModal({ ...CANDIDATE, job_id: "8d0e7a8e-0000-4000-8000-000000000001" });

    expect(await screen.findByText(/Salary insight — Priya S/)).toBeInTheDocument();
    await waitFor(() => expect(screen.getByText("Market data unavailable.")).toBeInTheDocument());
    const paths = get.mock.calls.map(([p]) => p);
    expect(paths).toEqual(["/candidates/7"]);
    expect(paths.some((p) => p.startsWith("/jobs"))).toBe(false);
  });

  it("uses the camelCase location and CTC from CandidateResponse", async () => {
    const { post } = renderModal();

    expect(await screen.findByText(/Annotator · Chennai · 3 yrs/)).toBeInTheDocument();
    await waitFor(() => expect(post).toHaveBeenCalled());
    const [path, body] = post.mock.calls[0];
    expect(path).toBe("/ai/market-salary");
    expect(body).toMatchObject({ role: "Annotator", location: "Chennai", current_ctc: "6 LPA", experience: "3" });
  });

  it("falls back to the preferred location when there is no current one", async () => {
    renderModal({ ...CANDIDATE, currentJobLocation: null });
    expect(await screen.findByText(/Annotator · Bengaluru · 3 yrs/)).toBeInTheDocument();
  });

  it("renders job budget when job prop with minSalary and maxSalary is provided", async () => {
    vi.spyOn(api, "get").mockResolvedValue({ status: "success", data: CANDIDATE });
    vi.spyOn(api, "post").mockResolvedValue({
      data: { available: true, market_min: 700000, median: 850000, market_max: 1000000, demand: "High", insight: "Strong demand." },
    });
    const sampleJob = {
      id: "job-101",
      title: "Senior Annotator",
      minSalary: 700000,
      maxSalary: 1200000,
      currency: "INR",
    };
    render(
      <ToastProvider>
        <SalaryModal id={7} job={sampleJob} onClose={vi.fn()} />
      </ToastProvider>
    );

    expect(await screen.findByText(/Salary insight — Priya S/)).toBeInTheDocument();
    const budgetEls = await screen.findAllByText(/INR 7L–12L/);
    expect(budgetEls.length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText("not set")).not.toBeInTheDocument();
  });
});
