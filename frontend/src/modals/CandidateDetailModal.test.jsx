import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import CandidateDetailModal from "./CandidateDetailModal.jsx";
import { api } from "../lib/api.js";
import { ToastProvider } from "../state/ToastContext.jsx";

const download = vi.fn().mockResolvedValue(undefined);
vi.mock("../lib/download.js", () => ({ downloadResume: (...a) => download(...a) }));

// Candidate Service GET /candidates/{id}: ApiResponse<CandidateResponse>, camelCase,
// no pipeline status and no job (both belong to applications).
function candidate(overrides = {}) {
  return {
    id: 7, name: "Priya S", email: "priya@example.com", mobile: "9876500000",
    client: "Acme Corp", position: "Annotator", experience: "3", skills: "Labelling, QA",
    currentCtc: "6 LPA", expectedCtc: "8 LPA", resumePresent: true,
    ...overrides,
  };
}

function renderModal(cand) {
  const get = vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === "/candidates/7") return Promise.resolve({ status: "success", message: null, data: cand });
    // Offers are still Python-only; the modal tolerates the failure.
    if (path.startsWith("/offers")) return Promise.reject(new Error("Request failed (500)"));
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  render(
    <ToastProvider>
      <CandidateDetailModal id={7} onClose={vi.fn()} />
    </ToastProvider>
  );
  return get;
}

beforeEach(() => {
  vi.restoreAllMocks();
  // restoreAllMocks also resets this stub's implementation, so re-arm it.
  download.mockReset().mockResolvedValue(undefined);
});

describe("CandidateDetailModal — Java CandidateResponse", () => {
  it("offers the résumé download when resumePresent is true", async () => {
    const user = userEvent.setup();
    renderModal(candidate({ resumePresent: true }));

    await user.click(await screen.findByRole("button", { name: /Download/ }));
    expect(download).toHaveBeenCalledWith(7);
    expect(screen.queryByText("No résumé uploaded")).not.toBeInTheDocument();
  });

  it("shows 'No résumé uploaded' when resumePresent is false, ignoring a stray resume_present", async () => {
    renderModal(candidate({ resumePresent: false, resume_present: true }));

    expect(await screen.findByText("No résumé uploaded")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Download/ })).not.toBeInTheDocument();
  });

  it("reads the camelCase CTC fields", async () => {
    renderModal(candidate());
    expect(await screen.findByText(/6 LPA Current → 8 LPA Expected/)).toBeInTheDocument();
  });

  it("never shows a pipeline status taken from the candidate record", async () => {
    const user = userEvent.setup();
    // Even if a status-like field appeared on the candidate, it is not the application's status.
    renderModal(candidate({ status: "L1-SELECTED" }));

    await screen.findByText("Priya S");
    expect(screen.queryByText("L1-SELECTED")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "interviews" }));
    expect(screen.queryByText(/L1-SELECTED/)).not.toBeInTheDocument();
    expect(screen.getByText(/tracked on each application/)).toBeInTheDocument();
  });

  it("does not call the dead candidate timeline endpoint and marks the timeline as not migrated", async () => {
    const user = userEvent.setup();
    const get = renderModal(candidate());

    await screen.findByText("Priya S");
    await user.click(screen.getByRole("button", { name: "timeline" }));

    expect(screen.getByText(/Not migrated yet/)).toBeInTheDocument();
    const paths = get.mock.calls.map(([p]) => p);
    expect(paths.some((p) => p.includes("/timeline"))).toBe(false);
    expect(paths).toContain("/candidates/7");
  });

  it("renders the Offer Service section and does not render legacy salary offers history", async () => {
    const user = userEvent.setup();
    const get = renderModal(candidate());

    await screen.findByText("Priya S");
    await user.click(screen.getByRole("button", { name: "offers" }));

    // Java section: its own list call (camelCase candidateId) and its own controls.
    expect(await screen.findByRole("region", { name: "Offer Service offers" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /create offer/i })).toBeInTheDocument();
    expect(await screen.findByText("Offer Service offers could not be loaded.")).toBeInTheDocument();

    // Legacy section removed: no legacy heading, Make Offer button, or legacy candidate_id query.
    expect(screen.queryByText("Salary Offers History")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /make offer/i })).not.toBeInTheDocument();
    expect(screen.queryByText("No compensation offers raised for this candidate yet.")).not.toBeInTheDocument();

    const paths = get.mock.calls.map(([p]) => p);
    expect(paths).not.toContain("/offers?candidate_id=7");
    expect(paths).toContain("/offers?candidateId=7&page=1&size=100");
  });

  it("loads and displays application timeline when applicationId is provided", async () => {
    const user = userEvent.setup();
    const appId = "2f8d935f-1111-2222-3333-444455556666";
    const get = vi.spyOn(api, "get").mockImplementation((path) => {
      if (path === "/candidates/7") return Promise.resolve({ status: "success", message: null, data: candidate() });
      if (path.startsWith("/offers")) return Promise.resolve({ status: "success", data: [] });
      if (path === `/applications/${appId}/timeline`) {
        return Promise.resolve({
          status: "success",
          data: [
            {
              id: "t1",
              applicationId: appId,
              fromStatus: "SCREENING",
              toStatus: "L1_SCHEDULE",
              action: "schedule.l1",
              reason: "Strong coding background",
              actorUserId: 42,
              actorRole: "RECRUITER",
              createdAt: "2026-10-15T10:00:00Z",
            },
          ],
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    render(
      <ToastProvider>
        <CandidateDetailModal id={7} applicationId={appId} onClose={vi.fn()} />
      </ToastProvider>
    );

    await screen.findByText("Priya S");
    await user.click(screen.getByRole("button", { name: "timeline" }));

    expect(await screen.findByText("SCREENING → L1 SCHEDULE")).toBeInTheDocument();
    expect(screen.getByText("Strong coding background")).toBeInTheDocument();
    expect(screen.getByText(/by recruiter \(#42\)/)).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith(`/applications/${appId}/timeline`);
  });

  it("loads and displays scheduled interviews when applicationId is provided", async () => {
    const user = userEvent.setup();
    const appId = "2f8d935f-1111-2222-3333-444455556666";
    const get = vi.spyOn(api, "get").mockImplementation((path) => {
      if (path === "/candidates/7") return Promise.resolve({ status: "success", message: null, data: candidate() });
      if (path.startsWith("/offers")) return Promise.resolve({ status: "success", data: [] });
      if (path.startsWith("/interviews")) {
        return Promise.resolve({
          status: "success",
          data: {
            items: [
              {
                id: "iv-1",
                round: "Technical Assessment",
                subject: "L1 Coding Round",
                status: "SCHEDULED",
                mode: "ONLINE",
                scheduledAt: "2026-10-16T14:00:00+05:30",
                endAt: "2026-10-16T15:00:00+05:30",
                joinUrl: "https://meet.google.com/abc-xyz",
                attendees: [{ email: "dev.lead@example.com" }],
              },
            ],
          },
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    render(
      <ToastProvider>
        <CandidateDetailModal id={7} applicationId={appId} onClose={vi.fn()} />
      </ToastProvider>
    );

    await screen.findByText("Priya S");
    await user.click(screen.getByRole("button", { name: "interviews" }));

    expect(await screen.findByText("Technical Assessment")).toBeInTheDocument();
    expect(screen.getByText("L1 Coding Round")).toBeInTheDocument();
    expect(screen.getByText("Scheduled")).toBeInTheDocument();
    expect(screen.getByText("Join Meeting")).toBeInTheDocument();
    expect(screen.getByText(/Interviewers: dev.lead@example.com/)).toBeInTheDocument();
  });
});
