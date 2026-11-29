import React from "react";
import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import RequirementOptionsAdmin from "./RequirementOptionsAdmin.jsx";
import { ToastProvider } from "../../state/ToastContext.jsx";

// Real jobOptionsApi / rateCardApi / api.js against a stubbed fetch.
const ok = (data, status = 200) => ({ ok: true, status, json: async () => ({ status: "success", message: null, data }) });
const fail = (status, error, message, details = []) => ({
  ok: false, status, json: async () => ({ status, error, message, path: "/x", details }),
});

const CATEGORIES = [
  { code: "PRICING_MODEL", label: "Pricing models", selection: "SINGLE", requiredForFreelancer: true, sortOrder: 1,
    attributeSchema: {
      budgetUnit: { type: "enum", label: "Budget unit", required: true,
        values: [{ code: "HOUR", label: "per hour" }, { code: "DAY", label: "per day" }] },
      requiresHoursPerWeek: { type: "boolean", label: "Requires expected hours per week", behavioural: true },
      rateCardBillingType: { type: "externalCode", label: "Rate-card billing type to prefill",
        source: "RATE_CARD_FREELANCER_BILLING_TYPES" },
    } },
  { code: "ENGAGEMENT_TYPE", label: "Engagement types", selection: "SINGLE", requiredForFreelancer: false,
    sortOrder: 3, attributeSchema: {} },
];
let options;
let fetchMock;
let updateResponses;

beforeEach(() => {
  options = {
    PRICING_MODEL: [{ category: "PRICING_MODEL", code: "TM", label: "Time & material", active: true, sortOrder: 1,
      version: 4, attributes: { budgetUnit: "HOUR", requiresHoursPerWeek: true, rateCardBillingType: "HOURLY" } }],
    ENGAGEMENT_TYPE: [],
  };
  updateResponses = [];
  fetchMock = vi.fn(async (url, init = {}) => {
    const u = String(url);
    const method = init.method || "GET";
    if (u === "/api/v1/jobs/option-categories") return ok(CATEGORIES);
    if (u === "/api/v1/jobs/options?includeInactive=true") return ok(options);
    if (u === "/api/v1/rate-cards/card-rules") {
      return ok({ byEmploymentType: { FREELANCER: { category: "freelance", billingTypes: ["HOURLY", "DAILY", "FIXED"] } } });
    }
    if (u === "/api/v1/jobs/options/PRICING_MODEL" && method === "POST") return ok({ code: "DAY_RATE" }, 201);
    if (u === "/api/v1/jobs/options/PRICING_MODEL/TM" && method === "PUT") {
      return updateResponses.shift() || ok({ code: "TM" });
    }
    if (u === "/api/v1/jobs/options/PRICING_MODEL/TM/usage") {
      return ok({ category: "PRICING_MODEL", code: "TM", openJobs: 2, totalJobs: 3 });
    }
    if (u === "/api/v1/jobs/options/PRICING_MODEL/TM/deactivate" && method === "POST") return ok({ code: "TM", active: false });
    return fail(404, "NOT_FOUND", "nope");
  });
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

const renderAdmin = () => render(<ToastProvider><RequirementOptionsAdmin /></ToastProvider>);
const calls = (path, method) => fetchMock.mock.calls.filter(([u, init = {}]) => String(u) === path && (init.method || "GET") === method);

describe("RequirementOptionsAdmin", () => {
  it("lists categories and options from the API, describing attributes via the schema", async () => {
    renderAdmin();
    expect(await screen.findByRole("tab", { name: "Pricing models" })).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "Engagement types" })).toBeInTheDocument();
    const row = screen.getByTestId("job-option-row");
    expect(within(row).getByText("Time & material")).toBeInTheDocument();
    expect(within(row).getByText("TM")).toBeInTheDocument();
    expect(within(row).getByText(/Budget unit: per hour/)).toBeInTheDocument();
  });

  it("adds an option with editors generated from the schema; billing types come from card-rules", async () => {
    const user = userEvent.setup();
    renderAdmin();
    await user.click(await screen.findByRole("button", { name: /add option/i }));
    await user.type(screen.getByLabelText("Code *"), "day_rate");
    expect(screen.getByLabelText("Code *")).toHaveValue("DAY_RATE");
    await user.type(screen.getByLabelText("Label *"), "Day rate");
    await user.selectOptions(screen.getByLabelText("Budget unit *"), "DAY");
    await user.click(screen.getByLabelText("Requires expected hours per week"));
    await waitFor(() => expect(screen.getByRole("option", { name: "DAILY" })).toBeInTheDocument());
    await user.selectOptions(screen.getByLabelText("Rate-card billing type to prefill"), "DAILY");
    await user.click(screen.getAllByRole("button", { name: "Add option" }).at(-1));

    await waitFor(() => expect(calls("/api/v1/jobs/options/PRICING_MODEL", "POST")).toHaveLength(1));
    expect(JSON.parse(calls("/api/v1/jobs/options/PRICING_MODEL", "POST")[0][1].body)).toEqual({
      code: "DAY_RATE", label: "Day rate", description: null, sortOrder: null,
      attributes: { budgetUnit: "DAY", requiresHoursPerWeek: true, rateCardBillingType: "DAILY" },
    });
  });

  it("locks the code on edit, and asks before a behavioural change that affects jobs", async () => {
    updateResponses = [
      fail(409, "JOB_OPTION_IMPACT_ACKNOWLEDGEMENT_REQUIRED", "Affects 3 job(s)", ["totalJobs=3", "openJobs=2"]),
      ok({ code: "TM" }),
    ];
    const confirm = vi.spyOn(window, "confirm").mockReturnValue(true);
    const user = userEvent.setup();
    renderAdmin();
    await user.click(await screen.findByRole("button", { name: "Edit" }));
    expect(screen.getByLabelText("Code *")).toBeDisabled();
    await user.click(screen.getByLabelText("Requires expected hours per week"));
    await user.click(screen.getByRole("button", { name: "Save changes" }));

    await waitFor(() => expect(calls("/api/v1/jobs/options/PRICING_MODEL/TM", "PUT")).toHaveLength(2));
    expect(confirm.mock.calls[0][0]).toMatch(/Affects 3 job\(s\)/);
    const [first, second] = calls("/api/v1/jobs/options/PRICING_MODEL/TM", "PUT").map(([, init]) => JSON.parse(init.body));
    expect(first).toMatchObject({ version: 4, attributes: { budgetUnit: "HOUR", rateCardBillingType: "HOURLY" } });
    expect(first.attributes.requiresHoursPerWeek).toBe(false);
    expect(first.acknowledgeImpact).toBeUndefined();
    expect(second.acknowledgeImpact).toBe(true);
  });

  it("shows an unsafe-change refusal with its impact and does not retry", async () => {
    updateResponses = [fail(409, "JOB_OPTION_UNSAFE_CHANGE", "Cannot change budgetUnit", ["totalJobs=3"])];
    const user = userEvent.setup();
    renderAdmin();
    await user.click(await screen.findByRole("button", { name: "Edit" }));
    await user.selectOptions(screen.getByLabelText("Budget unit *"), "DAY");
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByText(/Cannot change budgetUnit \(totalJobs=3\)/)).toBeInTheDocument();
    expect(calls("/api/v1/jobs/options/PRICING_MODEL/TM", "PUT")).toHaveLength(1);
  });

  it("shows how many jobs use an option before deactivating it, and offers no delete", async () => {
    const confirm = vi.spyOn(window, "confirm").mockReturnValue(true);
    const user = userEvent.setup();
    renderAdmin();
    expect(screen.queryByRole("button", { name: /delete/i })).not.toBeInTheDocument();
    await user.click(await screen.findByRole("button", { name: "Deactivate" }));
    await waitFor(() => expect(calls("/api/v1/jobs/options/PRICING_MODEL/TM/deactivate", "POST")).toHaveLength(1));
    expect(confirm.mock.calls[0][0]).toMatch(/3 job\(s\) use "Time & material" \(2 open\)/);
  });
});
