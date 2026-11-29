import { describe, it, expect } from "vitest";

// Guard for the V19 rule "no hard-coded business-option arrays in the frontend":
// the default requirement-option codes seeded by Job Service must never appear
// in application source. (Rate-card billing types such as HOURLY / FIXED belong
// to Offer Service's workflow and are deliberately not listed here.)
const SEEDED_OPTION_CODES = [
  "FIXED_PRICE", "RETAINER", "TIMESHEET", "ON_MILESTONE", "MONTHLY_INVOICE", "ON_COMPLETION",
  "PROJECT_BASED", "ONGOING_SUPPORT", "STAFF_AUGMENTATION",
  "FULL_TIME_AVAILABILITY", "PART_TIME_AVAILABILITY", "WEEKENDS", "ON_CALL",
  // V20: notice periods and shift timings.
  "DAYS_15", "DAYS_30", "DAYS_45", "DAYS_60", "DAYS_90",
  "GENERAL_0930", "GENERAL_1000", "UK_SHIFT", "US_SHIFT", "ROTATIONAL",
];

// V20 seeded labels that used to live in frontend arrays (RequirementForm's
// NOTICE_OPTIONS / SHIFT_OPTIONS).
const SEEDED_OPTION_LABELS = ["15 Days", "45 Days", "60 Days", "90 Days", "UK Shift", "US Shift", "Rotational"];

// A literal list of two or more currency codes, employment-type labels or
// work-mode labels is a duplicated configuration list (D1 / D5).
const LIST_PATTERNS = [
  /["'`](?:INR|USD|GBP|EUR)["'`]\s*,\s*["'`](?:INR|USD|GBP|EUR)["'`]/,
  /["'`](?:Full-time|Part-time|Contract|Consultant|Internship|Temporary|Freelancer)["'`]\s*,\s*["'`](?:Full-time|Part-time|Contract|Consultant|Internship|Temporary|Freelancer)["'`]/,
  /["'`](?:WFO|Remote|Hybrid)["'`]\s*,\s*["'`](?:WFO|Remote|Hybrid)["'`]/,
];

// Exempt, each for a stated reason (see the V20 report). Neither file is
// imported anywhere, so neither is reachable in the app; both are left
// untouched by V20 rather than changed or deleted:
// - MakeOfferModal: legacy offer modal with its own currency list.
// - OnboardModal: legacy onboarding modal whose fallback list is HRMS's
//   employment vocabulary ("Full Time", "Intern", …), not Job Service data.
// A test below fails if either becomes reachable again.
const EXEMPT = ["../modals/MakeOfferModal.jsx", "../modals/OnboardModal.jsx"];

const sources = import.meta.glob(["../**/*.{js,jsx}", "!../**/*.test.{js,jsx}", "!../**/__tests__/**"], {
  query: "?raw", import: "default", eager: true,
});

describe("requirement options are data, not code", () => {
  it("scans the application source", () => {
    expect(Object.keys(sources).length).toBeGreaterThan(50);
  });

  it("no source file hard-codes a seeded option code", () => {
    const offenders = [];
    for (const [file, text] of Object.entries(sources)) {
      for (const code of SEEDED_OPTION_CODES) {
        if (new RegExp(`["'\`]${code}["'\`]`).test(text)) offenders.push(`${file}: ${code}`);
      }
    }
    expect(offenders).toEqual([]);
  });

  it("no source file hard-codes a seeded notice-period or shift label", () => {
    const offenders = [];
    for (const [file, text] of Object.entries(sources)) {
      for (const label of SEEDED_OPTION_LABELS) {
        if (text.includes(`"${label}"`) || text.includes(`'${label}'`)) offenders.push(`${file}: ${label}`);
      }
    }
    expect(offenders).toEqual([]);
  });

  it("no source file keeps its own list of currencies, employment types or work modes", () => {
    const offenders = Object.entries(sources)
      .filter(([file]) => !EXEMPT.includes(file))
      .filter(([, text]) => LIST_PATTERNS.some((re) => re.test(text)))
      .map(([file]) => file);
    expect(offenders).toEqual([]);
  });

  it("the exempt files stay unreachable: nothing imports them", () => {
    const importers = Object.entries(sources)
      .filter(([file]) => !EXEMPT.includes(file))
      .filter(([, text]) => /MakeOfferModal|OnboardModal/.test(text))
      .map(([file]) => file);
    expect(importers).toEqual([]);
  });
});
