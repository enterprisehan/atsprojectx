import { describe, expect, it } from "vitest";
import { buildGroupedNavItems } from "./navItems.js";

const keys = (modules) =>
  buildGroupedNavItems({ modules, isManagement: false }).flatMap((group) => group.items.map((item) => item.key));

describe("sidebar — interview pages after the P1 permission split", () => {
  it("an Interview Panelist (no Calendar) still reaches My Interviews, but not the Calendar", () => {
    const nav = keys(["dashboard", "candidates", "interview_feedback", "candidate_portal"]);
    expect(nav).toContain("my-interviews");
    expect(nav).toContain("candidates");
    expect(nav).not.toContain("calendar");
  });

  it("a scheduler with Calendar sees both Calendar and My Interviews", () => {
    const nav = keys(["dashboard", "calendar", "interview_feedback"]);
    expect(nav).toContain("calendar");
    expect(nav).toContain("my-interviews");
  });

  it("the permission groups add no sidebar page of their own", () => {
    const nav = keys(["dashboard", "pipeline_moves", "interview_feedback"]);
    expect(nav).not.toContain("pipeline_moves");
    expect(nav).not.toContain("interview_feedback");
  });

  it("a role with neither Calendar nor interview feedback gets no interview pages", () => {
    const nav = keys(["dashboard", "candidates"]);
    expect(nav).not.toContain("my-interviews");
    expect(nav).not.toContain("calendar");
  });
});
