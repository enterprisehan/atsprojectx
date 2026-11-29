import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import ProfileAnalysis from "../ProfileAnalysis.jsx";
import { api } from "../../lib/api.js";
import { ToastProvider } from "../../state/ToastContext.jsx";

// Job Service now issues UUID job ids; ProfileAnalysis must treat the
// selected job id as an opaque string end to end (job picker -> selected
// job -> job lookup -> /ai/match -> /ai/match-batch -> save-to-pipeline),
// never parseInt()/Number() it.
vi.mock("../../lib/download.js", () => ({
  fileToBase64: vi.fn().mockResolvedValue("ZmFrZS1yZXN1bWU="),
}));

const JOB_A = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
const JOB_B = "9c858901-8a57-4791-81fe-4c455b099bc9";

function renderPage() {
  return render(
    <ToastProvider>
      <ProfileAnalysis />
    </ToastProvider>
  );
}

async function uploadResume() {
  const file = new File(["dummy"], "resume.pdf", { type: "application/pdf" });
  const input = document.querySelector('input[type="file"][name="resume"]');
  await userEvent.upload(input, file);
  return input;
}

// jsdom does not implement HTMLFormElement's named-property access for form
// controls (form.resume stays undefined even though
// form.elements.namedItem("resume") finds it) — a jsdom platform gap,
// unrelated to the UUID fix under test. analyze() reads `form.resume`
// directly, so the test assigns it manually to work around that gap rather
// than changing production code just to make it testable.
function submitAnalyzeForm(resumeInput) {
  const form = document.querySelector("form");
  form.resume = resumeInput;
  fireEvent.submit(form);
}

const MATCH_RESULT = {
  candidate: { name: "Test Candidate", email: "test@example.com", phone: "9876543210" },
  matched_skills: ["Java"],
  required_skills: ["Java"],
  skill_match_percentage: 90,
  experience_match_percentage: 80,
  overall_match_percentage: 85,
};

beforeEach(() => {
  vi.restoreAllMocks();
});

describe("ProfileAnalysis — UUID job ids (Java Job Service)", () => {
  it("auto-selects the first job's UUID and sends it unmodified to /ai/match", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({ data: { items: [{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp" }] } });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });
    const post = vi.spyOn(api, "post").mockResolvedValue({ data: MATCH_RESULT });

    renderPage();

    const select = await screen.findByDisplayValue(/Backend Engineer/i);
    expect(select.value).toBe(JOB_A);

    const resumeInput = await uploadResume();
    submitAnalyzeForm(resumeInput);

    await waitFor(() =>
      expect(post).toHaveBeenCalledWith("/ai/match", expect.objectContaining({ job_id: JOB_A }))
    );
    const [, payload] = post.mock.calls.find(([url]) => url === "/ai/match");
    expect(typeof payload.job_id).toBe("string");
    expect(payload.job_id).toBe(JOB_A);
  });

  it("finds the correct job by UUID (not the first) and preserves it through save-to-pipeline", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({
          data: {
            items: [
              { id: JOB_A, role: "Backend Engineer", client: "Acme Corp" },
              { id: JOB_B, role: "QA Engineer", client: "Globex" },
            ],
          },
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });
    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/ai/match") return Promise.resolve({ data: MATCH_RESULT });
      if (path === "/candidates") return Promise.resolve({ data: { id: "irrelevant" } });
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderPage();

    const select = await screen.findByDisplayValue(/Backend Engineer/i);
    await userEvent.selectOptions(select, JOB_B);
    expect(select.value).toBe(JOB_B);

    const resumeInput = await uploadResume();
    submitAnalyzeForm(resumeInput);
    await waitFor(() =>
      expect(post).toHaveBeenCalledWith("/ai/match", expect.objectContaining({ job_id: JOB_B }))
    );

    await userEvent.click(await screen.findByRole("button", { name: /Save to Pipeline/i }));

    await waitFor(() =>
      expect(post).toHaveBeenCalledWith(
        "/candidates",
        expect.objectContaining({ job_id: JOB_B, client: "Globex", position: "QA Engineer" })
      )
    );
    const [, payload] = post.mock.calls.find(([url]) => url === "/candidates");
    expect(typeof payload.job_id).toBe("string");
  });

  it("preserves the UUID string in /ai/match-batch when screening the ATS database", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({ data: { items: [{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp" }] } });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({ data: { items: [{ id: 1, name: "Cand One", resume_present: true }] } });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });
    const post = vi.spyOn(api, "post").mockResolvedValue({
      data: {
        job: { role: "Backend Engineer", client: "Acme Corp", skills: [], experience_min: 3, experience_max: 6 },
        results: [],
        skipped: [],
      },
    });

    renderPage();

    await screen.findByDisplayValue(/Backend Engineer/i);
    await userEvent.click(screen.getByRole("button", { name: /Screen ATS Database/i }));

    const checkbox = await screen.findByRole("checkbox");
    await userEvent.click(checkbox);

    await userEvent.click(screen.getByRole("button", { name: /Screen 1 Candidate/i }));

    await waitFor(() =>
      expect(post).toHaveBeenCalledWith("/ai/match-batch", expect.objectContaining({ job_id: JOB_A }))
    );
    const [, payload] = post.mock.calls.find(([url]) => url === "/ai/match-batch");
    expect(typeof payload.job_id).toBe("string");
  });
});

describe("ProfileAnalysis — Java JobResponse status", () => {
  it("filters the requirement picker on JobResponse.status (no job_status field exists)", async () => {
    const PUBLISHED = "11111111-1111-4111-8111-111111111111";
    const APPROVED = "22222222-2222-4222-8222-222222222222";
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        // Job Service's ApiResponse<PagedResponse<JobResponse>>: status is the JobStatus enum name.
        return Promise.resolve({
          status: "success", message: null,
          data: {
            items: [
              { id: "33333333-3333-4333-8333-333333333333", title: "Draft Role", client: "Acme", status: "DRAFT" },
              { id: PUBLISHED, title: "Published Role", client: "Acme", status: "PUBLISHED" },
              { id: "44444444-4444-4444-8444-444444444444", title: "Held Role", client: "Acme", status: "ON_HOLD" },
              { id: "55555555-5555-4555-8555-555555555555", title: "Pending Role", client: "Acme", status: "PENDING_APPROVAL" },
              { id: APPROVED, title: "Approved Role", client: "Acme", status: "APPROVED" },
              { id: "66666666-6666-4666-8666-666666666666", title: "Closed Role", client: "Acme", status: "CLOSED" },
              { id: "77777777-7777-4777-8777-777777777777", title: "Archived Role", client: "Acme", status: "ARCHIVED" },
            ],
            total: 7, page: 1, size: 100, pages: 1,
          },
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    renderPage();

    await waitFor(() => {
      const values = [...document.querySelectorAll("option")].map((o) => o.value);
      expect(values).toEqual([PUBLISHED, APPROVED]);
    });
    // the first actionable job is pre-selected
    expect(document.querySelector("select").value).toBe(PUBLISHED);
  });
});

describe("ProfileAnalysis — Java microservice field contracts", () => {
  it("displays job.title instead of undefined and enables candidate with resumePresent (camelCase)", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({
          data: {
            items: [{ id: JOB_A, title: "Frontend Developer", client: "Google", status: "ACTIVE" }],
          },
        });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({
          data: {
            items: [
              { id: 10, name: "Jane Docker", resumePresent: true, position: "Software Engineer" },
              { id: 11, name: "No Resume Cand", resumePresent: false },
            ],
          },
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    renderPage();

    // Verify option text contains title and client without "undefined"
    const select = await screen.findByDisplayValue("Frontend Developer — Google");
    expect(select).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: /Screen ATS Database/i }));

    // Jane Docker has resumePresent: true, so checkbox is enabled
    const janeCard = await screen.findByText("Jane Docker");
    expect(janeCard).toBeInTheDocument();
    const checkboxes = screen.getAllByRole("checkbox");
    expect(checkboxes[0]).not.toBeDisabled();
    expect(checkboxes[1]).toBeDisabled();
    expect(screen.getByText(/no résumé/i)).toBeInTheDocument();
  });

  it("On Requirement tab lists only candidates attached to the selected job", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({
          data: {
            items: [
              { id: JOB_A, title: "Frontend Developer", client: "Google", status: "ACTIVE" },
              { id: JOB_B, title: "Network Executive", client: "Amazon", status: "ACTIVE" },
            ],
          },
        });
      }
      if (path === `/applications/by-job/${JOB_A}`) {
        return Promise.resolve({
          data: [{ id: 101, candidateId: 10 }, { id: 102, candidateId: 11 }],
        });
      }
      if (path === `/applications/by-job/${JOB_B}`) {
        return Promise.resolve({
          data: [{ id: 103, candidateId: 20 }],
        });
      }
      if (path.startsWith("/candidates/search?ids=10,11")) {
        return Promise.resolve({
          data: {
            items: [
              { id: 10, name: "Candidate For Job A", resumePresent: true },
              { id: 11, name: "Candidate 2 For Job A", resumePresent: true },
            ],
          },
        });
      }
      if (path.startsWith("/candidates/search?ids=20")) {
        return Promise.resolve({
          data: {
            items: [{ id: 20, name: "Candidate For Job B", resumePresent: true }],
          },
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    renderPage();

    await userEvent.click(screen.getByRole("button", { name: /Screen ATS Database/i }));

    // With Job A initially selected, candidates 10 and 11 appear
    expect(await screen.findByText("Candidate For Job A")).toBeInTheDocument();
    expect(screen.getByText("Candidate 2 For Job A")).toBeInTheDocument();
    expect(screen.queryByText("Candidate For Job B")).not.toBeInTheDocument();

    // Now change job to Job B
    const select = screen.getByRole("combobox");
    await userEvent.selectOptions(select, JOB_B);

    // Now only candidate 20 appears
    expect(await screen.findByText("Candidate For Job B")).toBeInTheDocument();
    expect(screen.queryByText("Candidate For Job A")).not.toBeInTheDocument();
  });
});

describe("ProfileAnalysis — AI loader and error card", () => {
  it("shows animated AI screening loader while batch screening is in flight", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({ data: { items: [{ id: JOB_A, role: "Backend Engineer", client: "Acme" }] } });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({ data: { items: [{ id: 1, name: "Alice", resumePresent: true }] } });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    let resolvePost;
    vi.spyOn(api, "post").mockImplementation(() => new Promise((resolve) => { resolvePost = resolve; }));

    renderPage();
    await userEvent.click(await screen.findByRole("button", { name: /Screen ATS Database/i }));
    await userEvent.click(await screen.findByRole("checkbox"));
    await userEvent.click(screen.getByRole("button", { name: /Screen 1 Candidate/i }));

    // Loader should be visible
    expect(await screen.findByText(/AI Screening 1 Candidate\.\.\./i)).toBeInTheDocument();
    expect(screen.getByText(/Powered by Gemini AI/i)).toBeInTheDocument();

    // Resolve post
    resolvePost({
      data: {
        job: { role: "Backend Engineer", client: "Acme", skills: [] },
        results: [{ candidate_id: 1, name: "Alice", overall_match_percentage: 92 }],
        skipped: [],
      },
    });

    // Loader goes away, result appears
    expect(await screen.findByText("92%")).toBeInTheDocument();
  });

  it("shows structured AI error card with retry and dismiss when match-batch fails", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({ data: { items: [{ id: JOB_A, role: "Backend Engineer", client: "Acme" }] } });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({ data: { items: [{ id: 1, name: "Alice", resumePresent: true }] } });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    let fail = true;
    vi.spyOn(api, "post").mockImplementation((url) => {
      if (url === "/ai/match-batch") {
        if (fail) {
          const err = new Error("Candidate Service returned error status 503 for resume");
          err.response = {
            status: 502,
            data: {
              status: 502,
              error: "SERVICE_UNAVAILABLE",
              message: "Candidate Service returned error status 503 for resume",
              path: "/api/v1/ai/match-batch",
            },
          };
          return Promise.reject(err);
        }
        return Promise.resolve({
          data: {
            job: { role: "Backend Engineer", client: "Acme", skills: [] },
            results: [{ candidate_id: 1, name: "Alice", overall_match_percentage: 95 }],
            skipped: [],
          },
        });
      }
      return Promise.reject(new Error(`unexpected POST ${url}`));
    });

    renderPage();
    await userEvent.click(await screen.findByRole("button", { name: /Screen ATS Database/i }));
    await userEvent.click(await screen.findByRole("checkbox"));
    await userEvent.click(screen.getByRole("button", { name: /Screen 1 Candidate/i }));

    // Error card appears
    expect(await screen.findByText("AI Screening Failed")).toBeInTheDocument();
    expect(screen.getByText(/Candidate Service returned error status 503 for resume/i)).toBeInTheDocument();
    expect(screen.getByText("Candidate Résumé File Issue")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Retry Screening/i })).toBeInTheDocument();

    // Now clicking retry when fail = false
    fail = false;
    await userEvent.click(screen.getByRole("button", { name: /Retry Screening/i }));

    // Result now appears
    expect(await screen.findByText("95%")).toBeInTheDocument();
  });
});
