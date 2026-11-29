import React from "react";
import { describe, it, expect } from "vitest";
import { render, screen } from "@testing-library/react";
import EngagementDetails from "./EngagementDetails.jsx";

const staff = {
  pricingModel: { code: "MS", label: "Milestone-based", active: true },
  paymentBasis: { code: "PAY", label: "On milestone", active: false },
  engagementType: null,
  availability: [{ code: "WK", label: "Weekends", active: true }],
  budgetUnit: { code: "PROJECT", label: "for the whole project" },
  expectedHoursPerWeek: null,
  projectOverview: "Label a dataset",
  projectScope: "10k images",
  deliverables: ["Pilot labels"],
  acceptanceCriteria: ["98% agreement"],
  milestones: [{ sequence: 1, description: "Pilot", targetDate: "2026-12-20", amount: null, percentage: 40, paymentConditions: "On sign-off" }],
  expectedStartDate: "2026-12-01", expectedEndDate: null, engagementOngoing: true,
  timezoneOverlap: "IST", availabilityNotes: null,
};

describe("EngagementDetails", () => {
  it("shows the staff view, flagging an option deactivated after the job was saved", () => {
    render(<EngagementDetails engagement={staff} />);
    expect(screen.getByText("Milestone-based")).toBeInTheDocument();
    expect(screen.getByText("On milestone (inactive)")).toBeInTheDocument();
    expect(screen.getByText("for the whole project")).toBeInTheDocument();
    expect(screen.getByText("2026-12-01 → ongoing")).toBeInTheDocument();
    expect(screen.getByTestId("engagement-milestone")).toHaveTextContent("Pilot — by 2026-12-20 · 40% · On sign-off");
  });

  it("renders the candidate view without any commercial terms (none are sent)", () => {
    const candidate = {
      pricingModel: { code: "MS", label: "Milestone-based" }, engagementType: null, availability: [],
      projectOverview: "Label a dataset", projectScope: null, deliverables: ["Pilot labels"], acceptanceCriteria: [],
      milestones: [{ sequence: 1, description: "Pilot", targetDate: null }],
      expectedStartDate: "2026-12-01", expectedEndDate: "2027-03-31", engagementOngoing: false,
      timezoneOverlap: null, availabilityNotes: null,
    };
    const { container } = render(<EngagementDetails engagement={candidate} />);
    expect(screen.queryByText("Payment basis")).not.toBeInTheDocument();
    expect(screen.queryByText("Budget quoted")).not.toBeInTheDocument();
    expect(screen.getByTestId("engagement-milestone").textContent).toBe("Pilot");
    expect(container.textContent).toContain("2026-12-01 → 2027-03-31");
  });

  it("renders nothing for a job without an engagement", () => {
    const { container } = render(<EngagementDetails engagement={null} />);
    expect(container).toBeEmptyDOMElement();
  });
});
