import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
const put = vi.fn();
const del = vi.fn();

vi.mock("./api.js", async (orig) => ({
  ...(await orig()),
  api: {
    get: (...a) => get(...a),
    post: (...a) => post(...a),
    put: (...a) => put(...a),
    del: (...a) => del(...a),
  },
}));

import { ApiError } from "./api.js";
import {
  buildCreateInterviewRequest,
  buildRescheduleInterviewRequest,
  cancelInterview,
  createInterview,
  rescheduleInterview,
  describeInterviewError,
  getInterviewFeedback,
  HIRING_RECOMMENDATIONS,
  InterviewFormError,
  listInterviews,
  loadApplicationOptions,
  loadCalendarEvents,
  loadUpcomingInterviews,
  mapInterviewToCalendarEvent,
  submitInterviewFeedback,
  toDashboardInterview,
  toProjectDateTime,
  updateInterviewFeedback,
} from "./interviewApi.js";

// Interview Service wraps bodies in ApiResponse; lists are PagedResponse.
const wrap = (data) => ({ status: "success", message: null, data });
const paged = (items, page = 1, pages = 1) => wrap({ items, total: items.length, page, size: 100, pages });

// A Java InterviewResponse, exactly as Interview Service serializes it.
const IV = {
  id: "iv-1",
  applicationId: "app-1",
  candidateId: 501,
  jobId: "job-1",
  creatorUserId: 11,
  subject: "Backend engineer — L1",
  round: "L1 Interview",
  mode: "ONLINE",
  scheduledAt: "2026-10-05T10:00:00+05:30",
  endAt: "2026-10-05T11:00:00+05:30",
  location: null,
  joinUrl: "https://meet.example.com/abc",
  instructions: "Bring ID proof",
  status: "SCHEDULED",
  cancelledAt: null,
  cancellationReason: null,
  attendees: [
    { id: "a1", email: "panel.one@example.com", userId: null, createdAt: "2026-10-01T09:00:00+05:30" },
    { id: "a2", email: "panel.two@example.com", userId: null, createdAt: "2026-10-01T09:00:00+05:30" },
  ],
  createdAt: "2026-10-01T09:00:00+05:30",
  updatedAt: "2026-10-01T09:00:00+05:30",
};

beforeEach(() => {
  get.mockReset();
  post.mockReset();
  put.mockReset();
  del.mockReset();
});

describe("toProjectDateTime — Asia/Kolkata", () => {
  it("keeps an IST OffsetDateTime at its IST wall-clock time", () => {
    expect(toProjectDateTime("2026-10-05T10:00:00+05:30")).toEqual({ date: "2026-10-05", time: "10:00" });
  });

  it("converts other offsets into IST rather than the browser's zone", () => {
    expect(toProjectDateTime("2026-10-05T04:30:00Z")).toEqual({ date: "2026-10-05", time: "10:00" });
    expect(toProjectDateTime("2026-10-04T20:00:00Z")).toEqual({ date: "2026-10-05", time: "01:30" });
  });

  it("returns blanks for missing or invalid input", () => {
    expect(toProjectDateTime(null)).toEqual({ date: "", time: "" });
    expect(toProjectDateTime("not a date")).toEqual({ date: "", time: "" });
  });
});

describe("mapInterviewToCalendarEvent", () => {
  it("maps the Java InterviewResponse to the Calendar event shape", () => {
    expect(mapInterviewToCalendarEvent(IV)).toEqual({
      id: "iv-1",
      subject: "Backend engineer — L1",
      start_date: "2026-10-05",
      start_time: "10:00",
      end_date: "2026-10-05",
      end_time: "11:00",
      attendees: "panel.one@example.com, panel.two@example.com",
      attendee_emails: ["panel.one@example.com", "panel.two@example.com"],
      join_url: "https://meet.example.com/abc",
      location: null,
      mode: "ONLINE",
      round: "L1 Interview",
      status: "SCHEDULED",
      instructions: "Bring ID proof",
      candidate_id: 501,
      job_id: "job-1",
      application_id: "app-1",
      has_feedback: false,
      feedback_recommendation: null,
      feedback_submitted_by_user_id: null,
    });
  });

  it("keeps an OFFLINE location and has no join URL", () => {
    const ev = mapInterviewToCalendarEvent({ ...IV, mode: "OFFLINE", joinUrl: null, location: "Conference Room A" });
    expect(ev.location).toBe("Conference Room A");
    expect(ev.join_url).toBeNull();
  });
});

describe("listing", () => {
  it("unwraps ApiResponse + PagedResponse and follows every page", async () => {
    get.mockImplementation((path) => {
      if (path === "/interviews?page=1&size=100&status=SCHEDULED") return Promise.resolve(paged([IV], 1, 2));
      if (path === "/interviews?page=2&size=100&status=SCHEDULED") {
        return Promise.resolve(paged([{ ...IV, id: "iv-2" }], 2, 2));
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    const items = await listInterviews({ status: "SCHEDULED" });

    expect(items.map((i) => i.id)).toEqual(["iv-1", "iv-2"]);
  });

  it("loads only SCHEDULED interviews, mapped for the Calendar", async () => {
    get.mockResolvedValue(paged([IV]));

    const events = await loadCalendarEvents();

    expect(get).toHaveBeenCalledWith("/interviews?page=1&size=100&status=SCHEDULED");
    expect(events[0]).toMatchObject({ id: "iv-1", start_date: "2026-10-05", start_time: "10:00" });
  });
});

describe("buildCreateInterviewRequest", () => {
  const FORM = {
    applicationId: "app-1",
    subject: "  Backend engineer — L1 ",
    startDate: "2026-10-12",
    startTime: "10:00",
    endDate: "",
    endTime: "11:00",
    attendees: " Panel.One@Example.com , panel.two@example.com,, ",
    round: "L1 Interview",
    mode: "ONLINE",
    location: "",
    joinUrl: "https://meet.example.com/abc",
    instructions: "",
  };

  it("builds the exact camelCase body with only the backend's fields", () => {
    expect(buildCreateInterviewRequest(FORM)).toEqual({
      applicationId: "app-1",
      subject: "Backend engineer — L1",
      startDate: "2026-10-12",
      startTime: "10:00",
      endDate: null,
      endTime: "11:00",
      attendees: ["Panel.One@Example.com", "panel.two@example.com"],
      round: "L1 Interview",
      mode: "ONLINE",
      location: null,
      joinUrl: "https://meet.example.com/abc",
      instructions: null,
    });
  });

  it("never sends candidateId, jobId, tenantId or creatorUserId, even if present on the form", () => {
    const body = buildCreateInterviewRequest({
      ...FORM, candidateId: 501, jobId: "job-1", tenantId: "tenant-b", creatorUserId: 99,
      candidate_id: 501,
    });
    for (const key of ["candidateId", "jobId", "tenantId", "creatorUserId", "candidate_id"]) {
      expect(body).not.toHaveProperty(key);
    }
  });

  it("ONLINE sends the meeting URL as joinUrl and no location", () => {
    const body = buildCreateInterviewRequest(FORM);
    expect(body.joinUrl).toBe("https://meet.example.com/abc");
    expect(body.location).toBeNull();
  });

  it("OFFLINE sends location and no joinUrl", () => {
    const body = buildCreateInterviewRequest({ ...FORM, mode: "OFFLINE", joinUrl: "", location: "Room A" });
    expect(body.mode).toBe("OFFLINE");
    expect(body.location).toBe("Room A");
    expect(body.joinUrl).toBeNull();
  });

  it("rejects, rather than drops, a location on ONLINE or a joinUrl on OFFLINE", () => {
    expect(() => buildCreateInterviewRequest({ ...FORM, location: "Room A" })).toThrow(InterviewFormError);
    expect(() => buildCreateInterviewRequest({ ...FORM, mode: "OFFLINE", location: "Room A" }))
      .toThrow(InterviewFormError);
  });

  it("requires an application", () => {
    expect(() => buildCreateInterviewRequest({ ...FORM, applicationId: "" }))
      .toThrow("Select the application this interview is for.");
  });

  it("passes endDate through for an interview that ends after midnight", () => {
    expect(buildCreateInterviewRequest({ ...FORM, endDate: "2026-10-13" }).endDate).toBe("2026-10-13");
  });
});

describe("create / cancel", () => {
  it("POSTs the body to /interviews and returns the unwrapped InterviewResponse", async () => {
    post.mockResolvedValue(wrap(IV));
    const body = { applicationId: "app-1" };

    await expect(createInterview(body)).resolves.toEqual(IV);
    expect(post).toHaveBeenCalledWith("/interviews", body);
  });

  it("cancels with DELETE (soft cancel), adding ?reason= only when given", async () => {
    del.mockResolvedValue(wrap({ ...IV, status: "CANCELLED" }));

    await cancelInterview("iv-1");
    await cancelInterview("iv-1", "Candidate asked to reschedule");

    expect(del).toHaveBeenNthCalledWith(1, "/interviews/iv-1");
    expect(del).toHaveBeenNthCalledWith(2, "/interviews/iv-1?reason=Candidate%20asked%20to%20reschedule");
  });

  it("reschedules with PUT /interviews/{id}/reschedule and unwraps response", async () => {
    put.mockResolvedValue(wrap({ ...IV, scheduledAt: "2026-10-25T14:00:00+05:30" }));
    const body = {
      startDate: "2026-10-25",
      startTime: "14:00",
      endTime: "15:00",
      reason: "Panel unavailable",
    };

    const res = await rescheduleInterview("iv-1", body);
    expect(put).toHaveBeenCalledWith("/interviews/iv-1/reschedule", body);
    expect(res.scheduledAt).toBe("2026-10-25T14:00:00+05:30");
  });

  it("buildRescheduleInterviewRequest validates required date and times", () => {
    expect(() => buildRescheduleInterviewRequest({}))
      .toThrow(InterviewFormError);

    expect(() => buildRescheduleInterviewRequest({ startDate: "2026-10-25" }))
      .toThrow("Choose a start time.");

    expect(() => buildRescheduleInterviewRequest({ startDate: "2026-10-25", startTime: "10:00" }))
      .toThrow("Choose an end time.");

    const req = buildRescheduleInterviewRequest({
      startDate: "2026-10-25",
      startTime: "10:00",
      endTime: "11:00",
      mode: "ONLINE",
      joinUrl: "https://meet.google.com/test",
      reason: "Conflict",
    });

    expect(req.startDate).toBe("2026-10-25");
    expect(req.startTime).toBe("10:00");
    expect(req.endTime).toBe("11:00");
    expect(req.mode).toBe("ONLINE");
    expect(req.joinUrl).toBe("https://meet.google.com/test");
    expect(req.reason).toBe("Conflict");
  });
});

describe("loadApplicationOptions", () => {
  it("lists a candidate's applications with job title and status from existing endpoints", async () => {
    get.mockImplementation((path) => {
      if (path === "/applications/by-candidate/501") {
        return Promise.resolve(wrap([
          { id: "app-1", candidateId: 501, jobId: "job-1", status: "L1_SCHEDULE", duplicate: false },
          { id: "app-2", candidateId: 501, jobId: "job-2", status: "SCREENING", duplicate: false },
          { id: "app-3", candidateId: 501, jobId: "job-1", status: "SCREENING", duplicate: true },
        ]));
      }
      if (path === "/jobs/job-1") return Promise.resolve({ id: "job-1", title: "Process Associate" });
      if (path === "/jobs/job-2") return Promise.reject(new ApiError("Job not found", 404));
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    const options = await loadApplicationOptions(501);

    expect(options).toEqual([
      { id: "app-1", jobId: "job-1", status: "L1_SCHEDULE", jobTitle: "Process Associate" },
      { id: "app-2", jobId: "job-2", status: "SCREENING", jobTitle: "Job job-2" },
    ]);
  });
});

describe("dashboard", () => {
  it("maps an interview to the dashboard shape in IST", () => {
    expect(toDashboardInterview(IV, "Priya S")).toEqual({
      id: "iv-1",
      start_date: "2026-10-05",
      start_time: "10:00",
      candidate: "Priya S",
      subject: "Backend engineer — L1",
    });
    expect(toDashboardInterview(IV, undefined).candidate).toBe("Candidate #501");
  });

  it("keeps only the next 7 days and resolves names with one batched candidate search", async () => {
    const now = new Date("2026-10-05T00:00:00+05:30").getTime();
    get.mockImplementation((path) => {
      if (path.startsWith("/interviews?")) {
        return Promise.resolve(paged([
          { ...IV, id: "past", scheduledAt: "2026-10-04T10:00:00+05:30" },
          { ...IV, id: "soon", candidateId: 501, scheduledAt: "2026-10-06T10:00:00+05:30" },
          { ...IV, id: "soon-2", candidateId: 502, scheduledAt: "2026-10-11T09:00:00+05:30" },
          { ...IV, id: "later", candidateId: 503, scheduledAt: "2026-10-13T10:00:00+05:30" },
        ]));
      }
      if (path === "/candidates/search?ids=501,502&size=2&page=1") {
        return Promise.resolve(wrap({ items: [{ id: 501, name: "Priya S" }, { id: 502, name: "Arun K" }] }));
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    const upcoming = await loadUpcomingInterviews({ now });

    expect(upcoming.map((u) => [u.id, u.candidate, u.start_date, u.start_time])).toEqual([
      ["soon", "Priya S", "2026-10-06", "10:00"],
      ["soon-2", "Arun K", "2026-10-11", "09:00"],
    ]);
    expect(get.mock.calls.filter(([p]) => p.startsWith("/candidates/"))).toHaveLength(1);
  });
});

describe("describeInterviewError", () => {
  it("shows field details for VALIDATION_FAILED", () => {
    const err = new ApiError("Validation failed", 400, undefined, "VALIDATION_FAILED",
      ["subject is required", "applicationId is required"]);
    expect(describeInterviewError(err)).toBe("subject is required; applicationId is required");
  });

  it.each([
    ["APPLICATION_NOT_FOUND", 400, "Application app-1 was not found."],
    ["INVALID_SCHEDULE", 400, "The interview must end after it starts."],
    ["INVALID_REQUEST_PARAMETER", 400, "mode must be ONLINE or OFFLINE"],
    ["INTERVIEW_NOT_FOUND", 404, "Interview iv-1 was not found."],
    ["INVALID_CANCELLATION", 409, "This interview is already cancelled."],
    ["PERMISSION_DENIED", 403, "Only the interview's creator can cancel it."],
  ])("surfaces the backend message for %s", (code, status, message) => {
    expect(describeInterviewError(new ApiError(message, status, undefined, code))).toBe(message);
  });

  it("explains 503 SERVICE_UNAVAILABLE without leaking internals", () => {
    const err = new ApiError("A dependent service could not be reached.", 503, undefined, "SERVICE_UNAVAILABLE");
    expect(describeInterviewError(err)).toBe("A dependent service is unavailable. Please try again shortly.");
  });

  it("falls back to a generic message for 403 without one", () => {
    expect(describeInterviewError(new ApiError("", 403))).toBe("You do not have permission to perform this action.");
  });

  it("explains STATUS_SYNC_FAILED", () => {
    const err = new ApiError("Sync failed", 503, undefined, "STATUS_SYNC_FAILED");
    expect(describeInterviewError(err)).toBe("Sync failed");
  });
});

describe("interview feedback scorecards", () => {
  const FEEDBACK = {
    id: "fb-1",
    interviewId: "iv-1",
    applicationId: "app-1",
    candidateId: 501,
    technicalRating: 5,
    domainRating: 4,
    communicationRating: 4,
    recommendation: "STRONG_HIRE",
    strengths: "Great coding skills",
    weaknesses: "None",
    comments: "Hire",
    statusSynchronized: true,
  };

  it("getInterviewFeedback returns unwrapped feedback when found", async () => {
    get.mockResolvedValue(wrap(FEEDBACK));
    const result = await getInterviewFeedback("iv-1");
    expect(get).toHaveBeenCalledWith("/interviews/iv-1/feedback");
    expect(result).toEqual(FEEDBACK);
  });

  it("getInterviewFeedback returns null when feedback not found (404)", async () => {
    get.mockRejectedValue(new ApiError("No feedback found", 404, undefined, "FEEDBACK_NOT_FOUND"));
    const result = await getInterviewFeedback("iv-1");
    expect(result).toBeNull();
  });

  it("getInterviewFeedback rethrows unexpected errors", async () => {
    get.mockRejectedValue(new ApiError("Server error", 500));
    await expect(getInterviewFeedback("iv-1")).rejects.toThrow("Server error");
  });

  it("submitInterviewFeedback POSTs to /interviews/{id}/feedback", async () => {
    post.mockResolvedValue(wrap(FEEDBACK));
    const payload = {
      technicalRating: 5,
      domainRating: 4,
      communicationRating: 4,
      recommendation: "STRONG_HIRE",
    };
    const result = await submitInterviewFeedback("iv-1", payload);
    expect(post).toHaveBeenCalledWith("/interviews/iv-1/feedback", payload);
    expect(result).toEqual(FEEDBACK);
  });

  it("updateInterviewFeedback PUTs to /interviews/{id}/feedback", async () => {
    put.mockResolvedValue(wrap(FEEDBACK));
    const payload = {
      technicalRating: 5,
      domainRating: 5,
      communicationRating: 4,
      recommendation: "STRONG_HIRE",
    };
    const result = await updateInterviewFeedback("iv-1", payload);
    expect(put).toHaveBeenCalledWith("/interviews/iv-1/feedback", payload);
    expect(result).toEqual(FEEDBACK);
  });
});
