import { describe, it, expect } from "vitest";
import {
  BLANK_ENGAGEMENT, budgetUnitLabel, fromEngagement, toEngagementPayload, validateEngagement,
} from "./freelancerEngagement.js";

// A tenant configuration as GET /jobs/options + /jobs/option-categories return it.
// The codes are test DATA: the rules below come from attributes, not from code names.
const CATEGORIES = [
  { code: "PRICING_MODEL", requiredForFreelancer: true, attributeSchema: {
    budgetUnit: { values: [{ code: "HOUR", label: "per hour" }, { code: "PROJECT", label: "for the whole project" }] },
  } },
  { code: "PAYMENT_BASIS", requiredForFreelancer: true, attributeSchema: {} },
  { code: "ENGAGEMENT_TYPE", requiredForFreelancer: false, attributeSchema: {} },
  { code: "AVAILABILITY", requiredForFreelancer: false, attributeSchema: {} },
];
const ALL = {
  PRICING_MODEL: [
    { code: "TM", label: "Time & material", active: true, attributes: { budgetUnit: "HOUR", requiresHoursPerWeek: true } },
    { code: "STAGED", label: "Staged", active: true, attributes: { budgetUnit: "PROJECT", requiresMilestones: true } },
  ],
  PAYMENT_BASIS: [
    { code: "SHEETS", label: "Timesheets", active: true, attributes: { allowedPricingModels: ["TM"] } },
    { code: "ANY", label: "Any time", active: true, attributes: {} },
  ],
};
const opts = {
  byCode: (cat, code) => (ALL[cat] || []).find((o) => o.code === code) || null,
  category: (code) => CATEGORIES.find((c) => c.code === code) || null,
};

const complete = (over = {}) => ({
  ...BLANK_ENGAGEMENT, pricingModel: "TM", paymentBasis: "SHEETS", hours: "20", overview: "Label images",
  deliverables: ["Dataset"], acceptance: [""], start: "2026-12-01", ongoing: true, ...over,
});

describe("validateEngagement — rules come from the configured option attributes", () => {
  it("accepts a complete engagement", () => {
    expect(validateEngagement(complete(), opts)).toEqual({});
  });

  it("requires the categories flagged requiredForFreelancer, and only those", () => {
    const e = validateEngagement({ ...BLANK_ENGAGEMENT }, opts);
    expect(e.eng_pricing).toBeTruthy();
    expect(e.eng_basis).toBeTruthy();
    expect(e.eng_type).toBeUndefined();
    expect(e.eng_availability).toBeUndefined();
  });

  it("follows requiresHoursPerWeek of whichever model is configured with it", () => {
    expect(validateEngagement(complete({ hours: "" }), opts).eng_hours).toMatch(/Time & material/);
    expect(validateEngagement(complete({ hours: "90" }), opts).eng_hours).toBe("1–80 hours");
  });

  it("follows allowedPricingModels of the payment basis", () => {
    const e = validateEngagement(complete({ pricingModel: "STAGED", paymentBasis: "SHEETS", hours: "",
      milestones: [{ description: "All", targetDate: "", kind: "percentage", value: "100", paymentConditions: "" }] }), opts);
    expect(e.eng_basis).toBe("Not available with Staged");
  });

  it("follows requiresMilestones, and checks percentages add up to 100", () => {
    const base = complete({ pricingModel: "STAGED", paymentBasis: "ANY", hours: "" });
    expect(validateEngagement(base, opts).eng_milestones).toMatch(/Staged/);
    const half = { description: "Half", targetDate: "", kind: "percentage", value: "50", paymentConditions: "" };
    expect(validateEngagement({ ...base, milestones: [half] }, opts).eng_milestones).toMatch(/add up to 100/);
    expect(validateEngagement({ ...base, milestones: [half, { ...half, kind: "amount" }] }, opts).eng_milestones)
      .toMatch(/not|every/);
    expect(validateEngagement({ ...base, milestones: [half, { ...half, description: "Rest" }] }, opts)).toEqual({});
  });

  it("checks milestone amounts against a project budget", () => {
    const base = complete({ pricingModel: "STAGED", paymentBasis: "ANY", hours: "",
      milestones: [{ description: "All", targetDate: "", kind: "amount", value: "1000", paymentConditions: "" }] });
    expect(validateEngagement(base, opts, 900).eng_milestones).toMatch(/exceed/);
    expect(validateEngagement(base, opts, 1000)).toEqual({});
  });

  it("needs a start date and exactly one of end date / ongoing", () => {
    expect(validateEngagement(complete({ start: "" }), opts).eng_start).toBe("Required");
    expect(validateEngagement(complete({ ongoing: false }), opts).eng_end).toMatch(/end date/);
    expect(validateEngagement(complete({ end: "2027-01-01" }), opts).eng_end).toMatch(/untick/);
    expect(validateEngagement(complete({ ongoing: false, end: "2026-11-01" }), opts).eng_end).toMatch(/before/);
  });

  it("needs an overview and at least one deliverable", () => {
    const e = validateEngagement(complete({ overview: " ", deliverables: [" "] }), opts);
    expect(e.eng_overview).toBeTruthy();
    expect(e.eng_deliverables).toBeTruthy();
  });
});

describe("payload and round trip", () => {
  it("sends codes, trims lists and turns milestones into amount/percentage", () => {
    const payload = toEngagementPayload(complete({
      deliverables: [" Dataset ", ""], acceptance: ["", "98%"],
      milestones: [{ description: " All ", targetDate: "2027-01-01", kind: "percentage", value: "100", paymentConditions: "" }],
    }));
    expect(payload).toMatchObject({
      pricingModel: "TM", paymentBasis: "SHEETS", expectedHoursPerWeek: 20, deliverables: ["Dataset"],
      acceptanceCriteria: ["98%"], expectedEndDate: null, engagementOngoing: true,
      milestones: [{ description: "All", targetDate: "2027-01-01", amount: null, percentage: 100, paymentConditions: null }],
    });
  });

  it("reads a saved engagement back into the form", () => {
    const form = fromEngagement({
      pricingModel: { code: "TM", label: "x", active: false }, paymentBasis: { code: "SHEETS" },
      availability: [{ code: "WEEKENDS" }], expectedHoursPerWeek: 10, projectOverview: "O",
      deliverables: ["D"], acceptanceCriteria: [], milestones: [{ description: "M", amount: 5, percentage: null }],
      expectedStartDate: "2026-12-01", expectedEndDate: null, engagementOngoing: true,
    });
    expect(form).toMatchObject({ pricingModel: "TM", availability: ["WEEKENDS"], hours: "10", acceptance: [""],
      milestones: [{ description: "M", kind: "amount", value: "5" }], ongoing: true });
  });

  it("labels the budget unit from the category schema", () => {
    expect(budgetUnitLabel(opts, "TM")).toBe("per hour");
    expect(budgetUnitLabel(opts, "")).toBeNull();
  });
});
