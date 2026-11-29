// Freelancer engagement details of a requirement (Job Service V19): form state,
// validation and payload. Which details are required is decided by the tenant's
// configured options (lib/jobOptionsApi.js), never by hard-coded option lists:
//   pricing model .attributes.requiresHoursPerWeek / requiresMilestones / budgetUnit
//   payment basis .attributes.allowedPricingModels
//   category      .requiredForFreelancer
// The server enforces the same rules; this only gives immediate feedback.

export const BLANK_ENGAGEMENT = {
  pricingModel: "", paymentBasis: "", engagementType: "", availability: [],
  hours: "", overview: "", scope: "", deliverables: [""], acceptance: [""], milestones: [],
  start: "", end: "", ongoing: false, timezone: "", availabilityNotes: "",
};

export const BLANK_MILESTONE = { description: "", targetDate: "", kind: "percentage", value: "", paymentConditions: "" };

const str = (v) => (v === null || v === undefined ? "" : String(v));

/** Form state from a saved job's `engagement` (null → blank). */
export function fromEngagement(e) {
  if (!e) return { ...BLANK_ENGAGEMENT, deliverables: [""], acceptance: [""], milestones: [] };
  return {
    pricingModel: e.pricingModel?.code || "",
    paymentBasis: e.paymentBasis?.code || "",
    engagementType: e.engagementType?.code || "",
    availability: (e.availability || []).map((o) => o.code),
    hours: str(e.expectedHoursPerWeek),
    overview: e.projectOverview || "",
    scope: e.projectScope || "",
    deliverables: e.deliverables?.length ? [...e.deliverables] : [""],
    acceptance: e.acceptanceCriteria?.length ? [...e.acceptanceCriteria] : [""],
    milestones: (e.milestones || []).map((m) => ({
      description: m.description || "",
      targetDate: m.targetDate || "",
      kind: m.amount != null ? "amount" : "percentage",
      value: str(m.amount != null ? m.amount : m.percentage),
      paymentConditions: m.paymentConditions || "",
    })),
    start: e.expectedStartDate || "",
    end: e.expectedEndDate || "",
    ongoing: !!e.engagementOngoing,
    timezone: e.timezoneOverlap || "",
    availabilityNotes: e.availabilityNotes || "",
  };
}

/**
 * Whether the selected pricing model uses milestones at all (V20, decision D4):
 * configured per model as requiresMilestones or allowsMilestones. When it does
 * not, the section is hidden and nothing is validated or sent.
 */
export function milestonesApply(opts, pricingCode) {
  const a = opts?.byCode?.("PRICING_MODEL", pricingCode)?.attributes || {};
  return !!(a.requiresMilestones || a.allowsMilestones);
}

const filled = (list) => (list || []).map((s) => String(s).trim()).filter(Boolean);
const numberOrNull = (v) => (String(v ?? "").trim() === "" || Number.isNaN(Number(v)) ? null : Number(v));

/**
 * Errors keyed by form field ("eng_*"). `opts` is the useJobOptions() result.
 * `maxBudget` lets milestone amounts be checked against a project budget.
 */
export function validateEngagement(eng, opts, maxBudget) {
  const e = {};
  const pricing = opts?.byCode?.("PRICING_MODEL", eng.pricingModel) || null;
  const basis = opts?.byCode?.("PAYMENT_BASIS", eng.paymentBasis) || null;
  const required = (code) => !!opts?.category?.(code)?.requiredForFreelancer;

  if (!eng.pricingModel) e.eng_pricing = "Choose a pricing model";
  if (!eng.paymentBasis && required("PAYMENT_BASIS")) e.eng_basis = "Choose a payment basis";
  if (!eng.engagementType && required("ENGAGEMENT_TYPE")) e.eng_type = "Choose an engagement type";
  if (!eng.availability.length && required("AVAILABILITY")) e.eng_availability = "Choose availability";

  const allowed = basis?.attributes?.allowedPricingModels;
  if (pricing && Array.isArray(allowed) && allowed.length && !allowed.includes(pricing.code)) {
    e.eng_basis = `Not available with ${pricing.label}`;
  }

  // Hours are asked (and sent) only when the selected model is configured to need them.
  const hours = numberOrNull(eng.hours);
  if (pricing?.attributes?.requiresHoursPerWeek) {
    if (String(eng.hours).trim() === "") e.eng_hours = `Required for ${pricing.label}`;
    else if (hours === null || !Number.isInteger(hours) || hours < 1 || hours > 80) e.eng_hours = "1–80 hours";
  }

  if (!eng.overview.trim()) e.eng_overview = "Describe the project";
  if (!filled(eng.deliverables).length) e.eng_deliverables = "Add at least one deliverable";

  if (!eng.start) e.eng_start = "Required";
  if (eng.ongoing && eng.end) e.eng_end = "Clear the end date, or untick ongoing";
  else if (!eng.ongoing && !eng.end) e.eng_end = "Set an end date, or mark the engagement ongoing";
  else if (eng.end && eng.start && eng.end < eng.start) e.eng_end = "Cannot be before the start date";

  const milestones = milestonesApply(opts, eng.pricingModel) ? eng.milestones || [] : [];
  if (pricing?.attributes?.requiresMilestones && !milestones.length) {
    e.eng_milestones = `Add at least one milestone for ${pricing.label}`;
  } else if (milestones.length) {
    const kinds = new Set(milestones.map((m) => m.kind));
    let total = 0;
    for (const m of milestones) {
      const v = numberOrNull(m.value);
      if (!m.description.trim()) { e.eng_milestones = "Every milestone needs a description"; break; }
      if (v === null || v <= 0) { e.eng_milestones = "Every milestone needs a positive amount or percentage"; break; }
      if (m.targetDate && eng.start && m.targetDate < eng.start) {
        e.eng_milestones = "A milestone is due before the start date"; break;
      }
      total += v;
    }
    if (!e.eng_milestones && kinds.size > 1) e.eng_milestones = "Use amounts for every milestone or percentages for every milestone";
    else if (!e.eng_milestones && kinds.has("percentage") && Math.abs(total - 100) > 0.001) {
      e.eng_milestones = `Percentages must add up to 100 (now ${Number(total.toFixed(2))})`;
    } else if (!e.eng_milestones && kinds.has("amount") && pricing?.attributes?.budgetUnit === "PROJECT"
      && maxBudget != null && total > maxBudget) {
      e.eng_milestones = "Milestone amounts exceed the maximum budget";
    }
  }
  return e;
}

/**
 * The `engagement` object Job Service expects (codes, not labels). Inputs the
 * selected pricing model does not ask for (hours per week) are not sent.
 */
export function toEngagementPayload(eng, opts) {
  const pricing = opts?.byCode?.("PRICING_MODEL", eng.pricingModel);
  const hoursAsked = !opts || !!pricing?.attributes?.requiresHoursPerWeek;
  const milestonesAsked = !opts || milestonesApply(opts, eng.pricingModel);
  return {
    pricingModel: eng.pricingModel || null,
    paymentBasis: eng.paymentBasis || null,
    engagementType: eng.engagementType || null,
    availability: eng.availability,
    expectedHoursPerWeek: hoursAsked ? numberOrNull(eng.hours) : null,
    projectOverview: eng.overview.trim(),
    projectScope: eng.scope.trim() || null,
    deliverables: filled(eng.deliverables),
    acceptanceCriteria: filled(eng.acceptance),
    milestones: (milestonesAsked ? eng.milestones || [] : []).map((m) => ({
      description: m.description.trim(),
      targetDate: m.targetDate || null,
      amount: m.kind === "amount" ? numberOrNull(m.value) : null,
      percentage: m.kind === "percentage" ? numberOrNull(m.value) : null,
      paymentConditions: m.paymentConditions.trim() || null,
    })),
    expectedStartDate: eng.start || null,
    expectedEndDate: eng.ongoing ? null : eng.end || null,
    engagementOngoing: !!eng.ongoing,
    timezoneOverlap: eng.timezone.trim() || null,
    availabilityNotes: eng.availabilityNotes.trim() || null,
  };
}

/** The budget unit code of a pricing model (e.g. HOUR), or null. */
export function budgetUnitOf(opts, pricingCode) {
  return opts?.byCode?.("PRICING_MODEL", pricingCode)?.attributes?.budgetUnit || null;
}

/** "per hour" etc. for the selected pricing model, from the category's schema. */
export function budgetUnitLabel(opts, pricingCode) {
  const pricing = opts?.byCode?.("PRICING_MODEL", pricingCode);
  const unit = pricing?.attributes?.budgetUnit;
  if (!unit) return null;
  const values = opts?.category?.("PRICING_MODEL")?.attributeSchema?.budgetUnit?.values || [];
  return values.find((v) => v.code === unit)?.label || unit;
}
