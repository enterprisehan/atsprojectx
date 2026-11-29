import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { MemoryRouter } from "react-router-dom";

const get = vi.fn();
const del = vi.fn();
const toast = vi.fn();
const openModal = vi.fn();
let mockUser = { id: 101, username: "ivan", email: "ivan@example.com", name: "Ivan Interviewer" };

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), del: (...a) => del(...a) },
}));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => toast }));
vi.mock("../state/ModalContext.jsx", () => ({ useModal: () => ({ openModal }) }));
// A scheduler by default; the P1 panelist case narrows this to feedback only.
let mockPermissions = ["interview.schedule", "interview.feedback"];
vi.mock("../state/AuthContext.jsx", () => ({
  useAuth: () => ({ user: mockUser, has: (p) => mockPermissions.includes(p) }),
}));

import MyInterviews from "./MyInterviews.jsx";

function renderMyInterviews(initialEntries = ["/my-interviews"]) {
  return render(
    <MemoryRouter initialEntries={initialEntries}>
      <MyInterviews />
    </MemoryRouter>
  );
}

const paged = (items) => ({
  status: "success",
  message: null,
  data: { items, total: items.length, page: 1, size: 100, pages: 1 },
});

const INTERVIEW_WITH_IVAN = {
  id: "iv-101",
  applicationId: "app-101",
  candidateId: 601,
  jobId: "job-101",
  creatorUserId: 11,
  subject: "Technical Interview — Round 1",
  round: "Technical L1",
  mode: "ONLINE",
  scheduledAt: "2026-10-15T10:00:00+05:30",
  endAt: "2026-10-15T11:00:00+05:30",
  location: null,
  joinUrl: "https://meet.google.com/abc-xyz",
  instructions: "Focus on Java Core and Spring Boot",
  status: "SCHEDULED",
  attendees: [
    { id: "att-1", email: "ivan@example.com", userId: 101 },
    { id: "att-2", email: "lead@example.com", userId: null },
  ],
};

const INTERVIEW_OTHER = {
  id: "iv-102",
  applicationId: "app-102",
  candidateId: 602,
  jobId: "job-102",
  creatorUserId: 12,
  subject: "Management Round",
  round: "HM Round",
  mode: "OFFLINE",
  scheduledAt: "2026-10-16T14:00:00+05:30",
  endAt: "2026-10-16T15:00:00+05:30",
  location: "Meeting Room B",
  joinUrl: null,
  instructions: null,
  status: "SCHEDULED",
  attendees: [{ id: "att-3", email: "other@example.com", userId: 102 }],
};

beforeEach(() => {
  get.mockReset();
  del.mockReset();
  toast.mockReset();
  openModal.mockReset();
  mockUser = { id: 101, username: "ivan", email: "ivan@example.com", name: "Ivan Interviewer" };
  mockPermissions = ["interview.schedule", "interview.feedback"];
});

describe("MyInterviews — a panelist without interview.schedule (P1)", () => {
  it("sees their interview but no Reschedule or Cancel", async () => {
    mockPermissions = ["interview.feedback"];
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([INTERVIEW_WITH_IVAN]));
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews();

    expect(await screen.findByText("Technical Interview — Round 1")).toBeInTheDocument();
    expect(screen.queryByTitle("Reschedule interview")).not.toBeInTheDocument();
    expect(screen.queryByTitle("Cancel interview")).not.toBeInTheDocument();
  });
});

describe("MyInterviews Page", () => {
  it("renders only interviews where the current user is an attendee or assigned", async () => {
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([INTERVIEW_WITH_IVAN, INTERVIEW_OTHER]));
      if (url.startsWith("/candidates")) {
        return Promise.resolve({
          data: {
            items: [
              { id: 601, name: "Billa Candidate", email: "billa@example.com" },
              { id: 602, name: "Other Candidate", email: "other@example.com" },
            ],
          },
        });
      }
      if (url.startsWith("/jobs")) {
        return Promise.resolve({
          data: {
            items: [{ id: "job-101", title: "Senior Java Developer", code: "SJD-01" }],
          },
        });
      }
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews();

    // Should display IVAN's interview
    expect(await screen.findByText("Technical Interview — Round 1")).toBeInTheDocument();
    expect(screen.getByText("Billa Candidate")).toBeInTheDocument();
    expect(screen.getByText(/Senior Java Developer/)).toBeInTheDocument();
    expect(screen.getByText(/ivan@example.com/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Join Call/ })).toHaveAttribute("href", "https://meet.google.com/abc-xyz");

    // Should NOT display the other interview where Ivan is not an attendee
    expect(screen.queryByText("Management Round")).not.toBeInTheDocument();
    expect(screen.queryByText("Other Candidate")).not.toBeInTheDocument();
  });

  it("filters sessions by search term", async () => {
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([INTERVIEW_WITH_IVAN]));
      if (url.startsWith("/candidates")) {
        return Promise.resolve({
          data: { items: [{ id: 601, name: "Billa Candidate", email: "billa@example.com" }] },
        });
      }
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews();

    expect(await screen.findByText("Technical Interview — Round 1")).toBeInTheDocument();

    const searchInput = screen.getByPlaceholderText(/Search candidate/i);
    fireEvent.change(searchInput, { target: { value: "NonExistentSubject" } });

    expect(await screen.findByText("No interviews match the selected filters.")).toBeInTheDocument();
  });

  it("allows resetting filters when no matching interviews are found", async () => {
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([INTERVIEW_WITH_IVAN]));
      if (url.startsWith("/candidates")) {
        return Promise.resolve({
          data: { items: [{ id: 601, name: "Billa Candidate", email: "billa@example.com" }] },
        });
      }
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews();

    expect(await screen.findByText("Technical Interview — Round 1")).toBeInTheDocument();

    const searchInput = screen.getByPlaceholderText(/Search candidate/i);
    fireEvent.change(searchInput, { target: { value: "NonExistent" } });

    const resetBtn = await screen.findByRole("button", { name: /Reset Filters/i });
    fireEvent.click(resetBtn);

    expect(await screen.findByText("Technical Interview — Round 1")).toBeInTheDocument();
  });

  it("filters sessions by feedback status (Feedback Done vs Pending)", async () => {
    const ivDone = {
      ...INTERVIEW_WITH_IVAN,
      id: "iv-101",
      subject: "Session Done",
      hasFeedback: true,
      feedbackRecommendation: "STRONG_HIRE",
      feedbackSubmittedByUserId: 101,
    };
    const ivPending = {
      ...INTERVIEW_WITH_IVAN,
      id: "iv-103",
      subject: "Session Pending",
      hasFeedback: false,
      feedbackRecommendation: null,
      feedbackSubmittedByUserId: null,
    };

    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([ivDone, ivPending]));
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews();

    expect(await screen.findByText("Session Done")).toBeInTheDocument();
    expect(screen.getByText("Session Pending")).toBeInTheDocument();

    // Click "Feedback Done" filter
    const doneFilterBtn = screen.getByRole("button", { name: /Feedback Done/i });
    fireEvent.click(doneFilterBtn);

    expect(screen.getByText("Session Done")).toBeInTheDocument();
    expect(screen.queryByText("Session Pending")).not.toBeInTheDocument();

    // Click "Pending" filter
    const pendingFilterBtn = screen.getByRole("button", { name: /^Pending/i });
    fireEvent.click(pendingFilterBtn);

    expect(screen.queryByText("Session Done")).not.toBeInTheDocument();
    expect(screen.getByText("Session Pending")).toBeInTheDocument();
  });

  it("initializes feedbackFilter to PENDING when ?feedback=pending is present in URL", async () => {
    const ivDone = {
      ...INTERVIEW_WITH_IVAN,
      id: "iv-101",
      subject: "Session Done",
      hasFeedback: true,
      feedbackRecommendation: "STRONG_HIRE",
      feedbackSubmittedByUserId: 101,
    };
    const ivPending = {
      ...INTERVIEW_WITH_IVAN,
      id: "iv-103",
      subject: "Session Pending",
      hasFeedback: false,
      feedbackRecommendation: null,
      feedbackSubmittedByUserId: null,
    };

    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([ivDone, ivPending]));
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews(["/my-interviews?feedback=pending"]);

    // Only pending session should be shown initially
    expect(await screen.findByText("Session Pending")).toBeInTheDocument();
    expect(screen.queryByText("Session Done")).not.toBeInTheDocument();

    // The Pending button is active
    const pendingFilterBtn = screen.getByRole("button", { name: /^Pending/i });
    expect(pendingFilterBtn).toHaveClass("bg-amber-500");
  });

  it("renders active interviews at top and expired interviews at bottom", async () => {
    const expiredEarly = {
      ...INTERVIEW_WITH_IVAN,
      id: "iv-expired",
      subject: "Ivan Expired Early",
      scheduledAt: "2026-10-01T10:00:00+05:30",
      endAt: "2026-10-01T11:00:00+05:30",
      hasFeedback: true,
      feedbackRecommendation: "HIRE",
      status: "COMPLETED",
    };
    const activeLate = {
      ...INTERVIEW_WITH_IVAN,
      id: "iv-active",
      subject: "Ivan Active Late",
      scheduledAt: "2026-10-20T10:00:00+05:30",
      endAt: "2026-10-20T11:00:00+05:30",
      hasFeedback: false,
      status: "SCHEDULED",
    };

    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([expiredEarly, activeLate]));
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews();

    const activeEl = await screen.findByText("Ivan Active Late");
    const expiredEl = screen.getByText("Ivan Expired Early");
    expect(activeEl).toBeInTheDocument();
    expect(expiredEl).toBeInTheDocument();

    // Verify ordering in DOM: active session comes before expired session
    expect(activeEl.compareDocumentPosition(expiredEl)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    expect(screen.getByText("Past & Expired Interviews")).toBeInTheDocument();
  });

  it("shows Reschedule button on active interviews and opens the reschedule modal", async () => {
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([INTERVIEW_WITH_IVAN]));
      return Promise.resolve({ data: [] });
    });

    renderMyInterviews();

    const reschedBtn = await screen.findByTitle("Reschedule interview");
    expect(reschedBtn).toBeInTheDocument();
    fireEvent.click(reschedBtn);

    expect(openModal).toHaveBeenCalled();
  });
});
