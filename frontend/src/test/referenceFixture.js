// TEST-ONLY copy of Job Service's GET /api/v1/jobs/reference body (V20), installed
// for every test by test/setup.js. The application never imports this file; it
// loads the real data from the API (lib/referenceData.js).
export const REFERENCE_FIXTURE = {
  employmentTypes: [
    { code: "FULL_TIME", label: "Full-time", fixedTerm: false, payPeriod: "YEAR", commercialTrack: "OFFER" },
    { code: "PART_TIME", label: "Part-time", fixedTerm: false, payPeriod: "YEAR", commercialTrack: "OFFER" },
    { code: "CONTRACT", label: "Contract", fixedTerm: true, payPeriod: "MONTH", commercialTrack: "OFFER" },
    { code: "CONSULTANT", label: "Consultant", fixedTerm: false, payPeriod: "YEAR", commercialTrack: "OFFER" },
    { code: "INTERNSHIP", label: "Internship", fixedTerm: true, payPeriod: "MONTH", commercialTrack: "OFFER" },
    { code: "TEMPORARY", label: "Temporary", fixedTerm: false, payPeriod: "YEAR", commercialTrack: "OFFER" },
    { code: "FREELANCER", label: "Freelancer", fixedTerm: false, payPeriod: "PRICING_MODEL", commercialTrack: "RATE_CARD" },
  ],
  workModes: [
    { code: "ONSITE", label: "WFO", locationRequired: true },
    { code: "REMOTE", label: "Remote", locationRequired: false },
    { code: "HYBRID", label: "Hybrid", locationRequired: true },
  ],
};
