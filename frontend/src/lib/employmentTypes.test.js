import { describe, expect, it } from "vitest";
import {
  EMPLOYMENT_TYPE_LABEL, TEMPORARY_ONBOARDING_WARNING, commercialTrack, defaultEmploymentType, employmentTypeLabel,
  employmentTypeLabels, employmentTypeValues, employmentTypes, isFixedTerm, isFreelancer, isMonthlyPay, isTemporary,
  toEmploymentType,
} from "./employmentTypes.js";
import { payPeriod } from "./constants.js";
import { EMPLOYMENT_TYPE_LABEL as OFFER_LABELS, describeOfferError, offerEmploymentTypes } from "./offerApi.js";
import { setReferenceForTests } from "./referenceData.js";
import { REFERENCE_FIXTURE } from "../test/referenceFixture.js";

// Job Service's EmploymentType after V17, in declaration order.
const JAVA_TYPES = ["FULL_TIME", "PART_TIME", "CONTRACT", "CONSULTANT", "INTERNSHIP", "TEMPORARY", "FREELANCER"];

describe("employment types — one vocabulary", () => {
  it("lists exactly the seven Job Service types, as served by GET /jobs/reference", () => {
    expect(employmentTypeValues()).toEqual(JAVA_TYPES);
    expect(new Set(employmentTypes().map((t) => t.label)).size).toBe(JAVA_TYPES.length);
    expect(defaultEmploymentType()).toBe("FULL_TIME");
  });

  it("keeps no list of its own: labels and rules follow the reference data", () => {
    setReferenceForTests({
      employmentTypes: [{ code: "FULL_TIME", label: "Permanent", fixedTerm: false, payPeriod: "MONTH", commercialTrack: "OFFER" }],
      workModes: [],
    });
    expect(employmentTypeLabels()).toEqual(["Permanent"]);
    expect(employmentTypeLabel("FULL_TIME")).toBe("Permanent");
    expect(isMonthlyPay("FULL_TIME")).toBe(true);
    expect(employmentTypeLabel("CONTRACT")).toBe("CONTRACT"); // unknown → the code, not a built-in label
    setReferenceForTests(REFERENCE_FIXTURE);
  });

  it("round-trips every type: value → label → value", () => {
    for (const value of JAVA_TYPES) {
      expect(toEmploymentType(employmentTypeLabel(value))).toBe(value);
    }
  });

  it("keeps Freelancer and Temporary apart in both directions", () => {
    expect(toEmploymentType("Freelancer")).toBe("FREELANCER");
    expect(toEmploymentType("Temporary")).toBe("TEMPORARY");
    expect(employmentTypeLabel("FREELANCER")).toBe("Freelancer");
    expect(employmentTypeLabel("TEMPORARY")).toBe("Temporary");
  });

  it("accepts a label or a value, and passes unknown values through unchanged", () => {
    expect(toEmploymentType("CONSULTANT")).toBe("CONSULTANT");
    expect(employmentTypeLabel("Part-time")).toBe("Part-time");
    expect(toEmploymentType("APPRENTICESHIP")).toBe("APPRENTICESHIP");
    expect(employmentTypeLabel("APPRENTICESHIP")).toBe("APPRENTICESHIP");
    expect(toEmploymentType("")).toBe("");
    expect(employmentTypeLabel(null)).toBe("");
  });

  it("fixed term is CONTRACT and INTERNSHIP only, as Job Service reports it", () => {
    expect(JAVA_TYPES.filter(isFixedTerm)).toEqual(["CONTRACT", "INTERNSHIP"]);
    expect(isFixedTerm("Temporary")).toBe(false);
    expect(isFixedTerm("Freelancer")).toBe(false);
  });

  it("Temporary stays Temporary: never mapped to Freelancer or Full-time", () => {
    expect(JAVA_TYPES.filter(isTemporary)).toEqual(["TEMPORARY"]);
    expect(isTemporary("Temporary")).toBe(true);
    expect(isTemporary("Freelancer")).toBe(false);
    expect(toEmploymentType("Temporary")).not.toBe("FULL_TIME");
    expect(TEMPORARY_ONBOARDING_WARNING).toMatch(/HRMS onboarding is not yet supported/);
  });

  it("only FREELANCER takes the Rate Card track", () => {
    expect(JAVA_TYPES.filter(isFreelancer)).toEqual(["FREELANCER"]);
    expect(commercialTrack("FREELANCER")).toBe("RATE_CARD");
    expect(commercialTrack("TEMPORARY")).toBe("OFFER");
    expect(JAVA_TYPES.map(commercialTrack).filter((t) => t === "RATE_CARD")).toHaveLength(1);
  });
});

describe("employment types — every consumer uses the same map", () => {
  it("the requisition form offers all seven labels", () => {
    expect(employmentTypeLabels()).toEqual(JAVA_TYPES.map((v) => EMPLOYMENT_TYPE_LABEL[v]));
  });

  it("offers use the same values and labels", () => {
    expect(offerEmploymentTypes()).toEqual(JAVA_TYPES);
    expect(OFFER_LABELS).toBe(EMPLOYMENT_TYPE_LABEL);
  });

  it("payPeriod reads the enum value as well as the label", () => {
    expect(payPeriod("CONTRACT")).toBe("/mo");
    expect(payPeriod("INTERNSHIP")).toBe("/mo");
    expect(payPeriod("Contract")).toBe("/mo");
    for (const value of ["FULL_TIME", "PART_TIME", "CONSULTANT", "TEMPORARY", "FREELANCER"]) {
      expect(payPeriod(value)).toBe("/yr");
    }
    expect(payPeriod(undefined)).toBe("/yr");
  });

  it("explains the P0 offer guard's 409", () => {
    expect(describeOfferError({ status: 409, code: "RATE_CARD_TRACK_REQUIRED" }))
      .toMatch(/Rate Card instead of an offer/);
  });
});
