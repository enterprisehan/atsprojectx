import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import CandidateForm from "../CandidateForm.jsx";
import { api } from "../../lib/api.js";
import { ModalProvider } from "../../state/ModalContext.jsx";
import { ToastProvider } from "../../state/ToastContext.jsx";

// Job Service now issues UUID job ids; CandidateForm must treat job_id as an
// opaque string end to end (never parseInt()/Number() it).
let currentAuth = { has: () => true };
vi.mock("../../state/AuthContext.jsx", () => ({
  useAuth: () => currentAuth,
}));

const JOB_A = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
const JOB_B = "9c858901-8a57-4791-81fe-4c455b099bc9";

function renderNew() {
  return render(
    <MemoryRouter initialEntries={["/candidates/new"]}>
      <ToastProvider>
        <ModalProvider>
          <Routes>
            <Route path="/candidates/new" element={<CandidateForm />} />
          </Routes>
        </ModalProvider>
      </ToastProvider>
    </MemoryRouter>
  );
}

function mockJobsAndSearch(jobs) {
  vi.spyOn(api, "get").mockImplementation((path) => {
    if (path.startsWith("/jobs")) return Promise.resolve({ data: { items: jobs } });
    if (path.startsWith("/candidates/search")) return Promise.resolve({ data: { items: [] } });
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
}

async function waitForModalConfirmButton() {
  return waitFor(() => {
    const btn = document.querySelector(".modal-foot .btn-primary");
    if (!btn) throw new Error("review modal is not open yet");
    return btn;
  });
}

beforeEach(() => {
  currentAuth = { has: () => true };
  vi.restoreAllMocks();
});

describe("CandidateForm — UUID job ids (Java Job Service)", () => {
  it("auto-selects the first job's UUID as-is, without any numeric coercion", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);

    renderNew();

    const select = await screen.findByDisplayValue(/Backend Engineer/i);
    expect(select.value).toBe(JOB_A);
  });

  it("keeps the actively re-selected job's UUID intact in the create payload", async () => {
    mockJobsAndSearch([
      { id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" },
      { id: JOB_B, role: "QA Engineer", client: "Globex", location: "Chennai", status: "ACTIVE" },
    ]);
    const post = vi.spyOn(api, "post").mockResolvedValue({ data: { id: "irrelevant" } });

    renderNew();

    const select = await screen.findByDisplayValue(/Backend Engineer/i);
    expect(select.value).toBe(JOB_A);

    await userEvent.selectOptions(select, JOB_B);
    expect(select.value).toBe(JOB_B);

    await userEvent.type(screen.getByPlaceholderText(/Priya Raman/i), "Test Candidate");
    await userEvent.type(screen.getByPlaceholderText(/name@example.com/i), "test@example.com");
    await userEvent.type(screen.getByPlaceholderText(/98765 43210/), "9876543210");
    await attachResume();

    await userEvent.click(document.querySelector(".req-footbar .btn-primary"));
    await userEvent.click(await waitForModalConfirmButton());

    await waitFor(() => expect(post).toHaveBeenCalled());
    const payload = post.mock.calls[0][1];

    expect(payload.job_id).toBe(JOB_B);
    expect(typeof payload.job_id).toBe("string");
  });
});

function makeResumeFile() {
  return new File(["%PDF-1.4 dummy resume content"], "resume.pdf", { type: "application/pdf" });
}

async function attachResume() {
  const input = document.querySelector('input[type="file"]');
  await userEvent.upload(input, makeResumeFile());
}

// Fills the minimum required fields (including a resume, mandatory when
// creating) and drives the review-modal confirm flow shared by the tests
// below.
async function fillRequiredFieldsAndSubmit() {
  await userEvent.type(screen.getByPlaceholderText(/Priya Raman/i), "Test Candidate");
  await userEvent.type(screen.getByPlaceholderText(/name@example.com/i), "test@example.com");
  await userEvent.type(screen.getByPlaceholderText(/98765 43210/), "9876543210");
  await attachResume();
  await userEvent.click(document.querySelector(".req-footbar .btn-primary"));
  await userEvent.click(await waitForModalConfirmButton());
}

describe("CandidateForm — two-step Candidate -> Application creation", () => {
  it("A: creates the Application right after the Candidate, with the returned id, selected UUID and source PORTAL", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/candidates") return Promise.resolve({ status: "success", message: null, data: { id: 42 } });
      if (path === "/applications") return Promise.resolve({ status: "success", message: null, data: { id: "app-1" } });
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await fillRequiredFieldsAndSubmit();

    await waitFor(() => expect(post).toHaveBeenCalledWith("/applications", expect.any(Object)));

    // Candidate is created first, using the Candidate Service payload shape.
    expect(post).toHaveBeenCalledWith("/candidates", expect.objectContaining({ job_id: JOB_A }));

    // Application uses the candidate id Candidate Service actually returned
    // (data.id, per CandidateResponse), the selected job UUID untouched, and
    // the fixed recruiter-flow source.
    const [, appPayload] = post.mock.calls.find(([path]) => path === "/applications");
    expect(appPayload).toEqual({ candidateId: 42, jobId: JOB_A, source: "PORTAL" });
    expect(typeof appPayload.jobId).toBe("string");

    expect(await screen.findByText("Candidate added")).toBeInTheDocument();
  });

  it("B: does not call the Application API when Candidate creation fails", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/candidates") return Promise.reject(new Error("Email already exists"));
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await fillRequiredFieldsAndSubmit();

    await waitFor(() => expect(post).toHaveBeenCalledWith("/candidates", expect.any(Object)));
    expect(post).not.toHaveBeenCalledWith("/applications", expect.any(Object));
    expect(await screen.findByText(/Email already exists/i)).toBeInTheDocument();
  });

  it("C: reports candidate-created-but-application-failed instead of a silent success", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/candidates") return Promise.resolve({ status: "success", message: null, data: { id: 77 } });
      if (path === "/applications") return Promise.reject(new Error("Job Service unavailable"));
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await fillRequiredFieldsAndSubmit();

    await waitFor(() => expect(post).toHaveBeenCalledWith("/applications", expect.any(Object)));

    expect(
      await screen.findByText(/Candidate #77 was added, but could not be attached to this requirement/i)
    ).toBeInTheDocument();
    // The plain, unqualified success toast must never appear alongside the failure.
    expect(screen.queryByText("Candidate added")).not.toBeInTheDocument();
  });

  it("D: never converts the selected job UUID with parseInt()/Number() anywhere in the two-step flow", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/candidates") return Promise.resolve({ status: "success", message: null, data: { id: 1 } });
      if (path === "/applications") return Promise.resolve({ status: "success", message: null, data: { id: "app-2" } });
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await fillRequiredFieldsAndSubmit();

    await waitFor(() => expect(post).toHaveBeenCalledWith("/applications", expect.any(Object)));

    const [, candidatePayload] = post.mock.calls.find(([path]) => path === "/candidates");
    const [, appPayload] = post.mock.calls.find(([path]) => path === "/applications");

    // JOB_A is not a valid number, so Number()/parseInt() would have produced
    // NaN — asserting the exact string on both calls rules that out.
    expect(candidatePayload.job_id).toBe(JOB_A);
    expect(appPayload.jobId).toBe(JOB_A);
    expect(Number.isNaN(Number(JOB_A))).toBe(true);
  });
});

describe("CandidateForm — resume required only when creating", () => {
  it("A: blocks creation without a resume, shows 'Resume is required', and calls neither API", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockResolvedValue({ status: "success", data: { id: 1 } });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await userEvent.type(screen.getByPlaceholderText(/Priya Raman/i), "Test Candidate");
    await userEvent.type(screen.getByPlaceholderText(/name@example.com/i), "test@example.com");
    await userEvent.type(screen.getByPlaceholderText(/98765 43210/), "9876543210");
    // Deliberately no résumé attached.

    await userEvent.click(document.querySelector(".req-footbar .btn-primary"));

    expect(await screen.findByText("Resume is required")).toBeInTheDocument();
    expect(post).not.toHaveBeenCalled();
    // The review modal (and therefore the create flow) must never have started.
    expect(document.querySelector(".modal-foot")).not.toBeInTheDocument();
  });

  it("B: with a résumé attached, the two-step flow still runs and the résumé is not forwarded to /applications", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/candidates") return Promise.resolve({ status: "success", message: null, data: { id: 55 } });
      if (path === "/applications") return Promise.resolve({ status: "success", message: null, data: { id: "app-3" } });
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await fillRequiredFieldsAndSubmit();

    await waitFor(() => expect(post).toHaveBeenCalledWith("/applications", expect.any(Object)));

    const [, candidatePayload] = post.mock.calls.find(([path]) => path === "/candidates");
    expect(typeof candidatePayload.resume).toBe("string");
    expect(candidatePayload.resume.length).toBeGreaterThan(0);

    const [, appPayload] = post.mock.calls.find(([path]) => path === "/applications");
    expect(appPayload).toEqual({ candidateId: 55, jobId: JOB_A, source: "PORTAL" });
    expect(appPayload.resume).toBeUndefined();
    expect(appPayload.resumeDocumentId).toBeUndefined();
  });

  it("C: editing an existing candidate without selecting a new résumé is still allowed", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path === "/candidates/7") {
        return Promise.resolve({
          data: {
            id: 7, job_id: JOB_A, client: "Acme Corp", name: "Existing Person",
            email: "existing@example.com", mobile: "9876500000", resume_present: true,
          },
        });
      }
      if (path.startsWith("/jobs")) {
        return Promise.resolve({ data: { items: [{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", status: "ACTIVE" }] } });
      }
      if (path.startsWith("/candidates/search")) return Promise.resolve({ data: { items: [] } });
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });
    const put = vi.spyOn(api, "put").mockResolvedValue({ status: "success", data: { id: 7 } });

    render(
      <MemoryRouter initialEntries={["/candidates/7/edit"]}>
        <ToastProvider>
          <ModalProvider>
            <Routes>
              <Route path="/candidates/:id/edit" element={<CandidateForm />} />
            </Routes>
          </ModalProvider>
        </ToastProvider>
      </MemoryRouter>
    );

    await screen.findByDisplayValue("Existing Person");
    // No file attached — editing must not require one.
    await userEvent.click(document.querySelector(".req-footbar .btn-primary"));

    await waitFor(() => expect(put).toHaveBeenCalledWith("/candidates/7", expect.any(Object)));
    expect(screen.queryByText("Resume is required")).not.toBeInTheDocument();
  });
});

describe("CandidateForm — job picker uses the real Java JobStatus contract", () => {
  it("1&2: never requests status=Active, and fetches jobs using the Java-supported contract", async () => {
    const get = vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({
          data: { items: [{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }] },
        });
      }
      if (path.startsWith("/candidates/search")) return Promise.resolve({ data: { items: [] } });
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");

    const jobsCall = get.mock.calls.find(([path]) => path.startsWith("/jobs"));
    expect(jobsCall[0]).not.toMatch(/status=Active/i);
    // No JobStatus query filter is sent: the full list is fetched and
    // filtered client-side against the real `status` field (ACTIVE only).
    expect(jobsCall[0]).toBe("/jobs?size=100");
  });

  it("3&4: shows an ACTIVE job and hides HOLD, CLOSED and ARCHIVED jobs in the picker", async () => {
    const JOB_C = "33333333-3333-4333-8333-333333333333";
    const JOB_D = "44444444-4444-4444-8444-444444444444";
    mockJobsAndSearch([
      { id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" },
      { id: JOB_B, role: "Paused Role", client: "Globex", location: "Chennai", status: "HOLD" },
      { id: JOB_C, role: "Filled Role", client: "Initech", location: "Pune", status: "CLOSED" },
      { id: JOB_D, role: "Deleted Role", client: "Umbrella", location: "Delhi", status: "ARCHIVED" },
    ]);

    renderNew();
    await screen.findByDisplayValue("Acme Corp");

    // A paused, closed or archived job must never appear as an option —
    // neither its label...
    for (const label of [/Paused Role/i, /Filled Role/i, /Deleted Role/i]) {
      expect(screen.queryByText(label)).not.toBeInTheDocument();
    }
    // ...nor its id, among the picker's actual <option> values.
    const select = document.querySelector('select[data-fk="job_id"]');
    const optionValues = Array.from(select.options).map((o) => o.value);
    expect(optionValues).toContain(JOB_A);
    for (const id of [JOB_B, JOB_C, JOB_D]) expect(optionValues).not.toContain(id);
  });

  it("shows the existing 'no active requirements' redirect when every returned job is ineligible", async () => {
    mockJobsAndSearch([
      { id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "HOLD" },
    ]);

    renderNew();

    expect(
      await screen.findByText("No active requirements to add candidates to. Post one first.")
    ).toBeInTheDocument();
  });
});

// ---------------------------------------------------------------------------
// Java Candidate Service contract (Task 6.4A). CandidateCreateRequest /
// CandidateUpdateRequest bind camelCase and silently ignore unknown keys, so a
// snake_case multi-word field is lost without any error. CandidateResponse is
// camelCase too, except linkedinUrl, which it serializes as `linkedin`.
// ---------------------------------------------------------------------------

const LEGACY_SNAKE_KEYS = [
  "current_company", "current_job_location", "preferred_job_location",
  "relevant_experience", "reason_for_job_change", "current_ctc", "expected_ctc",
  "serving_notice_period", "holding_offer", "last_working_date",
  "period_of_notice", "total_offers", "highest_package",
];

const field = (key) => document.querySelector(`[data-fk="${key}"]`);

async function choosePill(groupKey, label) {
  const group = document.querySelector(`.pillset[data-fk="${groupKey}"]`);
  await userEvent.click(within(group).getByRole("button", { name: label }));
}

function expectNoLegacyKeys(payload) {
  for (const key of LEGACY_SNAKE_KEYS) expect(payload).not.toHaveProperty(key);
}

function renderEdit(candidate) {
  vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === `/candidates/${candidate.id}`) {
      return Promise.resolve({ status: "success", message: null, data: candidate });
    }
    if (path.startsWith("/jobs")) {
      return Promise.resolve({ data: { items: [{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", status: "ACTIVE" }] } });
    }
    if (path.startsWith("/candidates/search")) return Promise.resolve({ data: { items: [] } });
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  return render(
    <MemoryRouter initialEntries={[`/candidates/${candidate.id}/edit`]}>
      <ToastProvider>
        <ModalProvider>
          <Routes>
            <Route path="/candidates/:id/edit" element={<CandidateForm />} />
          </Routes>
        </ModalProvider>
      </ToastProvider>
    </MemoryRouter>
  );
}

// A CandidateResponse exactly as Candidate Service serializes it.
const JAVA_CANDIDATE = {
  id: 7, name: "Existing Person", mobile: "9876500000", email: "existing@example.com",
  client: "Acme Corp", currentCompany: "Globex", position: "Backend Engineer", profile: "Java dev",
  currentJobLocation: "Chennai", preferredJobLocation: "Bengaluru",
  skills: "Java, Spring", qualifications: "B.Tech", experience: "5", relevantExperience: "4",
  currentCtc: "12 LPA", expectedCtc: "18 LPA", noticePeriod: null,
  servingNoticePeriod: "yes", lastWorkingDate: "2026-11-15", periodOfNotice: null, buyout: true,
  holdingOffer: "yes", total: 2, packageInLpa: 26.5,
  reasonForJobChange: "Growth", remarks: "Strong", linkedin: "https://linkedin.com/in/existing",
  resumePresent: true,
};

async function fillIdentity() {
  await userEvent.type(screen.getByPlaceholderText(/Priya Raman/i), "Test Candidate");
  await userEvent.type(screen.getByPlaceholderText(/name@example.com/i), "test@example.com");
  await userEvent.type(screen.getByPlaceholderText(/98765 43210/), "9876543210");
}

async function submitCreate() {
  await attachResume();
  await userEvent.click(document.querySelector(".req-footbar .btn-primary"));
  await userEvent.click(await waitForModalConfirmButton());
}

describe("CandidateForm — Java Candidate Service contract (camelCase)", () => {
  it("does not auto-fill candidate's past experience position with the requirement's role title", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    // Candidate's past experience position should remain blank
    expect(field("position").value).toBe("");
  });

  it("create: sends every multi-word field under its Java camelCase name (serving notice + holding offer)", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/candidates") return Promise.resolve({ status: "success", message: null, data: { id: 42 } });
      if (path === "/applications") return Promise.resolve({ status: "success", message: null, data: { id: "app-1" } });
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await fillIdentity();
    await userEvent.type(field("current_company"), "Globex");
    await userEvent.type(field("current_job_location"), "Chennai");
    await userEvent.type(field("preferred_job_location"), "Bengaluru");
    await userEvent.type(field("relevant_experience"), "4");
    await userEvent.type(field("reason_for_job_change"), "Growth");
    await userEvent.type(field("current_ctc"), "12 LPA");
    await userEvent.type(field("expected_ctc"), "18 LPA");
    await choosePill("serving_notice_period", "Yes");
    await userEvent.type(field("last_working_date"), "2026-11-15");
    await choosePill("holding_offer", "Yes");
    await userEvent.type(field("total_offers"), "2");
    await userEvent.type(field("highest_package"), "26.5");
    await submitCreate();

    await waitFor(() => expect(post).toHaveBeenCalledWith("/candidates", expect.any(Object)));
    const [, payload] = post.mock.calls.find(([path]) => path === "/candidates");
    expect(payload).toMatchObject({
      // existing single-word fields keep working
      name: "Test Candidate", email: "test@example.com", mobile: "9876543210", client: "Acme Corp",
      // location
      currentJobLocation: "Chennai", preferredJobLocation: "Bengaluru",
      // CTC
      currentCtc: "12 LPA", expectedCtc: "18 LPA",
      // other multi-word profile fields
      currentCompany: "Globex", relevantExperience: "4", reasonForJobChange: "Growth",
      // notice period (serving branch)
      servingNoticePeriod: "yes", lastWorkingDate: "2026-11-15", buyout: false,
      // offers
      holdingOffer: "yes", totalOffers: "2", highestPackage: "26.5",
    });
    expect(payload).not.toHaveProperty("periodOfNotice");
    expect(typeof payload.resume).toBe("string");
    expectNoLegacyKeys(payload);
    // the Application is still created separately, unchanged
    const [, appPayload] = post.mock.calls.find(([path]) => path === "/applications");
    expect(appPayload).toEqual({ candidateId: 42, jobId: JOB_A, source: "PORTAL" });
  });

  it("create: the not-serving branch sends periodOfNotice and no lastWorkingDate", async () => {
    mockJobsAndSearch([{ id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" }]);
    const post = vi.spyOn(api, "post").mockResolvedValue({ status: "success", message: null, data: { id: 42 } });

    renderNew();
    await screen.findByDisplayValue("Acme Corp");
    await fillIdentity();
    await choosePill("serving_notice_period", "No");
    await userEvent.type(field("period_of_notice"), "30 days");
    await submitCreate();

    await waitFor(() => expect(post).toHaveBeenCalledWith("/candidates", expect.any(Object)));
    const [, payload] = post.mock.calls.find(([path]) => path === "/candidates");
    expect(payload).toMatchObject({ servingNoticePeriod: "no", periodOfNotice: "30 days" });
    expect(payload).not.toHaveProperty("lastWorkingDate");
    expect(payload).not.toHaveProperty("totalOffers");
    expectNoLegacyKeys(payload);
  });

  it("edit: loads the camelCase CandidateResponse into the form", async () => {
    renderEdit(JAVA_CANDIDATE);

    await screen.findByDisplayValue("Existing Person");
    expect(field("current_company")).toHaveValue("Globex");
    expect(field("current_job_location")).toHaveValue("Chennai");
    expect(field("preferred_job_location")).toHaveValue("Bengaluru");
    expect(field("relevant_experience")).toHaveValue("4");
    expect(field("reason_for_job_change")).toHaveValue("Growth");
    expect(field("current_ctc")).toHaveValue("12 LPA");
    expect(field("expected_ctc")).toHaveValue("18 LPA");
    expect(field("linkedin")).toHaveValue("https://linkedin.com/in/existing");
    expect(field("last_working_date")).toHaveValue("2026-11-15");
    expect(field("total_offers")).toHaveValue("2");
    expect(field("highest_package")).toHaveValue("26.5");
    const notice = document.querySelector('.pillset[data-fk="serving_notice_period"]');
    expect(within(notice).getByRole("button", { name: "Yes" })).toHaveClass("on");
    const offer = document.querySelector('.pillset[data-fk="holding_offer"]');
    expect(within(offer).getByRole("button", { name: "Yes" })).toHaveClass("on");
  });

  it("edit: saving an unchanged candidate puts the loaded values back under camelCase keys", async () => {
    const put = vi.spyOn(api, "put").mockResolvedValue({ status: "success", data: { id: 7 } });
    renderEdit(JAVA_CANDIDATE);

    await screen.findByDisplayValue("Existing Person");
    await userEvent.click(document.querySelector(".req-footbar .btn-primary"));

    await waitFor(() => expect(put).toHaveBeenCalledWith("/candidates/7", expect.any(Object)));
    const [, payload] = put.mock.calls[0];
    expect(payload).toMatchObject({
      name: "Existing Person", email: "existing@example.com", mobile: "9876500000",
      linkedin: "https://linkedin.com/in/existing", remarks: "Strong", position: "Backend Engineer",
      currentCompany: "Globex", currentJobLocation: "Chennai", preferredJobLocation: "Bengaluru",
      relevantExperience: "4", reasonForJobChange: "Growth",
      currentCtc: "12 LPA", expectedCtc: "18 LPA",
      servingNoticePeriod: "yes", lastWorkingDate: "2026-11-15", buyout: true,
      holdingOffer: "yes", totalOffers: "2", highestPackage: "26.5",
    });
    expectNoLegacyKeys(payload);
  });

  it("edit: a Python-migrated record with the answer in noticePeriod still shows the not-serving branch", async () => {
    renderEdit({
      ...JAVA_CANDIDATE, servingNoticePeriod: null, noticePeriod: "no",
      lastWorkingDate: null, periodOfNotice: "60 days", holdingOffer: "no", total: null, packageInLpa: null,
    });

    await screen.findByDisplayValue("Existing Person");
    const notice = document.querySelector('.pillset[data-fk="serving_notice_period"]');
    expect(within(notice).getByRole("button", { name: "No" })).toHaveClass("on");
    expect(field("period_of_notice")).toHaveValue("60 days");
    expect(field("last_working_date")).toBeNull();
    expect(field("total_offers")).toBeNull();
  });
});

describe("CandidateForm — Existing Candidate reuse for new/different Job", () => {
  it("reuses existing candidateId and skips POST /candidates when candidate email already exists", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({
          data: {
            items: [
              { id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" },
              { id: JOB_B, role: "QA Engineer", client: "Globex", location: "Chennai", status: "ACTIVE" },
            ],
          },
        });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({
          data: {
            items: [
              { id: 4, name: "Akash", email: "akash@gmail.com", mobile: "9876543210", status: "SCREENING" },
            ],
          },
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/applications") return Promise.resolve({ status: "success", data: { id: "app-new" } });
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue(/Backend Engineer/i);

    await userEvent.type(screen.getByPlaceholderText(/Priya Raman/i), "Akash");
    await userEvent.type(screen.getByPlaceholderText(/name@example.com/i), "akash@gmail.com");
    await userEvent.type(screen.getByPlaceholderText(/98765 43210/), "9876543210");
    await attachResume();

    await userEvent.click(document.querySelector(".req-footbar .btn-primary"));
    await userEvent.click(await waitForModalConfirmButton());

    await waitFor(() => expect(post).toHaveBeenCalledWith("/applications", expect.any(Object)));

    // POST /candidates must NOT be called because candidate 4 already exists
    expect(post).not.toHaveBeenCalledWith("/candidates", expect.any(Object));

    // POST /applications MUST be called with candidateId: 4 and the chosen jobId
    expect(post).toHaveBeenCalledWith("/applications", {
      candidateId: 4,
      jobId: JOB_A,
      source: "PORTAL",
    });

    expect(await screen.findByText("Candidate added")).toBeInTheDocument();
  });

  it("handles duplicate application rejection from Application Service when adding existing candidate to same job", async () => {
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({
          data: {
            items: [
              { id: JOB_A, role: "Backend Engineer", client: "Acme Corp", location: "Remote", status: "ACTIVE" },
            ],
          },
        });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({
          data: {
            items: [
              { id: 4, name: "Akash", email: "akash@gmail.com", mobile: "9876543210", status: "SCREENING" },
            ],
          },
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    const post = vi.spyOn(api, "post").mockImplementation((path) => {
      if (path === "/applications") {
        return Promise.reject(new Error("Candidate has already applied to this job"));
      }
      return Promise.reject(new Error(`unexpected POST ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue(/Backend Engineer/i);

    await userEvent.type(screen.getByPlaceholderText(/Priya Raman/i), "Akash");
    await userEvent.type(screen.getByPlaceholderText(/name@example.com/i), "akash@gmail.com");
    await userEvent.type(screen.getByPlaceholderText(/98765 43210/), "9876543210");
    await attachResume();

    await userEvent.click(document.querySelector(".req-footbar .btn-primary"));
    await userEvent.click(await waitForModalConfirmButton());

    await waitFor(() => expect(post).toHaveBeenCalledWith("/applications", expect.any(Object)));

    // POST /candidates was never called
    expect(post).not.toHaveBeenCalledWith("/candidates", expect.any(Object));

    // Error from Application Service is displayed
    expect(await screen.findByText(/Candidate has already applied to this job/i)).toBeInTheDocument();
  });

  it("searches candidate by email and autofills details into the form except resume", async () => {
    const candidateData = {
      id: 88,
      name: "John Connor",
      email: "john.connor@cyberdyne.com",
      mobile: "9876543210",
      currentCompany: "Resistance Tech",
      position: "Lead Architect",
      experience: "8",
      currentCtc: "25 LPA",
      expectedCtc: "35 LPA",
      skills: "Java, Spring Boot, React",
      servingNoticePeriod: "yes",
      lastWorkingDate: "2026-11-30T00:00:00Z",
    };

    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({
          data: {
            items: [
              { id: JOB_A, role: "Backend Engineer", client: "Google", location: "Bangalore", status: "ACTIVE" },
            ],
          },
        });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({
          data: {
            items: [
              {
                id: 88,
                name: "John Connor",
                email: "john.connor@cyberdyne.com",
                mobile: "9876543210",
                currentCompany: "Resistance Tech",
                position: "Lead Architect",
              },
            ],
          },
        });
      }
      if (path === "/candidates/88") {
        return Promise.resolve({
          data: candidateData,
        });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    renderNew();
    await screen.findByDisplayValue(/Backend Engineer/i);

    // Search input
    const searchInput = screen.getByPlaceholderText(/Enter candidate email/i);
    await userEvent.type(searchInput, "john.connor@cyberdyne.com");

    const searchBtn = screen.getByRole("button", { name: /^search$/i });
    await userEvent.click(searchBtn);

    // Matching candidate appears in results - clicking on the candidate's name/row autofills their details
    const candidateName = await screen.findByText("John Connor");
    expect(candidateName).toBeInTheDocument();

    // Click candidate name
    await userEvent.click(candidateName);

    // Verify fields populated
    await waitFor(() => {
      expect(screen.getByPlaceholderText(/Priya Raman/i)).toHaveValue("John Connor");
    });
    expect(screen.getByPlaceholderText(/name@example.com/i)).toHaveValue("john.connor@cyberdyne.com");
    expect(screen.getByPlaceholderText(/98765 43210/)).toHaveValue("9876543210");
    expect(screen.getByDisplayValue("Resistance Tech")).toBeInTheDocument();
    expect(screen.getByDisplayValue("Lead Architect")).toBeInTheDocument();
    expect(screen.getByDisplayValue("8")).toBeInTheDocument();
    expect(screen.getByDisplayValue("25 LPA")).toBeInTheDocument();
    expect(screen.getByDisplayValue("35 LPA")).toBeInTheDocument();

    // Requirement and client remain preserved
    expect(screen.getByDisplayValue(/Backend Engineer/i)).toBeInTheDocument();
    expect(screen.getByDisplayValue("Google")).toBeInTheDocument();

    // Resume input is still empty
    const fileInput = document.querySelector('input[type="file"]');
    expect(fileInput.files.length).toBe(0);
  });
});

describe("CandidateForm — Recruiter requirement filtering", () => {
  it("requests only assigned requirements for RECRUITER role and filters out unassigned jobs", async () => {
    currentAuth = {
      has: () => true,
      role: "RECRUITER",
      user: { id: 24, name: "Priya Sharma", username: "priya" },
    };

    let requestedJobsPath = null;
    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        requestedJobsPath = path;
        return Promise.resolve({
          data: {
            items: [
              {
                id: JOB_A,
                role: "Frontend Developer",
                client: "Google",
                location: "Bangalore",
                status: "ACTIVE",
                recruiters: [{ recruiterUserId: 24 }],
              },
              {
                id: JOB_B,
                role: "Network Executive",
                client: "Microsoft",
                location: "Bangalore",
                status: "ACTIVE",
                recruiters: [{ recruiterUserId: 25 }], // Not assigned to recruiter 24
              },
            ],
          },
        });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({ data: { items: [] } });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    renderNew();

    // Verify GET /jobs included recruiterUserId=24 in query string
    await waitFor(() => expect(requestedJobsPath).toContain("recruiterUserId=24"));

    // Assigned job should be present
    expect(await screen.findByText(/Frontend Developer/i)).toBeInTheDocument();

    // Unassigned job should be filtered out
    expect(screen.queryByText(/Network Executive/i)).not.toBeInTheDocument();
  });

  it("redirects to /candidates with a clear message if a recruiter has no assigned requirements", async () => {
    currentAuth = {
      has: () => true,
      role: "RECRUITER",
      user: { id: 26, name: "Sneha Patel", username: "sneha" },
    };

    vi.spyOn(api, "get").mockImplementation((path) => {
      if (path.startsWith("/jobs")) {
        return Promise.resolve({ data: { items: [] } });
      }
      if (path.startsWith("/candidates/search")) {
        return Promise.resolve({ data: { items: [] } });
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    renderNew();

    // Should display toast about no active requirements assigned
    expect(
      await screen.findByText(/No active requirements assigned to you/i)
    ).toBeInTheDocument();
  });
});

