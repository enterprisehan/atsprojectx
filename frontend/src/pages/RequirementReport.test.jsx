import { render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();

vi.mock("../lib/api.js", () => ({ api: { get: (...a) => get(...a) } }));
vi.mock("../state/AuthContext.jsx", () => ({ useAuth: () => ({ has: () => false }) }));
vi.mock("../state/ModalContext.jsx", () => ({ useModal: () => ({ openModal: vi.fn() }) }));
vi.mock("react-router-dom", () => ({
  useParams: () => ({ id: "job-1" }),
  useNavigate: () => vi.fn(),
  Link: ({ children }) => <a>{children}</a>,
}));

import RequirementReport from "./RequirementReport.jsx";

// The minimal Java report: Job Service's own JobResponse, its recruiter
// assignments, and the sections that are not migrated yet — no totals/funnel.
const MINIMAL = {
  job: {
    id: "job-1", title: "Process Associate", client: "Han Digital", location: "Chennai",
    status: "ACTIVE", employmentType: "FULL_TIME", workMode: "ONSITE",
    minExperienceYears: 1, maxExperienceYears: 3, numberOfPositions: 2,
    department: "Annotation", hiringManagerUserId: 5, createdAt: "2026-09-30T12:00:00Z",
  },
  recruiters: [{ recruiterUserId: 21 }, { recruiterUserId: 22 }],
  unavailable: [
    { section: "totals", reason: "Pipeline totals need Application/Candidate Service aggregation" },
    { section: "offers", reason: "No Offer service yet" },
  ],
};

describe("RequirementReport — minimal Java report", () => {
  beforeEach(() => {
    get.mockReset();
    get.mockResolvedValue({ status: "success", data: MINIMAL });
  });

  it("calls the Java report endpoint and renders the job block", async () => {
    render(<RequirementReport />);
    expect(await screen.findByText("Process Associate")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/jobs/job-1/report");
    expect(screen.getByText("Annotation")).toBeInTheDocument();
    expect(screen.getByText("2 recruiter(s) assigned")).toBeInTheDocument();
    expect(screen.getByText("User #5")).toBeInTheDocument();
  });

  it("shows unmigrated sections as 'Not migrated yet' instead of invented numbers", async () => {
    render(<RequirementReport />);
    expect(await screen.findByText("Not migrated yet")).toBeInTheDocument();
    expect(screen.getByText("offers")).toBeInTheDocument();
    expect(screen.queryByText("Candidates Submitted")).not.toBeInTheDocument();
    expect(screen.queryByText("Offers Summary")).not.toBeInTheDocument();
  });

  it("renders full pipeline metrics and candidate roster when downstream services provide data", async () => {
    get.mockImplementation((url) => {
      if (url === "/jobs/job-1/report") return Promise.resolve({ status: "success", data: MINIMAL });
      if (url === "/applications/by-job/job-1") {
        return Promise.resolve({
          status: "success",
          data: [
            { id: "app-1", candidateId: 101, status: "SCREENING_SELECTED", recruiter: "Jane Doe", createdAt: "2026-10-01T10:00:00Z" },
          ],
        });
      }
      if (url.startsWith("/offers")) {
        return Promise.resolve({
          status: "success",
          data: {
            items: [
              { id: "off-1", candidateName: "Alice Smith", salary: 800000, currency: "INR", status: "ACCEPTED", employmentType: "FULL_TIME", createdByName: "Jane Doe", createdAt: "2026-10-02T10:00:00Z" },
            ],
          },
        });
      }
      if (url.startsWith("/candidates/search")) {
        return Promise.resolve({
          status: "success",
          data: {
            items: [
              { id: 101, name: "Alice Smith", email: "alice@example.com", profile: "Frontend Engineer", experience: 3 },
            ],
          },
        });
      }
      return Promise.resolve({ status: "success", data: null });
    });

    render(<RequirementReport />);
    expect(await screen.findByText("Process Associate")).toBeInTheDocument();
    expect(await screen.findByText("Candidates Submitted")).toBeInTheDocument();
    expect(screen.queryByText("Not migrated yet")).not.toBeInTheDocument();
    expect(screen.getByText("Offers Summary")).toBeInTheDocument();
    expect(screen.getAllByText("Alice Smith").length).toBeGreaterThanOrEqual(1);
  });
});
