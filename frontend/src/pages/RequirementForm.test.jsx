import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
const put = vi.fn();
const patch = vi.fn();
let modalRender = null;

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), post: (...a) => post(...a), put: (...a) => put(...a), patch: (...a) => patch(...a) },
}));
vi.mock("../state/AuthContext.jsx", () => ({ useAuth: () => ({ has: () => true }) }));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => vi.fn() }));
vi.mock("../state/ModalContext.jsx", () => ({
  useModal: () => ({ openModal: (fn) => { modalRender = fn; } }),
}));

import RequirementForm from "./RequirementForm.jsx";

// Auth Service's actual picker bodies: bare (no { status, data } envelope),
// camelCase matchedDepartment, `active` rather than `is_active`.
const RECRUITER_OPTIONS = {
  options: [
    { id: 21, name: "Asha Rao", username: "asha", email: "asha@x.test", active: true, department: "Annotation" },
    { id: 22, name: "Ravi Kumar", username: "ravi", email: "ravi@x.test", active: true, department: null },
    { id: 23, name: "Old Account", username: "old", email: "old@x.test", active: false, department: null },
  ],
  matchedDepartment: false,
};
const HM_OPTIONS = {
  options: [{ id: 5, name: "Meera Iyer", username: "meera", email: "meera@x.test", active: true, department: "Annotation" }],
  matchedDepartment: true,
};

// Job Service's bare JobResponse from GET /jobs/{id}.
const JOB = {
  id: "8d0e7a8e-0000-4000-8000-000000000001",
  client: "Han Digital", title: "Process Associate", department: "Annotation",
  description: "Label and review image annotation batches against the client guideline.",
  status: "ACTIVE", location: "Chennai", employmentType: "FULL_TIME", workMode: "ONSITE",
  minExperienceYears: 1, maxExperienceYears: 3, minSalary: 300000, maxSalary: 450000, currency: "INR",
  noticePeriod: "30 Days", shiftTimings: "General (9 AM – 6 PM)", numberOfPositions: 2,
  requiredSkills: ["Annotation"], hiringManagerUserId: 5,
  recruiters: [{ recruiterUserId: 21 }, { recruiterUserId: 22 }],
};

// V19: freelancer requisitions take engagement details, chosen from the tenant's
// configured options (test data here; nothing in the form hard-codes them).
const OPTION_CATEGORIES = [
  { code: "PRICING_MODEL", label: "Pricing models", selection: "SINGLE", requiredForFreelancer: true,
    attributeSchema: { budgetUnit: { type: "enum", values: [{ code: "HOUR", label: "per hour" }] } } },
  { code: "PAYMENT_BASIS", label: "Payment bases", selection: "SINGLE", requiredForFreelancer: true, attributeSchema: {} },
];
const JOB_OPTIONS = {
  PRICING_MODEL: [{ code: "TM", label: "Time & material", active: true, attributes: { budgetUnit: "HOUR" } }],
  PAYMENT_BASIS: [{ code: "SHEETS", label: "Timesheets", active: true, attributes: {} }],
  // V20: currencies, notice periods and shift timings are configured options too.
  CURRENCY: [{ code: "INR", label: "INR", active: true, attributes: { symbol: "₹" } },
    { code: "USD", label: "USD", active: true, attributes: { symbol: "$" } }],
  // Defaults are flags, not positions: neither default is the first option.
  NOTICE_PERIOD: [
    { code: "IMMEDIATE", label: "Immediate", active: true, attributes: { defaultForFreshers: true } },
    { code: "DAYS_15", label: "15 Days", active: true, attributes: {} },
    { code: "DAYS_30", label: "30 Days", active: true, attributes: { defaultForExperienced: true } },
  ],
  SHIFT_TIMING: [{ code: "GENERAL", label: "General (9 AM – 6 PM)", active: true, attributes: {} }],
};
const FREELANCER_ENGAGEMENT = {
  pricingModel: { code: "TM", label: "Time & material", active: true, attributes: {} },
  paymentBasis: { code: "SHEETS", label: "Timesheets", active: true }, engagementType: null, availability: [],
  budgetUnit: { code: "HOUR", label: "per hour" }, expectedHoursPerWeek: null, projectOverview: "Label batches",
  projectScope: null, deliverables: ["Labelled batches"], acceptanceCriteria: [], milestones: [],
  expectedStartDate: "2026-12-01", expectedEndDate: null, engagementOngoing: true,
  timezoneOverlap: null, availabilityNotes: null,
};

function routeGet(path) {
  if (path === "/jobs/option-categories") return Promise.resolve({ status: "success", data: OPTION_CATEGORIES });
  if (path.startsWith("/jobs/options")) return Promise.resolve({ status: "success", data: JOB_OPTIONS });
  if (path.startsWith("/users/recruiter-options")) return Promise.resolve(RECRUITER_OPTIONS);
  if (path.startsWith("/users/hiring-manager-options")) return Promise.resolve(HM_OPTIONS);
  if (path === `/jobs/${JOB.id}`) return Promise.resolve(JOB);
  if (path.startsWith("/jobs?")) return Promise.resolve({ status: "success", data: { items: [] } });
  return Promise.reject(new Error(`unexpected GET ${path}`));
}

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/requirements/new" element={<RequirementForm />} />
        <Route path="/requirements/:id/edit" element={<RequirementForm />} />
        <Route path="/requirements" element={<div>list page</div>} />
      </Routes>
    </MemoryRouter>,
  );
}

const hmSelect = () => screen.getByRole("option", { name: "— Unassigned (assign later) —" }).closest("select");

beforeEach(() => {
  get.mockReset(); post.mockReset(); put.mockReset(); patch.mockReset();
  get.mockImplementation(routeGet);
  modalRender = null;
  localStorage.clear();
});

describe("RequirementForm — create assigns by integer user id", () => {
  beforeEach(() => {
    // Everything except the assignment, restored through the page's own draft feature.
    localStorage.setItem("han_ats_requirement_draft", JSON.stringify({
      client: "Han Digital", role: "Process Associate", department: "Annotation", location: "Chennai",
      experience_min: "1", experience_max: "3", budget_min: "300000", budget_max: "450000",
      skills: ["Annotation"], detailed_jd: JOB.description,
    }));
  });

  it("populates both pickers from the bare Auth Service response", async () => {
    renderAt("/requirements/new");
    expect(await screen.findByRole("option", { name: "Meera Iyer (@meera)" })).toBeInTheDocument();
    expect(screen.getByRole("checkbox", { name: /Asha Rao/ })).toBeEnabled();
    expect(screen.getByRole("checkbox", { name: /Ravi Kumar/ })).toBeEnabled();
    // `active: false` keeps the account visible but unselectable.
    expect(screen.getByRole("checkbox", { name: /Old Account/ })).toBeDisabled();
    expect(get).toHaveBeenCalledWith("/users/recruiter-options?department=Annotation");
    expect(get).toHaveBeenCalledWith("/users/hiring-manager-options?department=Annotation");
  });

  it("honours matchedDepartment per picker", async () => {
    renderAt("/requirements/new");
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    expect(screen.getByText("No recruiters are tagged as Annotation yet — showing everyone.")).toBeInTheDocument();
    expect(screen.queryByText("No hiring managers are tagged as Annotation yet — showing everyone.")).not.toBeInTheDocument();
  });

  it("posts hiringManagerUserId and recruiterUserIds as integers", async () => {
    const user = userEvent.setup();
    post.mockResolvedValue({ ...JOB, status: "ACTIVE" });
    renderAt("/requirements/new");
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });

    await user.selectOptions(hmSelect(), "5");
    await user.click(screen.getByRole("checkbox", { name: /Asha Rao/ }));
    await user.click(screen.getByRole("checkbox", { name: /Ravi Kumar/ }));
    await user.click(screen.getAllByRole("button", { name: "Post Requirement" })[0]);

    const { container } = render(modalRender(() => {}));
    await user.click(within(container).getByRole("button", { name: "Post Requirement" }));

    await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
    const [path, payload] = post.mock.calls[0];
    expect(path).toBe("/jobs");
    expect(payload.hiringManagerUserId).toBe(5);
    expect(payload.recruiterUserIds).toEqual([21, 22]);
    expect(payload).not.toHaveProperty("recruiter");
    expect(payload).not.toHaveProperty("hiring_manager");
    // No status is sent and no follow-up workflow call is made: Job Service
    // persists the new job as ACTIVE by itself (there is no approval step).
    expect(payload).not.toHaveProperty("status");
    expect(payload).not.toHaveProperty("job_status");
    expect(patch).not.toHaveBeenCalled();
  });
});

describe("RequirementForm — internal lifecycle actions", () => {
  function editJobWithStatus(status) {
    get.mockImplementation((path) =>
      path === `/jobs/${JOB.id}` ? Promise.resolve({ ...JOB, status }) : routeGet(path));
    renderAt(`/requirements/${JOB.id}/edit`);
    return screen.findByDisplayValue("Process Associate");
  }

  it("shows the business label for an ACTIVE job", async () => {
    await editJobWithStatus("ACTIVE");
    expect(screen.getAllByText("Active").length).toBeGreaterThan(0);
  });

  it("Hold and Close send HOLD / CLOSED through PATCH /status", async () => {
    const user = userEvent.setup();
    patch.mockResolvedValueOnce({ ...JOB, status: "HOLD" });
    await editJobWithStatus("ACTIVE");

    await user.click(screen.getByRole("button", { name: /Hold Job/ }));
    await waitFor(() => expect(patch).toHaveBeenCalledWith(`/jobs/${JOB.id}/status`, { status: "HOLD" }));

    patch.mockResolvedValueOnce({ ...JOB, status: "CLOSED" });
    await user.click(screen.getByRole("button", { name: /Close Job/ }));
    await waitFor(() => expect(patch).toHaveBeenCalledWith(`/jobs/${JOB.id}/status`, { status: "CLOSED" }));
    expect(post).not.toHaveBeenCalled();
  });

  it("Resume on a held job sends ACTIVE through PATCH /status", async () => {
    const user = userEvent.setup();
    patch.mockResolvedValue({ ...JOB, status: "ACTIVE" });
    await editJobWithStatus("HOLD");

    await user.click(screen.getAllByRole("button", { name: /Resume Job/ })[0]);
    await waitFor(() => expect(patch).toHaveBeenCalledWith(`/jobs/${JOB.id}/status`, { status: "ACTIVE" }));
  });

  it("Reopen on a closed job uses the explicit reopen action, never PATCH /status", async () => {
    const user = userEvent.setup();
    post.mockResolvedValue({ ...JOB, status: "ACTIVE" });
    await editJobWithStatus("CLOSED");

    expect(screen.queryByRole("button", { name: /Hold Job/ })).not.toBeInTheDocument();
    await user.click(screen.getAllByRole("button", { name: /Reopen Job/ })[0]);

    await waitFor(() => expect(post).toHaveBeenCalledWith(`/jobs/${JOB.id}/reopen`));
    expect(patch).not.toHaveBeenCalled();
  });

  it("offers no lifecycle actions for an archived job", async () => {
    await editJobWithStatus("ARCHIVED");

    for (const name of [/Hold/, /Resume/, /Close/, /Reopen/]) {
      expect(screen.queryByRole("button", { name })).not.toBeInTheDocument();
    }
  });
});

describe("RequirementForm — employment types round-trip (P0)", () => {
  const FIXED_TERM = ["CONTRACT", "INTERNSHIP"];

  async function saveUnchanged(employmentType) {
    const user = userEvent.setup();
    const job = {
      ...JOB, employmentType, contractDurationMonths: FIXED_TERM.includes(employmentType) ? 6 : null,
      engagement: employmentType === "FREELANCER" ? FREELANCER_ENGAGEMENT : null,
    };
    get.mockImplementation((path) => (path === `/jobs/${JOB.id}` ? Promise.resolve(job) : routeGet(path)));
    put.mockResolvedValue(job);
    renderAt(`/requirements/${JOB.id}/edit`);
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    await screen.findByDisplayValue("Process Associate");

    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);
    await waitFor(() => expect(put).toHaveBeenCalled());
    return put.mock.calls[0][1];
  }

  it.each(["FULL_TIME", "PART_TIME", "CONTRACT", "CONSULTANT", "INTERNSHIP", "TEMPORARY", "FREELANCER"])(
    "saving an unchanged %s requisition sends the same type back",
    async (employmentType) => {
      const payload = await saveUnchanged(employmentType);
      expect(payload.employmentType).toBe(employmentType);
      expect(payload.contractDurationMonths).toBe(FIXED_TERM.includes(employmentType) ? 6 : null);
    },
  );

  it("shows a stored TEMPORARY requisition as Temporary, not Freelancer", async () => {
    get.mockImplementation((path) =>
      path === `/jobs/${JOB.id}` ? Promise.resolve({ ...JOB, employmentType: "TEMPORARY" }) : routeGet(path));
    renderAt(`/requirements/${JOB.id}/edit`);
    await screen.findByDisplayValue("Process Associate");

    expect(screen.getByRole("button", { name: "Temporary" })).toHaveClass("on");
    expect(screen.getByRole("button", { name: "Freelancer" })).not.toHaveClass("on");
    // Editing a Temporary requisition warns about HRMS onboarding but still saves (P0 review decision 3).
    expect(screen.getByRole("note")).toHaveTextContent(/HRMS onboarding is not yet supported for Temporary hires/);
  });

  it("warns about HRMS onboarding only while Temporary is selected", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    expect(screen.queryByText(/HRMS onboarding is not yet supported/)).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Temporary" }));
    expect(screen.getByRole("note")).toHaveTextContent(/HRMS onboarding is not yet supported for Temporary hires/);

    await user.click(screen.getByRole("button", { name: "Freelancer" }));
    expect(screen.queryByText(/HRMS onboarding is not yet supported/)).not.toBeInTheDocument();
  });

  it.each([["Freelancer", "FREELANCER"], ["Temporary", "TEMPORARY"]])(
    "posting a new %s requisition sends %s",
    async (label, employmentType) => {
      localStorage.setItem("han_ats_requirement_draft", JSON.stringify({
        client: "Han Digital", role: "Process Associate", department: "Annotation", location: "Chennai",
        experience_min: "1", experience_max: "3", budget_min: "300000", budget_max: "450000",
        skills: ["Annotation"], detailed_jd: JOB.description,
        // A freelancer requisition also needs its engagement details (V19).
        eng: {
          pricingModel: "TM", paymentBasis: "SHEETS", engagementType: "", availability: [], hours: "",
          overview: "Label batches", scope: "", deliverables: ["Labelled batches"], acceptance: [""],
          milestones: [], start: "2026-12-01", end: "", ongoing: true, timezone: "", availabilityNotes: "",
        },
      }));
      const user = userEvent.setup();
      post.mockResolvedValue({ ...JOB, employmentType });
      renderAt("/requirements/new");
      await screen.findByRole("option", { name: "Meera Iyer (@meera)" });

      await user.click(screen.getByRole("button", { name: label }));
      if (employmentType === "FREELANCER") {
        // Crossing from an employee type clears the budget (it means something else);
        // the freelancer budget is entered again, in the pricing model's unit.
        expect(screen.getByRole("status")).toHaveTextContent(/Budget cleared/);
        await user.type(document.querySelector('[data-fk="budget_min"]'), "500");
        await user.type(document.querySelector('[data-fk="budget_max"]'), "900");
      }
      await user.selectOptions(hmSelect(), "5");
      await user.click(screen.getByRole("checkbox", { name: /Asha Rao/ }));
      await user.click(screen.getAllByRole("button", { name: "Post Requirement" })[0]);
      const { container } = render(modalRender(() => {}));
      const warned = within(container).queryByText(/HRMS onboarding is not yet supported for Temporary hires/);
      if (employmentType === "TEMPORARY") expect(warned).toBeInTheDocument();
      else expect(warned).not.toBeInTheDocument();
      // The warning never blocks the post.
      await user.click(within(container).getByRole("button", { name: "Post Requirement" }));

      await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
      const payload = post.mock.calls[0][1];
      expect(payload.employmentType).toBe(employmentType);
      expect(payload.contractDurationMonths).toBeNull();
      if (employmentType === "FREELANCER") {
        expect(payload.engagement).toMatchObject({ pricingModel: "TM", paymentBasis: "SHEETS" });
      } else {
        expect(payload.engagement).toBeNull();
      }
    },
  );
});

describe("RequirementForm — edit without router state", () => {
  it("loads the bare GET /jobs/{id} body and shows existing assignments", async () => {
    renderAt(`/requirements/${JOB.id}/edit`);
    expect(await screen.findByDisplayValue("Process Associate")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith(`/jobs/${JOB.id}`);
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    expect(hmSelect()).toHaveValue("5");
    expect(screen.getByRole("checkbox", { name: /Asha Rao/ })).toBeChecked();
    expect(screen.getByRole("checkbox", { name: /Ravi Kumar/ })).toBeChecked();
    expect(screen.getByRole("button", { name: "Unassign Asha Rao (@asha)" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Unassign Ravi Kumar (@ravi)" })).toBeInTheDocument();
  });

  it("puts an unchanged assignment back as integer ids", async () => {
    const user = userEvent.setup();
    put.mockResolvedValue(JOB);
    renderAt(`/requirements/${JOB.id}/edit`);
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    await screen.findByDisplayValue("Process Associate");

    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);

    await waitFor(() => expect(put).toHaveBeenCalled());
    const [path, payload] = put.mock.calls[0];
    expect(path).toBe(`/jobs/${JOB.id}`);
    expect(payload.hiringManagerUserId).toBe(5);
    expect(payload.recruiterUserIds).toEqual([21, 22]);
  });

  it("clears the hiring manager and drops one recruiter", async () => {
    const user = userEvent.setup();
    put.mockResolvedValue({ ...JOB, hiringManagerUserId: null, recruiters: [{ recruiterUserId: 22 }] });
    renderAt(`/requirements/${JOB.id}/edit`);
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    await screen.findByDisplayValue("Process Associate");

    await user.selectOptions(hmSelect(), "");
    await user.click(screen.getByRole("checkbox", { name: /Asha Rao/ }));
    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);

    await waitFor(() => expect(put).toHaveBeenCalled());
    const payload = put.mock.calls[0][1];
    expect(payload.hiringManagerUserId).toBeNull();
    expect(payload.recruiterUserIds).toEqual([22]);
  });
});
