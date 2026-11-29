import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import Dashboard, {
  DEFAULT_STALLED_REVIEW_HOURS,
  DEFAULT_DORMANT_REQ_DAYS,
} from "../Dashboard.jsx";
import * as dashboardOverviewModule from "../../lib/dashboardOverview.js";
import * as authContextModule from "../../state/AuthContext.jsx";

const mockNavigate = vi.fn();
vi.mock("react-router-dom", async () => {
  const actual = await vi.importActual("react-router-dom");
  return {
    ...actual,
    useNavigate: () => mockNavigate,
  };
});

const mockPrint = vi.fn();
window.print = mockPrint;

const sampleOverviewData = {
  metrics: {
    active_requirements: 8,
    active_requirements_trend: 3,
    candidates: 125,
    candidates_trend: null,
    pipeline: 42,
    open_positions: 18,
    interviews: 6,
    offers: 5,
    offers_accepted: 3,
    hiring_rate: 14.5,
  },
  work_queue: [
    {
      key: "screening",
      label: "Pending Screening",
      description: "Candidates awaiting initial recruiter review",
      blocking: true,
      count: 7,
    },
    {
      key: "feedback_pending",
      label: "Pending Feedback",
      description: "Interviews completed without scorecards",
      blocking: true,
      count: 3,
    },
    {
      key: "general_queue",
      label: "General Sourcing",
      description: "Non-blocking sourcing queue",
      blocking: false,
      count: 12,
    },
  ],
  risks: [
    {
      type: "stalled_review",
      label: "4 applications waiting for review > 48h",
      urgency: "danger",
      link: "/candidates",
    },
    {
      type: "no_movement",
      label: "2 requirements have no candidate activity",
      urgency: "warning",
      link: "/requirements",
    },
  ],
  pipeline: {
    stages: {
      Screening: 15,
      "L1-Selected": 10,
      "L2-Selected": 8,
      "HR-Round": 5,
      "Offer-Accepted": 3,
      Onboarded: 2,
    },
    rejections: {
      "SCREENING REJECTED": 12,
      "L1 REJECTED": 6,
      "L2 REJECTED": 4,
      "OTHER REJECTIONS": 2,
    },
  },
  interviews: [
    {
      id: "iv-101",
      candidate: "Ankit Sharma",
      subject: "L1 Technical Round",
      start_date: "2026-11-10",
      start_time: "10:00 AM",
    },
    {
      id: "iv-102",
      candidate: "Pooja Reddy",
      subject: "Managerial Round",
      start_date: "2026-11-11",
      start_time: "02:30 PM",
    },
  ],
  activity: [
    {
      id: "act-1",
      actor_name: "Sai Kiran",
      action: "STATUS_UPDATED",
      new_value: "L1_SELECTED",
      detail: "",
      created_at: "2026-11-09T08:00:00Z",
    },
    {
      id: "act-2",
      actor_name: "Priya Sharma",
      action: "JOB_POSTED",
      new_value: "Senior Backend Engineer",
      detail: "",
      created_at: "2026-11-09T07:30:00Z",
    },
  ],
  trends: {
    labels: ["Jun", "Jul", "Aug", "Sep", "Oct", "Nov"],
    candidates: [10, 15, 25, 20, 30, 42],
    hires: [1, 2, 3, 2, 4, 3],
  },
  unavailable: [],
};

function createMockAuth(overrides = {}) {
  return {
    user: {
      name: "Sai Kiran",
      username: "admin@example.com",
      email: "admin@example.com",
      user_type: "SYSTEM_ADMIN",
      ...overrides.user,
    },
    role: overrides.role || "SYSTEM_ADMIN",
    roleLabel: overrides.roleLabel || "System Administrator",
    isManagement: overrides.isManagement !== undefined ? overrides.isManagement : true,
    isAuthed: true,
    booting: false,
    has: (perm) => (overrides.permissions || ["job.manage", "interview.schedule"]).includes(perm),
    ...overrides,
  };
}

describe("Dashboard UI/UX Component", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    mockNavigate.mockReset();
    mockPrint.mockReset();
    vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue(sampleOverviewData);
  });

  describe("Admin View & Executive Metrics Strip", () => {
    it("renders executive strip, greeting, and role indicator badge for Admin", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Executive Admin");
        expect(screen.getByRole("heading", { level: 1 })).toHaveTextContent(/Sai/i);
      });

      // Executive strip checks
      expect(screen.getByTestId("executive-metrics-strip")).toBeInTheDocument();
      expect(screen.getByText("Active Req.")).toBeInTheDocument();
      expect(screen.getByText("In Pipeline")).toBeInTheDocument();
      expect(screen.getByText("Open Positions")).toBeInTheDocument();
      expect(screen.getByText("Hiring Rate")).toBeInTheDocument();
      expect(screen.getByText("14.5%")).toBeInTheDocument();

      // Post Requirement CTA visible for Management
      expect(screen.getByRole("button", { name: /Post Requirement/i })).toBeInTheDocument();

      // Role switcher visible for Admin
      expect(screen.getByTestId("role-view-switcher")).toBeInTheDocument();
    });

    it("allows Admin to toggle role preview switcher to Recruiter, Hiring Manager and Interviewer views", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Executive Admin");
      });

      // Switch to Recruiter view
      const recruiterBtn = screen.getByRole("button", { name: "Recruiter" });
      fireEvent.click(recruiterBtn);

      expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Recruiter Workspace");
      expect(screen.getByRole("button", { name: /Add Candidate/i })).toBeInTheDocument();

      // Switch to Hiring Manager view
      const hmBtn = screen.getByRole("button", { name: "Hiring Manager" });
      fireEvent.click(hmBtn);

      expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Hiring Manager");
      expect(screen.getByRole("button", { name: /Review Candidates/i })).toBeInTheDocument();

      // Switch to Interviewer view
      const ivBtn = screen.getByRole("button", { name: "Interviewer" });
      fireEvent.click(ivBtn);

      expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Interview Panelist");
      expect(screen.getByRole("button", { name: /My Interviews/i })).toBeInTheDocument();
      expect(screen.getByTestId("interviewer-guidance-card")).toBeInTheDocument();

      // Switch back to Admin view
      const adminBtn = screen.getByRole("button", { name: "Admin" });
      fireEvent.click(adminBtn);

      expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Executive Admin");
    });
  });

  describe("Recruiter Role View", () => {
    it("renders recruiter-specific workspace, CTA, and operational queues without switcher", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(
        createMockAuth({
          role: "RECRUITER",
          roleLabel: "Recruiter",
          isManagement: false,
          user: { name: "Priya Sharma", user_type: "RECRUITER" },
        })
      );

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Recruiter Workspace");
      });

      // Role switcher should not be rendered for non-admins
      expect(screen.queryByTestId("role-view-switcher")).not.toBeInTheDocument();

      // Contextual Recruiter CTA
      expect(screen.getByRole("button", { name: /Add Candidate/i })).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: /Post Requirement/i })).not.toBeInTheDocument();

      // Clicking Add Candidate navigates to /candidates/new
      fireEvent.click(screen.getByRole("button", { name: /Add Candidate/i }));
      expect(mockNavigate).toHaveBeenCalledWith("/candidates/new");
    });
  });

  describe("Hiring Manager Role View", () => {
    it("renders hiring manager department overview and candidate review CTA", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(
        createMockAuth({
          role: "HIRING_MANAGER",
          roleLabel: "Hiring Manager",
          isManagement: false,
          user: { name: "Vikram Malhotra", user_type: "HIRING_MANAGER" },
        })
      );

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Hiring Manager");
      });

      expect(screen.getByRole("button", { name: /Review Candidates/i })).toBeInTheDocument();
      fireEvent.click(screen.getByRole("button", { name: /Review Candidates/i }));
      expect(mockNavigate).toHaveBeenCalledWith("/candidates");
    });
  });

  describe("Interviewer Role View", () => {
    it("renders interviewer workspace, guidance card, and hides admin pipeline charts", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(
        createMockAuth({
          role: "INTERVIEW_PANELIST",
          roleLabel: "Interview Panelist",
          isManagement: false,
          permissions: ["interview.feedback"],
          user: { name: "Ananya Sen", user_type: "INTERVIEW_PANELIST" },
        })
      );

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByTestId("role-indicator-badge")).toHaveTextContent("Interview Panelist");
      });

      // Pipeline and 6-month chart should be hidden for panelist view to preserve interview focus
      expect(screen.queryByTestId("pipeline-analytics-section")).not.toBeInTheDocument();
      expect(screen.queryByTestId("audit-activity-section")).not.toBeInTheDocument();

      // Interview guidance card and upcoming interviews should be present
      expect(screen.getByTestId("interviewer-guidance-card")).toBeInTheDocument();
      expect(screen.getByTestId("upcoming-interviews-section")).toBeInTheDocument();

      // CTA button
      expect(screen.getByRole("button", { name: /^My Interviews$/i })).toBeInTheDocument();
      fireEvent.click(screen.getByRole("button", { name: /^My Interviews$/i }));
      expect(mockNavigate).toHaveBeenCalledWith("/my-interviews");
    });
  });

  describe("Genuine Recruitment Risks & Thresholds", () => {
    it("renders genuine danger and warning risk alerts with configured SLA thresholds", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByTestId("recruitment-risks-section")).toBeInTheDocument();
      });

      expect(screen.getByTestId("risk-alert-stalled_review")).toBeInTheDocument();
      expect(screen.getByText(/4 applications waiting for review > 48h/i)).toBeInTheDocument();
      expect(
        screen.getByText(new RegExp(`${DEFAULT_STALLED_REVIEW_HOURS}h review requirement`, "i"))
      ).toBeInTheDocument();

      expect(screen.getByTestId("risk-alert-no_movement")).toBeInTheDocument();
      expect(screen.getByText(/2 requirements have no candidate activity/i)).toBeInTheDocument();
      expect(
        screen.getByText(new RegExp(`${DEFAULT_DORMANT_REQ_DAYS}d candidate activity threshold`, "i"))
      ).toBeInTheDocument();

      // Click to resolve navigates to target route
      fireEvent.click(screen.getByTestId("risk-alert-stalled_review"));
      expect(mockNavigate).toHaveBeenCalledWith("/candidates");
    });

    it("shows healthy message when zero risks are found and services succeeded", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());
      vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue({
        ...sampleOverviewData,
        risks: [],
      });

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(
          screen.getByText("No operational risks detected across active requisitions.")
        ).toBeInTheDocument();
      });
    });

    it("displays error message and NEVER converts missing service data to false healthy status", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());
      vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue({
        ...sampleOverviewData,
        risks: [],
        unavailable: [{ section: "applications", reason: "Connection timeout" }],
      });

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(
          screen.getByText(/Recruitment risk metrics unavailable/i)
        ).toBeInTheDocument();
        expect(
          screen.queryByText("No operational risks detected across active requisitions.")
        ).not.toBeInTheDocument();
      });
    });

    it("displays clean sync pending notice for unmigrated risk checks without development jargon", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());
      vi.spyOn(dashboardOverviewModule, "loadDashboardOverview").mockResolvedValue({
        ...sampleOverviewData,
        unavailable: [{ section: "risks.pending_offers", reason: "Pending" }],
      });

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(
          screen.getByText(/Offer approval velocity and scorecard feedback SLAs: sync pending/i)
        ).toBeInTheDocument();
        // Assert absence of internal migration jargon
        expect(screen.queryByText(/not migrated yet/i)).not.toBeInTheDocument();
        expect(screen.queryByText(/no Java service yet/i)).not.toBeInTheDocument();
      });
    });
  });

  describe("Operational Task Hub", () => {
    it("renders operational queue cards and filters between Action Required and All Queues", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByTestId("operational-task-hub")).toBeInTheDocument();
      });

      // Initial tab is "Action Required (Blocking)"
      expect(screen.getByTestId("queue-card-screening")).toBeInTheDocument();
      expect(screen.getByTestId("queue-card-feedback_pending")).toBeInTheDocument();
      // Non-blocking queue not visible initially
      expect(screen.queryByTestId("queue-card-general_queue")).not.toBeInTheDocument();

      // Click "All Queues"
      fireEvent.click(screen.getByRole("button", { name: /All Queues \(3\)/i }));

      expect(screen.getByTestId("queue-card-general_queue")).toBeInTheDocument();

      // Clicking a queue card navigates to queue route
      fireEvent.click(screen.getByTestId("queue-card-screening"));
      expect(mockNavigate).toHaveBeenCalledWith("/queues/screening");
    });
  });

  describe("Interactive Controls & Export", () => {
    it("updates date range filter and triggers reload", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByLabelText(/Filter date range/i)).toBeInTheDocument();
      });

      const select = screen.getByLabelText(/Filter date range/i);
      fireEvent.change(select, { target: { value: "90" } });

      await waitFor(() => {
        expect(dashboardOverviewModule.loadDashboardOverview).toHaveBeenCalledWith(90);
      });
    });

    it("triggers window.print when export button is clicked", async () => {
      vi.spyOn(authContextModule, "useAuth").mockReturnValue(createMockAuth());

      render(
        <MemoryRouter>
          <Dashboard />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByRole("button", { name: /Export/i })).toBeInTheDocument();
      });

      fireEvent.click(screen.getByRole("button", { name: /Export/i }));
      expect(mockPrint).toHaveBeenCalled();
    });
  });
});
