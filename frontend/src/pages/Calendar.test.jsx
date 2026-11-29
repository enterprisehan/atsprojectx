import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const del = vi.fn();
const toast = vi.fn();
const openModal = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), del: (...a) => del(...a) },
}));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => toast }));
vi.mock("../state/ModalContext.jsx", () => ({ useModal: () => ({ openModal }) }));
// A scheduler by default; the P1 panelist case narrows this to feedback only.
let mockPermissions = ["interview.schedule", "interview.feedback"];
vi.mock("../state/AuthContext.jsx", () => ({ useAuth: () => ({ has: (p) => mockPermissions.includes(p) }) }));

import { ApiError } from "../lib/api.js";
import Calendar from "./Calendar.jsx";

// Interview Service: ApiResponse<PagedResponse<InterviewResponse>>.
const paged = (items) => ({ status: "success", message: null, data: { items, total: items.length, page: 1, size: 100, pages: 1 } });

const ONLINE = {
  id: "iv-1", applicationId: "app-1", candidateId: 501, jobId: "job-1", creatorUserId: 11,
  subject: "Backend engineer — L1", round: "L1 Interview", mode: "ONLINE",
  scheduledAt: "2026-10-05T10:00:00+05:30", endAt: "2026-10-05T11:00:00+05:30",
  location: null, joinUrl: "https://meet.example.com/abc", instructions: null, status: "SCHEDULED",
  attendees: [{ id: "a1", email: "panel@example.com", userId: null }],
};
const OFFLINE = {
  ...ONLINE, id: "iv-2", subject: "HR round", round: "HR", mode: "OFFLINE",
  scheduledAt: "2026-10-06T04:30:00Z", endAt: "2026-10-06T05:30:00Z",
  location: "Conference Room A", joinUrl: null, attendees: [],
};

beforeEach(() => {
  get.mockReset();
  del.mockReset();
  toast.mockReset();
  openModal.mockReset();
  mockPermissions = ["interview.schedule", "interview.feedback"];
});

describe("Calendar — interview actions follow interview.schedule (P1)", () => {
  it("a user without interview.schedule sees the interview but no Reschedule or Cancel", async () => {
    mockPermissions = ["interview.feedback"];
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([ONLINE]));
      return Promise.resolve({ data: [] });
    });
    render(<Calendar />);

    expect(await screen.findByText("Backend engineer — L1")).toBeInTheDocument();
    expect(screen.queryByTitle("Reschedule interview")).not.toBeInTheDocument();
    expect(screen.queryByTitle("Cancel interview")).not.toBeInTheDocument();
  });
});

describe("Calendar — Java Interview Service", () => {
  it("unwraps ApiResponse + PagedResponse and shows IST date/time, join URL and location", async () => {
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([ONLINE, OFFLINE]));
      if (url.startsWith("/candidates")) return Promise.resolve({ data: { items: [{ id: 501, name: "Akash Sharma", email: "akash@example.com" }] } });
      if (url.startsWith("/jobs")) return Promise.resolve({ data: { items: [{ id: "job-1", title: "Backend Engineer", code: "BE-01" }] } });
      return Promise.resolve({ data: [] });
    });
    render(<Calendar />);

    expect(await screen.findByText("05-10-2026")).toBeInTheDocument();
    expect(screen.getByText("panel@example.com")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Join Call/ })).toHaveAttribute("href", "https://meet.example.com/abc");

    // 04:30Z is 10:00 in Asia/Kolkata — shown in IST, not shifted to the browser zone.
    expect(screen.getByText("06-10-2026")).toBeInTheDocument();
    expect(screen.getAllByText("10:00–11:00")).toHaveLength(2);
    expect(screen.getByText("Conference Room A")).toBeInTheDocument();
    expect(screen.getAllByText("Akash Sharma").length).toBeGreaterThan(0);
    expect(screen.getAllByText(/Backend Engineer/).length).toBeGreaterThan(0);
    expect(get).toHaveBeenCalledWith("/interviews?page=1&size=100&status=SCHEDULED");
  });

  it("filters sessions by selected date", async () => {
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([ONLINE, OFFLINE]));
      return Promise.resolve({ data: [] });
    });
    render(<Calendar />);

    expect(await screen.findByText("05-10-2026")).toBeInTheDocument();
    expect(screen.getByText("06-10-2026")).toBeInTheDocument();

    const dateInput = screen.getByLabelText("Filter by specific date");
    fireEvent.change(dateInput, { target: { value: "2026-10-05" } });

    expect(screen.getByText("05-10-2026")).toBeInTheDocument();
    expect(screen.queryByText("06-10-2026")).not.toBeInTheDocument();
  });

  it("cancels with DELETE and reloads the calendar", async () => {
    let callCount = 0;
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) {
        callCount++;
        return Promise.resolve(paged(callCount === 1 ? [ONLINE] : []));
      }
      return Promise.resolve({ data: [] });
    });
    del.mockResolvedValue({ status: "success", message: "Interview cancelled", data: { ...ONLINE, status: "CANCELLED" } });
    render(<Calendar />);

    fireEvent.click(await screen.findByTitle("Cancel interview"));

    await waitFor(() => expect(del).toHaveBeenCalledWith("/interviews/iv-1"));
    expect(await screen.findByText("No interviews scheduled yet.")).toBeInTheDocument();
    expect(callCount).toBe(2);
    expect(toast).toHaveBeenCalledWith("Interview cancelled");
  });

  it("shows a cancel error (e.g. 409 / 403) and still refreshes", async () => {
    let callCount = 0;
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) {
        callCount++;
        return Promise.resolve(paged([ONLINE]));
      }
      return Promise.resolve({ data: [] });
    });
    del.mockRejectedValue(new ApiError("This interview is already cancelled.", 409, undefined, "INVALID_CANCELLATION"));
    render(<Calendar />);

    fireEvent.click(await screen.findByTitle("Cancel interview"));

    await waitFor(() => expect(toast).toHaveBeenCalledWith("This interview is already cancelled.", "err"));
    await waitFor(() => expect(callCount).toBe(2));
  });

  it("shows a load error such as 403 instead of an empty calendar", async () => {
    get.mockRejectedValue(new ApiError("You do not have permission to perform this action.", 403, undefined, "PERMISSION_DENIED"));
    render(<Calendar />);

    expect(await screen.findByText("You do not have permission to perform this action.")).toBeInTheDocument();
  });

  it("shows expired state, Call Expired, and hides Join Call and Cancel when feedback is done", async () => {
    const COMPLETED_INTERVIEW = {
      ...ONLINE,
      id: "iv-completed",
      hasFeedback: true,
      feedbackRecommendation: "STRONG_HIRE",
      feedbackSubmittedByUserId: 11,
    };
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([COMPLETED_INTERVIEW]));
      return Promise.resolve({ data: [] });
    });
    render(<Calendar />);

    expect(await screen.findByText("Feedback Received")).toBeInTheDocument();
    expect(screen.getAllByText("Expired").length).toBeGreaterThan(0);
    expect(screen.getByText("Call Expired")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /Join Call/ })).not.toBeInTheDocument();
    expect(screen.queryByTitle("Cancel interview")).not.toBeInTheDocument();
    expect(screen.queryByTitle("Reschedule interview")).not.toBeInTheDocument();
  });

  it("shows Reschedule button on active interviews and opens the reschedule modal", async () => {
    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([ONLINE]));
      return Promise.resolve({ data: [] });
    });
    render(<Calendar />);

    const reschedBtn = await screen.findByTitle("Reschedule interview");
    expect(reschedBtn).toBeInTheDocument();
    fireEvent.click(reschedBtn);

    expect(openModal).toHaveBeenCalled();
  });

  it("renders active interviews at top and expired interviews at bottom", async () => {
    const EXPIRED_EARLIER = {
      ...ONLINE,
      id: "iv-expired-earlier",
      subject: "Expired Earlier Session",
      scheduledAt: "2026-10-01T10:00:00+05:30",
      endAt: "2026-10-01T11:00:00+05:30",
      hasFeedback: true,
      feedbackRecommendation: "STRONG_HIRE",
      status: "COMPLETED",
    };
    const ACTIVE_LATER = {
      ...ONLINE,
      id: "iv-active-later",
      subject: "Active Upcoming Session",
      scheduledAt: "2026-10-15T10:00:00+05:30",
      endAt: "2026-10-15T11:00:00+05:30",
      hasFeedback: false,
      status: "SCHEDULED",
    };

    get.mockImplementation((url) => {
      if (url.startsWith("/interviews")) return Promise.resolve(paged([EXPIRED_EARLIER, ACTIVE_LATER]));
      return Promise.resolve({ data: [] });
    });
    render(<Calendar />);

    const activeEl = await screen.findByText("Active Upcoming Session");
    const expiredEl = screen.getByText("Expired Earlier Session");
    expect(activeEl).toBeInTheDocument();
    expect(expiredEl).toBeInTheDocument();

    // Verify ordering in DOM: active session comes before expired session
    expect(activeEl.compareDocumentPosition(expiredEl)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    expect(screen.getByText("Past & Expired Interviews")).toBeInTheDocument();
  });
});
