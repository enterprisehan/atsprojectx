import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import RequirementForm from "../RequirementForm.jsx";
import { api } from "../../lib/api.js";
import { ModalProvider } from "../../state/ModalContext.jsx";
import { ToastProvider } from "../../state/ToastContext.jsx";

vi.mock("../../state/AuthContext.jsx", () => ({ useAuth: () => ({ has: () => true }) }));

const JOB_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";

// The tenant's configured options. Codes and labels are test DATA; the form must
// render exactly these, so nothing can come from a list baked into the frontend.
const CATEGORIES = [
  { code: "PRICING_MODEL", label: "Pricing models", selection: "SINGLE", requiredForFreelancer: true,
    attributeSchema: { budgetUnit: { type: "enum", values: [
      { code: "HOUR", label: "per hour" }, { code: "PROJECT", label: "for the whole project" }] } } },
  { code: "PAYMENT_BASIS", label: "Payment bases", selection: "SINGLE", requiredForFreelancer: true, attributeSchema: {} },
  { code: "ENGAGEMENT_TYPE", label: "Engagement types", selection: "SINGLE", requiredForFreelancer: false, attributeSchema: {} },
  { code: "AVAILABILITY", label: "Availability", selection: "MULTIPLE", requiredForFreelancer: false, attributeSchema: {} },
];
const OPTIONS = {
  PRICING_MODEL: [
    { code: "TM", label: "Time & material", active: true, attributes: { budgetUnit: "HOUR", requiresHoursPerWeek: true } },
    { code: "OLD_MODEL", label: "Old model", active: false, attributes: { budgetUnit: "HOUR" } },
    { code: "LUMP", label: "Lump sum", active: true, attributes: { budgetUnit: "PROJECT", allowsMilestones: true } },
  ],
  PAYMENT_BASIS: [{ code: "SHEETS", label: "Timesheets", active: true, attributes: {} }],
  ENGAGEMENT_TYPE: [{ code: "PROJ", label: "Project work", active: true, attributes: {} }],
  AVAILABILITY: [{ code: "EVENINGS", label: "Evenings", active: true, attributes: {} }],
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

const baseJob = (overrides = {}) => ({
  id: JOB_ID, client: "HAN Digital", title: "Data Annotator", employmentType: "FULL_TIME", workMode: "ONSITE",
  location: "Chennai", status: "ACTIVE", minExperienceYears: 2, maxExperienceYears: 5, minSalary: 500,
  maxSalary: 900, currency: "INR", numberOfPositions: 1, noticePeriod: "30 Days",
  shiftTimings: "General Shift (9:30 AM - 6:30 PM IST)", requiredSkills: ["Labelling"],
  preferredSkills: ["Python", "OpenCV"], recruiters: [],
  description: "Annotate medical images to a high standard of accuracy and consistency.",
  engagement: null, ...overrides,
});

let job;
let putSpy;

function mockApi() {
  vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === `/jobs/${JOB_ID}`) return Promise.resolve(job);
    if (path.startsWith("/jobs?")) return Promise.resolve({ data: { items: [] } });
    if (path.startsWith("/users/")) return Promise.resolve({ options: [] });
    if (path === "/jobs/option-categories") return Promise.resolve({ status: "success", data: CATEGORIES });
    if (path.startsWith("/jobs/options")) return Promise.resolve({ status: "success", data: OPTIONS });
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  putSpy = vi.spyOn(api, "put").mockResolvedValue(job);
}

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <ToastProvider>
        <ModalProvider>
          <Routes>
            <Route path="/requirements/new" element={<RequirementForm />} />
            <Route path="/requirements/:id/edit" element={<RequirementForm />} />
            <Route path="/requirements" element={<div>list</div>} />
          </Routes>
        </ModalProvider>
      </ToastProvider>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.restoreAllMocks();
  try { localStorage.clear(); } catch { /* ignore */ }
  job = baseJob();
  mockApi();
});

describe("RequirementForm — freelancer sections and preferred skills", () => {
  it("a full-time job shows no freelancer sections, loads no options, and keeps its preferred skills on save", async () => {
    const user = userEvent.setup();
    renderAt(`/requirements/${JOB_ID}/edit`);
    await screen.findByDisplayValue("Data Annotator");
    expect(screen.queryByRole("region", { name: "Engagement and pricing" })).not.toBeInTheDocument();
    // Only the general form options load; no freelancer category is requested.
    expect(api.get.mock.calls.some(([p]) => p.includes("PRICING_MODEL"))).toBe(false);
    expect(screen.getByText("Python")).toBeInTheDocument();

    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);
    await waitFor(() => expect(putSpy).toHaveBeenCalled());
    const payload = putSpy.mock.calls[0][1];
    expect(payload.preferredSkills).toEqual(["Python", "OpenCV"]);
    expect(payload.engagement).toBeNull();
  });

  it("a freelancer job renders the configured options (and its inactive saved choice) and saves codes", async () => {
    job = baseJob({
      employmentType: "FREELANCER",
      engagement: {
        pricingModel: { code: "OLD_MODEL", label: "Old model", active: false, attributes: {} },
        paymentBasis: { code: "SHEETS", label: "Timesheets", active: true }, engagementType: null,
        availability: [{ code: "EVENINGS", label: "Evenings", active: true }], budgetUnit: { code: "HOUR", label: "per hour" },
        expectedHoursPerWeek: 20, projectOverview: "Label a dataset", projectScope: null,
        deliverables: ["Labels"], acceptanceCriteria: [], milestones: [],
        expectedStartDate: "2026-12-01", expectedEndDate: null, engagementOngoing: true,
        timezoneOverlap: null, availabilityNotes: null,
      },
    });
    mockApi();
    const user = userEvent.setup();
    renderAt(`/requirements/${JOB_ID}/edit`);

    expect(await screen.findByRole("region", { name: "Engagement and pricing" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Time & material" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Old model (inactive)" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Project work" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Evenings" })).toBeInTheDocument();
    expect(screen.getByDisplayValue("Label a dataset")).toBeInTheDocument();

    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);
    await waitFor(() => expect(putSpy).toHaveBeenCalled());
    const payload = putSpy.mock.calls[0][1];
    expect(payload.employmentType).toBe("FREELANCER");
    expect(payload.engagement).toMatchObject({
      // OLD_MODEL is not configured to need hours, so the (hidden) saved value is not sent.
      pricingModel: "OLD_MODEL", paymentBasis: "SHEETS", availability: ["EVENINGS"], expectedHoursPerWeek: null,
      projectOverview: "Label a dataset", deliverables: ["Labels"], expectedStartDate: "2026-12-01",
      engagementOngoing: true, expectedEndDate: null,
    });
    expect(payload.preferredSkills).toEqual(["Python", "OpenCV"]);
  });

  it("choosing Freelancer on a new requirement shows the sections; switching back hides them", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await user.click(await screen.findByRole("button", { name: "Freelancer" }));
    expect(await screen.findByRole("region", { name: "Engagement and pricing" })).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Time & material" })).toBeInTheDocument();
    // Inactive options are not offered for a new requirement.
    expect(screen.queryByRole("button", { name: /Old model/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Time & material" }));
    expect(screen.getAllByText(/per hour/).length).toBeGreaterThan(0);

    await user.click(screen.getByRole("button", { name: "Full-time" }));
    expect(screen.queryByRole("region", { name: "Engagement and pricing" })).not.toBeInTheDocument();
  });

  it("replaces the employee compensation section with Engagement & pricing, and hides employee-only fields", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await screen.findByRole("heading", { name: /Experience & annual ctc/i });
    expect(screen.getByText("Hiring level *")).toBeInTheDocument();
    expect(screen.getByText("Notice period *")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Freelancer" }));
    expect(await screen.findByRole("heading", { name: "Engagement & pricing" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: /^Experience &/ })).not.toBeInTheDocument();
    expect(screen.queryByText("Hiring level *")).not.toBeInTheDocument();
    expect(screen.queryByText("Notice period *")).not.toBeInTheDocument();
    expect(screen.queryByText("Shift timings *")).not.toBeInTheDocument();
    expect(screen.getByLabelText("Minimum relevant experience (yrs)")).toBeInTheDocument();
    for (const heading of ["Project scope", "Timeline & availability", "Openings", "Skills & experience"]) {
      expect(screen.getByRole("heading", { name: heading })).toBeInTheDocument();
    }
    // Completion checklist uses freelancer wording.
    const checklist = within(document.querySelector(".req-check"));
    for (const item of ["Engagement & pricing", "Indicative budget", "Project scope", "Timeline & availability",
      "Skills & experience"]) {
      expect(checklist.getByText(item)).toBeInTheDocument();
    }
    for (const item of ["Shift timings", "Notice period", "Experience", "Budget range", "Milestones"]) {
      expect(checklist.queryByText(item)).not.toBeInTheDocument();
    }
  });

  it("asks for hours only when the selected model is configured to need them, and labels the budget unit", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await user.click(await screen.findByRole("button", { name: "Freelancer" }));
    await user.click(await screen.findByRole("button", { name: "Lump sum" }));
    expect(screen.queryByLabelText("Expected hours per week *")).not.toBeInTheDocument();
    expect(screen.getAllByText(/for the whole project/).length).toBeGreaterThan(0);

    await user.click(screen.getByRole("button", { name: "Time & material" }));
    expect(screen.getByLabelText("Expected hours per week *")).toBeInTheDocument();
    expect(screen.getAllByText(/per hour/).length).toBeGreaterThan(0);
  });

  it("clears the budget when the pricing model changes unit, and shows freelance details in the live preview", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await user.click(await screen.findByRole("button", { name: "Freelancer" }));
    await user.click(await screen.findByRole("button", { name: "Time & material" }));
    await user.type(document.querySelector('[data-fk="budget_min"]'), "500");
    await user.selectOptions(screen.getByLabelText(/Payment basis/), "SHEETS");

    const preview = screen.getByLabelText("Freelance preview");
    expect(preview).toHaveTextContent("Time & material");
    expect(preview).toHaveTextContent("Timesheets");
    expect(preview).toHaveTextContent("per hour");

    await user.click(screen.getByRole("button", { name: "Lump sum" }));
    expect(document.querySelector('[data-fk="budget_min"]')).toHaveValue("");
    expect(screen.getByRole("status")).toHaveTextContent(/for the whole project/);
  });

  it("switching away from Freelancer and back keeps the engagement, but a Full-time save never sends it", async () => {
    const user = userEvent.setup();
    renderAt(`/requirements/${JOB_ID}/edit`);
    await screen.findByDisplayValue("Data Annotator");
    await user.click(screen.getByRole("button", { name: "Freelancer" }));
    await user.type(await screen.findByLabelText("Project overview *"), "Kept across switches");
    await user.click(screen.getByRole("button", { name: "Full-time" }));
    expect(screen.queryByLabelText("Project overview *")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Freelancer" }));
    expect(await screen.findByLabelText("Project overview *")).toHaveValue("Kept across switches");

    // Back to Full-time with a full employee budget: the engagement stays out of the payload.
    await user.click(screen.getByRole("button", { name: "Full-time" }));
    await user.type(document.querySelector('[data-fk="budget_min"]'), "500");
    await user.type(document.querySelector('[data-fk="budget_max"]'), "900");
    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);
    await waitFor(() => expect(putSpy).toHaveBeenCalled());
    const payload = putSpy.mock.calls[0][1];
    expect(payload.engagement).toBeNull();
    expect(payload.noticePeriod).toBe("30 Days");
    expect(payload.maxExperienceYears).toBe(5);
  });

  it("a freelancer save sends no employee-only fields", async () => {
    job = baseJob({
      employmentType: "FREELANCER", minExperienceYears: 3, maxExperienceYears: null, noticePeriod: null, shiftTimings: null,
      engagement: {
        pricingModel: { code: "LUMP", label: "Lump sum", active: true, attributes: {} },
        paymentBasis: { code: "SHEETS", label: "Timesheets", active: true }, engagementType: null, availability: [],
        budgetUnit: { code: "PROJECT", label: "for the whole project" }, expectedHoursPerWeek: null,
        projectOverview: "O", projectScope: null, deliverables: ["D"], acceptanceCriteria: [], milestones: [],
        expectedStartDate: "2026-12-01", expectedEndDate: "2027-01-31", engagementOngoing: false,
        timezoneOverlap: "IST", availabilityNotes: null,
      },
    });
    mockApi();
    const user = userEvent.setup();
    renderAt(`/requirements/${JOB_ID}/edit`);
    await screen.findByRole("heading", { name: "Engagement & pricing" });
    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);
    await waitFor(() => expect(putSpy).toHaveBeenCalled());
    const payload = putSpy.mock.calls[0][1];
    expect(payload).toMatchObject({ noticePeriod: null, shiftTimings: null, minExperienceYears: 3,
      maxExperienceYears: null, contractDurationMonths: null });
    expect(payload.engagement).toMatchObject({ pricingModel: "LUMP", expectedEndDate: "2027-01-31",
      engagementOngoing: false, expectedHoursPerWeek: null });
  });

  it("shows milestones only for a pricing model configured to use them, and never sends hidden ones", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await user.click(await screen.findByRole("button", { name: "Freelancer" }));
    await user.click(await screen.findByRole("button", { name: "Time & material" }));
    expect(screen.queryByRole("heading", { name: "Milestones & payment" })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Lump sum" }));
    expect(screen.getByRole("heading", { name: "Milestones & payment" })).toBeInTheDocument();
    expect(within(document.querySelector(".req-check")).getByText("Milestones")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /add milestone/i }));
    expect(screen.getAllByTestId("milestone-row")).toHaveLength(1);

    // Back to a model without milestones: the section hides and its rows are not submitted.
    await user.click(screen.getByRole("button", { name: "Time & material" }));
    expect(screen.queryByTestId("milestone-row")).not.toBeInTheDocument();
    const { toEngagementPayload } = await import("../../lib/freelancerEngagement.js");
    const opts = { byCode: (cat, code) => (OPTIONS[cat] || []).find((o) => o.code === code) };
    expect(toEngagementPayload({ ...(await import("../../lib/freelancerEngagement.js")).BLANK_ENGAGEMENT,
      pricingModel: "TM", milestones: [{ description: "x", targetDate: "", kind: "percentage", value: "100",
        paymentConditions: "" }] }, opts).milestones).toEqual([]);
  });

  it("offers currencies, notice periods and shifts from configuration, and keeps free text", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await screen.findByRole("heading", { name: /Experience & annual ctc/i });
    // Currency and shift default to the first configured value; the notice period
    // to the one configured as the experienced-hire default.
    await waitFor(() => expect(document.querySelector('[data-fk="notice_period"]')).toHaveValue("30 Days"));
    expect(document.querySelector('[data-fk="shift_timings"]')).toHaveValue("General (9 AM – 6 PM)");
    expect(screen.getByRole("option", { name: "INR (₹)" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "USD ($)" })).toBeInTheDocument();
    expect([...document.querySelectorAll("#notice-options option")].map((o) => o.value))
      .toEqual(["Immediate", "15 Days", "30 Days"]);
    // Suggestions only: anything else can still be typed.
    const notice = document.querySelector('[data-fk="notice_period"]');
    await user.clear(notice);
    await user.type(notice, "Negotiable");
    expect(notice).toHaveValue("Negotiable");
  });

  it("switches the default notice period to the configured fresher default for freshers and interns", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await screen.findByRole("heading", { name: /Experience & annual ctc/i });
    const notice = () => document.querySelector('[data-fk="notice_period"]');
    await waitFor(() => expect(notice()).toHaveValue("30 Days"));

    // Fresher: the untouched default becomes Immediate.
    await user.click(screen.getByRole("button", { name: "Fresher" }));
    expect(notice()).toHaveValue("Immediate");

    // Internship flips an experienced role to Fresher, and the default with it.
    await user.click(screen.getByRole("button", { name: "Experienced" }));
    await user.clear(notice());
    await user.type(notice(), "30 Days");
    await user.click(screen.getByRole("button", { name: "Internship" }));
    expect(screen.getByRole("button", { name: "Fresher" })).toHaveClass("on");
    expect(notice()).toHaveValue("Immediate");
  });

  it("keeps a notice period the user chose when the role becomes a fresher role", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");
    await screen.findByRole("heading", { name: /Experience & annual ctc/i });
    const notice = () => document.querySelector('[data-fk="notice_period"]');
    await waitFor(() => expect(notice()).toHaveValue("30 Days"));
    await user.clear(notice());
    await user.type(notice(), "15 Days");
    await user.click(screen.getByRole("button", { name: "Fresher" }));
    expect(notice()).toHaveValue("15 Days");
  });
});
