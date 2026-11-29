// The one employment-type vocabulary for the whole UI (P0, decisions D1/D2).
//
// Values are Job Service / Offer Service `EmploymentType` enum names; labels
// are what people see. Every screen maps through here, so a requisition saved
// as one type can never come back as another. That used to happen: the
// requisition form saved "Freelancer" as TEMPORARY, and opening a CONSULTANT
// or PART_TIME job to edit silently re-saved it as FULL_TIME.
//
// V20 (decision D5): the list, labels and rules (fixed term, pay period,
// commercial track) are no longer kept here. They come from Job Service's
// read-only GET /jobs/reference via lib/referenceData.js; this module only maps
// through them. The few codes named below (FREELANCER, TEMPORARY) are workflow
// branches, not a list of options.
import { employmentTypeList, findEmploymentType, findEmploymentTypeByLabel } from "./referenceData.js";

/** value → label, read from the reference data (unknown → undefined). */
export const EMPLOYMENT_TYPE_LABEL = new Proxy({}, {
  get: (_, code) => (typeof code === "string" ? findEmploymentType(code)?.label : undefined),
  has: (_, code) => !!findEmploymentType(String(code)),
});

/** [{ value, label }] in the backend's order. */
export const employmentTypes = () => employmentTypeList().map((t) => ({ value: t.code, label: t.label }));
export const employmentTypeValues = () => employmentTypeList().map((t) => t.code);
export const employmentTypeLabels = () => employmentTypeList().map((t) => t.label);

/** The type a new requisition starts as: the first one the backend lists. */
export const defaultEmploymentType = () => employmentTypeList()[0]?.code || "";

/**
 * The enum value for a label or a value. Anything unrecognised is returned
 * unchanged, so a type this list does not know yet round-trips instead of
 * being rewritten.
 */
export function toEmploymentType(labelOrValue) {
  if (labelOrValue === null || labelOrValue === undefined || labelOrValue === "") return "";
  if (findEmploymentType(labelOrValue)) return labelOrValue;
  return findEmploymentTypeByLabel(labelOrValue)?.code || labelOrValue;
}

/**
 * The label for a value or a label (older payloads carried labels). Anything
 * unrecognised is returned unchanged; empty stays empty.
 */
export function employmentTypeLabel(valueOrLabel) {
  if (valueOrLabel === null || valueOrLabel === undefined || valueOrLabel === "") return "";
  return findEmploymentType(toEmploymentType(valueOrLabel))?.label || valueOrLabel;
}

const rule = (valueOrLabel) => findEmploymentType(toEmploymentType(valueOrLabel));

/** Runs for a fixed term and carries contractDurationMonths (Job Service rule). */
export const isFixedTerm = (valueOrLabel) => !!rule(valueOrLabel)?.fixedTerm;
/** Budget quoted per month (Job Service payPeriod MONTH); otherwise per year or per pricing model. */
export const isMonthlyPay = (valueOrLabel) => rule(valueOrLabel)?.payPeriod === "MONTH";
export const isFreelancer = (valueOrLabel) => toEmploymentType(valueOrLabel) === "FREELANCER";
export const isTemporary = (valueOrLabel) => toEmploymentType(valueOrLabel) === "TEMPORARY";

/**
 * HRMS has no Temporary employment type yet (Offer Service maps TEMPORARY to
 * no HRMS value), so the onboarding hand-off cannot take these hires. The
 * requisition itself can still be saved and recruited for.
 */
export const TEMPORARY_ONBOARDING_WARNING =
  "HRMS onboarding is not yet supported for Temporary hires. You can post and recruit for this "
  + "requirement, but onboarding a selected candidate will need to be arranged with HR separately.";

/** The commercial step after selection, as Job Service reports it: OFFER or RATE_CARD. */
export const commercialTrack = (valueOrLabel) => rule(valueOrLabel)?.commercialTrack || "OFFER";
