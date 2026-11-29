import { describe, it, expect } from "vitest";
import { isFreelancerJob } from "./rateCardApi.js";

// Decides whether the Candidates list shows the Rate Card action and whether the
// Offers tab shows Create Rate Card instead of Create Offer.
describe("isFreelancerJob", () => {
  it("is true only for a FREELANCER job", () => {
    expect(isFreelancerJob({ employmentType: "FREELANCER" })).toBe(true);
  });

  it.each(["FULL_TIME", "PART_TIME", "CONTRACT", "CONSULTANT", "INTERNSHIP", "TEMPORARY"])(
    "is false for %s (hired through an offer)", (type) => {
      expect(isFreelancerJob({ employmentType: type })).toBe(false);
    });

  it("is false when the job or its type is unknown, and is case-exact", () => {
    expect(isFreelancerJob(null)).toBe(false);
    expect(isFreelancerJob(undefined)).toBe(false);
    expect(isFreelancerJob({})).toBe(false);
    expect(isFreelancerJob({ employmentType: "freelancer" })).toBe(false);
  });
});
