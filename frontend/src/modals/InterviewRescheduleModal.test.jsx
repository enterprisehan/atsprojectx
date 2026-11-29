import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const put = vi.fn();
const toast = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), put: (...a) => put(...a) },
}));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => toast }));

import InterviewRescheduleModal from "./InterviewRescheduleModal.jsx";

const SAMPLE_INTERVIEW = {
  id: "iv-resched-1",
  subject: "Backend Engineer — L1 Interview",
  round: "L1 Interview",
  mode: "ONLINE",
  start_date: "2026-10-18",
  start_time: "10:00",
  end_time: "11:00",
  join_url: "https://meet.google.com/old-meet-123",
  location: null,
  instructions: "Original instructions",
  attendee_emails: ["interviewer@example.com"],
};

const SAMPLE_CANDIDATE = {
  id: 501,
  name: "Akash Sharma",
  email: "akash@example.com",
};

const SAMPLE_JOB = {
  id: "job-1",
  title: "Backend Engineer",
};

beforeEach(() => {
  get.mockReset();
  put.mockReset();
  toast.mockReset();

  get.mockImplementation((url) => {
    if (url === "/users/attendee-options") {
      return Promise.resolve({
        data: {
          options: [
            { id: 1, name: "Panel One", email: "panel1@example.com", department: "Engineering" },
            { id: 2, name: "Panel Two", email: "panel2@example.com", department: "Engineering" },
          ],
        },
      });
    }
    return Promise.resolve({ data: [] });
  });
});

describe("InterviewRescheduleModal", () => {
  it("pre-populates existing interview details", () => {
    render(
      <InterviewRescheduleModal
        interview={SAMPLE_INTERVIEW}
        candidate={SAMPLE_CANDIDATE}
        job={SAMPLE_JOB}
        onClose={vi.fn()}
      />
    );

    expect(screen.getByRole("heading", { name: "Reschedule Interview" })).toBeInTheDocument();
    expect(screen.getByText("Backend Engineer — L1 Interview")).toBeInTheDocument();
    expect(screen.getByDisplayValue("2026-10-18")).toBeInTheDocument();
    expect(screen.getByDisplayValue("10:00")).toBeInTheDocument();
    expect(screen.getByDisplayValue("11:00")).toBeInTheDocument();
    expect(screen.getByDisplayValue("https://meet.google.com/old-meet-123")).toBeInTheDocument();
    expect(screen.getByDisplayValue("Original instructions")).toBeInTheDocument();
  });

  it("submits PUT /interviews/{id}/reschedule with updated values", async () => {
    put.mockResolvedValue({
      status: "success",
      message: "Interview rescheduled",
      data: { ...SAMPLE_INTERVIEW, start_date: "2026-10-22", start_time: "14:00", end_time: "15:00" },
    });

    const onClose = vi.fn();
    const onSuccess = vi.fn();

    render(
      <InterviewRescheduleModal
        interview={SAMPLE_INTERVIEW}
        candidate={SAMPLE_CANDIDATE}
        job={SAMPLE_JOB}
        onClose={onClose}
        onSuccess={onSuccess}
      />
    );

    // Update Date
    const dateInput = screen.getByLabelText(/New Date/i);
    fireEvent.change(dateInput, { target: { value: "2026-10-22" } });

    // Update Start Time
    const startTimeInput = screen.getByLabelText(/Start Time/i);
    fireEvent.change(startTimeInput, { target: { value: "14:00" } });

    // Update End Time
    const endTimeInput = screen.getByLabelText(/End Time/i);
    fireEvent.change(endTimeInput, { target: { value: "15:00" } });

    // Enter Reschedule Reason
    const reasonInput = screen.getByLabelText(/Reason for Rescheduling/i);
    fireEvent.change(reasonInput, { target: { value: "Candidate requested slot change" } });

    // Click submit
    const submitBtn = screen.getByRole("button", { name: "Reschedule Interview" });
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(put).toHaveBeenCalledWith(
        "/interviews/iv-resched-1/reschedule",
        expect.objectContaining({
          startDate: "2026-10-22",
          startTime: "14:00",
          endTime: "15:00",
          reason: "Candidate requested slot change",
          candidateEmail: "akash@example.com",
          candidateName: "Akash Sharma",
          jobTitle: "Backend Engineer",
        })
      );
    });

    expect(toast).toHaveBeenCalledWith("Interview rescheduled successfully");
    expect(onSuccess).toHaveBeenCalled();
    expect(onClose).toHaveBeenCalled();
  });

  it("switches to OFFLINE mode and updates location", async () => {
    put.mockResolvedValue({
      status: "success",
      message: "Interview rescheduled",
      data: { ...SAMPLE_INTERVIEW, mode: "OFFLINE", location: "Room 101" },
    });

    const onClose = vi.fn();

    render(
      <InterviewRescheduleModal
        interview={SAMPLE_INTERVIEW}
        candidate={SAMPLE_CANDIDATE}
        job={SAMPLE_JOB}
        onClose={onClose}
      />
    );

    // Switch mode to Offline
    const offlineRadio = screen.getByLabelText(/Offline/i);
    fireEvent.click(offlineRadio);

    // Venue field should appear
    const locationInput = screen.getByLabelText(/Venue \/ Location/i);
    fireEvent.change(locationInput, { target: { value: "Room 101" } });

    // Submit
    const submitBtn = screen.getByRole("button", { name: "Reschedule Interview" });
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(put).toHaveBeenCalledWith(
        "/interviews/iv-resched-1/reschedule",
        expect.objectContaining({
          mode: "OFFLINE",
          location: "Room 101",
          joinUrl: null,
        })
      );
    });
  });
});
