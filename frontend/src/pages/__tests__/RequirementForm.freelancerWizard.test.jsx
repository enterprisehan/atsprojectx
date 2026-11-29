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

const JOB_ID = "550e8400-e29b-41d4-a716-446655440000";

const CATEGORIES = [
  {
    code: "PRICING_MODEL",
    label: "Pricing models",
    selection: "SINGLE",
    requiredForFreelancer: true,
    attributeSchema: {
      budgetUnit: {
        type: "enum",
        values: [
          { code: "HOUR", label: "per hour" },
          { code: "PROJECT", label: "for the whole project" },
          { code: "MONTH", label: "per month" },
        ],
      },
    },
  },
  { code: "PAYMENT_BASIS", label: "Payment bases", selection: "SINGLE", requiredForFreelancer: true, attributeSchema: {} },
  { code: "ENGAGEMENT_TYPE", label: "Engagement types", selection: "SINGLE", requiredForFreelancer: false, attributeSchema: {} },
  { code: "AVAILABILITY", label: "Availability", selection: "MULTIPLE", requiredForFreelancer: false, attributeSchema: {} },
  { code: "CURRENCY", label: "Currencies", selection: "SINGLE", requiredForFreelancer: false, attributeSchema: {} },
  { code: "NOTICE_PERIOD", label: "Notice periods", selection: "SINGLE", requiredForFreelancer: false, attributeSchema: {} },
  { code: "SHIFT_TIMING", label: "Shift timings", selection: "SINGLE", requiredForFreelancer: false, attributeSchema: {} },
];

const OPTIONS = {
  PRICING_MODEL: [
    { code: "HOURLY", label: "Hourly", active: true, attributes: { budgetUnit: "HOUR", requiresHoursPerWeek: true, allowsMilestones: false } },
    { code: "FIXED_PRICE", label: "Fixed price", active: true, attributes: { budgetUnit: "PROJECT", requiresHoursPerWeek: false, allowsMilestones: true } },
    { code: "MILESTONE", label: "Milestone-based", active: true, attributes: { budgetUnit: "PROJECT", requiresHoursPerWeek: false, requiresMilestones: true, allowsMilestones: true } },
    { code: "RETAINER", label: "Retainer", active: true, attributes: { budgetUnit: "MONTH", requiresHoursPerWeek: true, allowsMilestones: false } },
  ],
  PAYMENT_BASIS: [
    { code: "TIMESHEET", label: "Approved timesheets", active: true, attributes: { allowedPricingModels: ["HOURLY", "RETAINER"] } },
    { code: "ON_MILESTONE", label: "On milestone completion", active: true, attributes: { allowedPricingModels: ["MILESTONE", "FIXED_PRICE"] } },
    { code: "MONTHLY_INVOICE", label: "Monthly invoice", active: true, attributes: { allowedPricingModels: ["HOURLY", "RETAINER"] } },
  ],
  ENGAGEMENT_TYPE: [
    { code: "PROJECT_BASED", label: "Project-based", active: true, attributes: {} },
    { code: "STAFF_AUG", label: "Staff augmentation", active: true, attributes: {} },
  ],
  AVAILABILITY: [
    { code: "FULL_TIME", label: "Full-time (40h/wk)", active: true, attributes: {} },
    { code: "PART_TIME", label: "Part-time", active: true, attributes: {} },
  ],
  CURRENCY: [
    { code: "INR", label: "INR", active: true, attributes: { symbol: "₹" } },
    { code: "USD", label: "USD", active: true, attributes: { symbol: "$" } },
  ],
  NOTICE_PERIOD: [{ code: "DAYS_30", label: "30 Days", active: true, attributes: { defaultForExperienced: true } }],
  SHIFT_TIMING: [{ code: "GENERAL", label: "General Shift", active: true, attributes: {} }],
};

const baseFreelancerJob = (overrides = {}) => ({
  id: JOB_ID,
  client: "TechCorp",
  title: "AI Specialist",
  department: "Engineering",
  location: "Bangalore",
  employmentType: "FREELANCER",
  workMode: "REMOTE",
  status: "ACTIVE",
  minExperienceYears: 3,
  maxExperienceYears: null,
  minSalary: 2000,
  maxSalary: 3500,
  currency: "USD",
  numberOfPositions: 2,
  noticePeriod: null,
  shiftTimings: null,
  requiredSkills: ["PyTorch", "Python"],
  preferredSkills: ["Docker"],
  recruiters: [],
  hiringManagerUserId: null,
  description: "Lead implementation of custom AI models and validation pipelines.",
  engagement: {
    pricingModel: { code: "HOURLY", label: "Hourly", active: true, attributes: { budgetUnit: "HOUR", requiresHoursPerWeek: true } },
    paymentBasis: { code: "TIMESHEET", label: "Approved timesheets", active: true },
    engagementType: { code: "PROJECT_BASED", label: "Project-based", active: true },
    availability: [{ code: "FULL_TIME", label: "Full-time (40h/wk)", active: true }],
    budgetUnit: { code: "HOUR", label: "per hour" },
    expectedHoursPerWeek: 30,
    projectOverview: "Build custom generative AI models for code analysis.",
    projectScope: "Deep learning models, latency optimization, and CI integration.",
    deliverables: ["Pipeline code", "Validation report"],
    acceptanceCriteria: ["95% precision", "< 50ms latency"],
    milestones: [],
    expectedStartDate: "2026-12-01",
    expectedEndDate: "2027-02-28",
    engagementOngoing: false,
    timezoneOverlap: "4h overlap with UTC",
    availabilityNotes: "Weekly sync call on Mondays, reachable via Slack",
  },
  ...overrides,
});

let postSpy;
let putSpy;

function mockApi(job = null) {
  vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === `/jobs/${JOB_ID}`) return Promise.resolve(job || baseFreelancerJob());
    if (path.startsWith("/jobs?")) return Promise.resolve({ data: { items: [] } });
    if (path.startsWith("/users/recruiter-options")) return Promise.resolve({ options: [{ id: 1, name: "Alice Recruiter", username: "alice" }] });
    if (path.startsWith("/users/hiring-manager-options")) return Promise.resolve({ options: [{ id: 2, name: "Bob Manager", username: "bob" }] });
    if (path === "/jobs/option-categories") return Promise.resolve({ status: "success", data: CATEGORIES });
    if (path.startsWith("/jobs/options")) return Promise.resolve({ status: "success", data: OPTIONS });
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  postSpy = vi.spyOn(api, "post").mockResolvedValue({ id: JOB_ID });
  putSpy = vi.spyOn(api, "put").mockResolvedValue({ id: JOB_ID });
}

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <ToastProvider>
        <ModalProvider>
          <Routes>
            <Route path="/requirements/new" element={<RequirementForm />} />
            <Route path="/requirements/:id/edit" element={<RequirementForm />} />
            <Route path="/requirements" element={<div>requirements list</div>} />
          </Routes>
        </ModalProvider>
      </ToastProvider>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.restoreAllMocks();
  window.scrollTo = vi.fn();
  try { localStorage.clear(); } catch { /* ignore */ }
  mockApi();
});

describe("Freelancer 6-Step Recruiter Experience", () => {
  it("renders the 6-step progress bar and supports free navigation between wizard steps", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");

    // Switch to Freelancer
    await user.click(await screen.findByRole("button", { name: "Freelancer" }));

    // Verify Freelancer Stepper navigation is rendered with all 6 steps
    expect(screen.getByLabelText("Freelancer Requisition Progress")).toBeInTheDocument();
    const stepperNav = screen.getByLabelText("Freelancer Wizard Steps");
    expect(within(stepperNav).getByText(/Role & client/i)).toBeInTheDocument();
    expect(within(stepperNav).getByText(/Engagement & pricing/i)).toBeInTheDocument();
    expect(within(stepperNav).getByText(/Project scope/i)).toBeInTheDocument();
    expect(within(stepperNav).getByText(/Milestones & payment/i)).toBeInTheDocument();
    expect(within(stepperNav).getByText(/Timeline & availability/i)).toBeInTheDocument();
    expect(within(stepperNav).getByText(/Skills & experience/i)).toBeInTheDocument();

    // Switch to Step-by-Step wizard mode via view toggle
    await user.click(screen.getByRole("button", { name: "Step-by-Step" }));
    expect(screen.getByText(/Step 1 of 6: Role & client/i)).toBeInTheDocument();

    // Free navigation: Recruiter clicks Step 3 directly without getting blocked
    await user.click(within(stepperNav).getByRole("button", { name: /Project scope/i }));
    expect(screen.getByText(/Step 3 of 6: Project scope/i)).toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Project scope" })).toBeInTheDocument();

    // Free navigation: Recruiter clicks Step 5 directly
    await user.click(within(stepperNav).getByRole("button", { name: /Timeline & availability/i }));
    expect(screen.getByText(/Step 5 of 6: Timeline & availability/i)).toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Timeline and availability" })).toBeInTheDocument();

    // Recruiter uses footer 'Back' navigation
    await user.click(screen.getByRole("button", { name: "← Back" }));
    expect(screen.getByText(/Step 4 of 6: Milestones & payment/i)).toBeInTheDocument();

    // Recruiter switches back to All Sections view
    await user.click(screen.getByRole("button", { name: "All Sections" }));
    expect(screen.getByText(/Showing all 6 sections/i)).toBeInTheDocument();
  });

  it("establishes distinct business purpose between Job Description and Project Overview and seeds draft from Overview", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");

    await user.click(await screen.findByRole("button", { name: "Freelancer" }));

    // Step 3 (Project scope) provides explicit distinct purpose guidance
    const scopeSection = screen.getByRole("region", { name: "Project scope" });
    expect(scopeSection).toHaveTextContent(/Distinct Business Purpose:/i);
    expect(scopeSection).toHaveTextContent(/defines the client's business objectives and deliverables/i);

    // Enter project overview and deliverables
    const overviewInput = screen.getByLabelText("Project overview *");
    await user.type(overviewInput, "Data pipeline modernization for healthcare records");

    const deliverableInput = screen.getByLabelText("Deliverables * 1");
    await user.type(deliverableInput, "Automated ETL pipeline");

    // Enter role details in Step 1
    const roleInput = screen.getByLabelText("Role title *");
    await user.type(roleInput, "Senior Data Engineer");

    // Add a skill in Step 6
    const skillInput = document.querySelector('[data-fk="skills"]');
    await user.type(skillInput, "Python{enter}");

    // In Step 6: Recruiter clicks '✨ Seed from Project Overview' button to avoid duplicate typing
    const seedButton = screen.getByRole("button", { name: /Seed from Project Overview/i });
    expect(seedButton).toBeInTheDocument();
    await user.click(seedButton);

    const jdTextarea = document.querySelector('[data-fk="detailed_jd"]');
    expect(jdTextarea.value).toContain("Role: Senior Data Engineer");
    expect(jdTextarea.value).toContain("Project Context: Data pipeline modernization for healthcare records");
    expect(jdTextarea.value).toContain("Deliver Automated ETL pipeline");
    expect(jdTextarea.value).toContain("Required Background:");
    expect(jdTextarea.value).toContain("Python");
  });

  it("calculates weekly duration live from dates and captures timezone overlap and availability notes with correct domain semantics", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");

    await user.click(await screen.findByRole("button", { name: "Freelancer" }));

    // Set timeline dates: 2026-12-01 to 2027-01-26 (8 weeks)
    const startDate = document.querySelector('[data-fk="eng_start"]');
    await user.type(startDate, "2026-12-01");

    const endDate = document.querySelector('[data-fk="eng_end"]');
    await user.type(endDate, "2027-01-26");

    // Verify computed duration helper displays weeks and days
    expect(screen.getByText(/Estimated Duration: ~56 days \(8 weeks · approx\. 1\.8 months\)/i)).toBeInTheDocument();

    // Ongoing checkbox clears end date and indicates ongoing engagement
    await user.click(screen.getByLabelText(/Ongoing \(no fixed end date\)/i));
    expect(screen.getByText(/Ongoing engagement \(flexible end date\)/i)).toBeInTheDocument();

    // Timezone overlap captures core collaboration window without encoding daily working days
    const tzInput = screen.getByLabelText("Timezone overlap");
    expect(tzInput).toHaveAttribute("placeholder", "e.g. 4h overlap with IST");
    await user.type(tzInput, "4h overlap with UTC");
    expect(tzInput).toHaveValue("4h overlap with UTC");

    // Availability notes captures reachability and cadence without encoding monthly reserved capacity
    const availNotes = screen.getByLabelText("Availability notes");
    expect(availNotes).toHaveAttribute("placeholder", "e.g. Weekly sync call on Mondays, reachable via Slack");
    await user.type(availNotes, "Available for weekly sync calls on Mondays");
    expect(availNotes).toHaveValue("Available for weekly sync calls on Mondays");
  });

  it("handles payment basis compatibility and conditional hours per week", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");

    await user.click(await screen.findByRole("button", { name: "Freelancer" }));

    // Select Hourly pricing model
    await user.click(screen.getByRole("button", { name: "Hourly" }));

    // Payment basis dropdown should only include compatible options (Approved timesheets, Monthly invoice)
    const basisSelect = screen.getByLabelText(/Payment basis/i);
    expect(within(basisSelect).getByRole("option", { name: "Approved timesheets" })).toBeInTheDocument();
    expect(within(basisSelect).getByRole("option", { name: "Monthly invoice" })).toBeInTheDocument();
    expect(within(basisSelect).queryByRole("option", { name: "On milestone completion" })).not.toBeInTheDocument();

    // Expected hours per week is required for Hourly
    expect(screen.getByLabelText("Expected hours per week *")).toBeInTheDocument();

    // Switch to Fixed price
    await user.click(screen.getByRole("button", { name: "Fixed price" }));

    // Hours per week is hidden for Fixed price
    expect(screen.queryByLabelText("Expected hours per week *")).not.toBeInTheDocument();

    // On milestone completion is now compatible
    expect(within(basisSelect).getByRole("option", { name: "On milestone completion" })).toBeInTheDocument();
  });

  it("allows draft saving and direct checklist navigation via Fix links", async () => {
    const user = userEvent.setup();
    renderAt("/requirements/new");

    await user.click(await screen.findByRole("button", { name: "Freelancer" }));

    // Switch to wizard mode
    await user.click(screen.getByRole("button", { name: "Step-by-Step" }));
    expect(screen.getByText(/Step 1 of 6: Role & client/i)).toBeInTheDocument();

    // Save draft
    const saveDraftBtn = screen.getByRole("button", { name: "💾 Save Draft" });
    await user.click(saveDraftBtn);
    expect(localStorage.getItem("han_ats_requirement_draft")).toBeTruthy();

    // Checklist 'Fix' links: click Fix on 'Project scope'
    const scopeItem = within(document.querySelector(".req-check")).getByText("Project scope").closest("li");
    const fixScopeBtn = within(scopeItem).getByRole("button", { name: "Fix" });
    await user.click(fixScopeBtn);

    // Wizard jumps directly to Step 3 and focuses project overview
    await waitFor(() => {
      expect(screen.getByText(/Step 3 of 6: Project scope/i)).toBeInTheDocument();
    });
  });

  it("completes full edit-mode round trip for an existing freelancer job", async () => {
    const user = userEvent.setup();
    renderAt(`/requirements/${JOB_ID}/edit`);

    // Verify existing job data loads into the form
    await screen.findByDisplayValue("AI Specialist");
    expect(screen.getByDisplayValue("TechCorp")).toBeInTheDocument();
    expect(screen.getByDisplayValue("Build custom generative AI models for code analysis.")).toBeInTheDocument();

    // Verify live preview shows freelancer commercial details
    const preview = screen.getByLabelText("Freelance preview");
    expect(preview).toHaveTextContent("Hourly");
    expect(preview).toHaveTextContent("Approved timesheets");
    expect(preview).toHaveTextContent("$2,000 – $3,500");
    expect(preview).toHaveTextContent("per hour");

    // Click 'Save changes'
    await user.click(screen.getAllByRole("button", { name: "Save changes" })[0]);
    await waitFor(() => expect(putSpy).toHaveBeenCalledTimes(1));

    const payload = putSpy.mock.calls[0][1];
    expect(payload.employmentType).toBe("FREELANCER");
    expect(payload.minSalary).toBe(2000);
    expect(payload.maxSalary).toBe(3500);
    expect(payload.currency).toBe("USD");
    expect(payload.noticePeriod).toBeNull();
    expect(payload.shiftTimings).toBeNull();
    expect(payload.contractDurationMonths).toBeNull();
    expect(payload.engagement).toMatchObject({
      pricingModel: "HOURLY",
      paymentBasis: "TIMESHEET",
      expectedHoursPerWeek: 30,
      projectOverview: "Build custom generative AI models for code analysis.",
      timezoneOverlap: "4h overlap with UTC",
      availabilityNotes: "Weekly sync call on Mondays, reachable via Slack",
    });
  });
});
