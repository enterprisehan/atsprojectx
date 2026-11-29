// Interview Service (Java, :8086) — API calls and the mapping between its
// camelCase contract and the shapes the Calendar / Dashboard render.
//
//   GET    /interviews?status&page&size  → { status, message, data: PagedResponse<InterviewResponse> }
//   POST   /interviews                   → 201 { ..., data: InterviewResponse }
//   DELETE /interviews/{id}[?reason=]    → soft cancel; { ..., data: InterviewResponse }
//
// Interview Service owns interview data only. candidateId / jobId are resolved
// by the backend from applicationId and are never sent from here.
import { api, unwrap } from "./api.js";

// Project timezone: the backend reads startDate/startTime as Asia/Kolkata
// wall-clock values, so the UI shows times in the same zone whatever the
// browser's own timezone is.
export const PROJECT_TIME_ZONE = "Asia/Kolkata";

export const INTERVIEW_MODES = [
  ["ONLINE", "Online"],
  ["OFFLINE", "Offline"],
];

export const INTERVIEW_ROUNDS = [
  "Screening", "L1 Interview", "L2 Interview", "Technical", "Managerial", "HR", "Final",
];

const PAGE_SIZE = 100; // Interview Service's maximum page size
const MAX_PAGES = 20;

const PARTS_FORMAT = new Intl.DateTimeFormat("en-CA", {
  timeZone: PROJECT_TIME_ZONE,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});

/**
 * "2026-10-05T10:00:00+05:30" → { date: "2026-10-05", time: "10:00" } in
 * Asia/Kolkata. Returns empty strings for a missing/invalid value.
 */
export function toProjectDateTime(offsetDateTime) {
  const t = offsetDateTime ? new Date(offsetDateTime) : null;
  if (!t || Number.isNaN(t.getTime())) return { date: "", time: "" };
  const p = Object.fromEntries(PARTS_FORMAT.formatToParts(t).map((x) => [x.type, x.value]));
  return { date: `${p.year}-${p.month}-${p.day}`, time: `${p.hour}:${p.minute}` };
}

/** Java InterviewResponse → the event shape Calendar.jsx renders. */
export function mapInterviewToCalendarEvent(iv) {
  const start = toProjectDateTime(iv.scheduledAt);
  const end = toProjectDateTime(iv.endAt);
  const attendeeEmails = (iv.attendees || []).map((a) => a.email).filter(Boolean);
  return {
    id: iv.id,
    subject: iv.subject,
    start_date: start.date,
    start_time: start.time,
    end_date: end.date,
    end_time: end.time,
    attendees: attendeeEmails.join(", "),
    attendee_emails: attendeeEmails,
    join_url: iv.joinUrl || null,
    location: iv.location || null,
    mode: iv.mode,
    round: iv.round,
    status: iv.status,
    instructions: iv.instructions || null,
    candidate_id: iv.candidateId,
    job_id: iv.jobId,
    application_id: iv.applicationId,
    has_feedback: Boolean(iv.hasFeedback),
    feedback_recommendation: iv.feedbackRecommendation || null,
    feedback_submitted_by_user_id: iv.feedbackSubmittedByUserId || null,
  };
}

/** All pages of interviews matching `status` (Interview Service caps a page at 100). */
export async function listInterviews({ status } = {}) {
  const items = [];
  for (let page = 1; page <= MAX_PAGES; page += 1) {
    const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    if (status) params.set("status", status);
    const r = await api.get(`/interviews?${params}`);
    const data = unwrap(r) || {};
    items.push(...(data.items || []));
    if (page >= (data.pages || 0)) break;
  }
  return items;
}

/** Scheduled (not cancelled) interviews, mapped for the Calendar. */
export async function loadCalendarEvents() {
  const items = await listInterviews({ status: "SCHEDULED" });
  return items.map(mapInterviewToCalendarEvent);
}

export class InterviewFormError extends Error {}

const blankToNull = (v) => {
  const s = typeof v === "string" ? v.trim() : v;
  return s === "" || s === undefined ? null : s;
};

/**
 * Builds the exact POST /interviews body. Rejects (rather than drops) a
 * location on an ONLINE interview or a joinUrl on an OFFLINE one — the same
 * rule Interview Service enforces.
 */
export function buildCreateInterviewRequest(form) {
  const applicationId = blankToNull(form.applicationId);
  if (!applicationId) throw new InterviewFormError("Select the application this interview is for.");

  const mode = String(form.mode || "").toUpperCase();
  if (!INTERVIEW_MODES.some(([value]) => value === mode)) {
    throw new InterviewFormError("Choose Online or Offline.");
  }
  const location = blankToNull(form.location);
  const joinUrl = blankToNull(form.joinUrl);
  if (mode === "ONLINE" && location) {
    throw new InterviewFormError("An online interview takes a meeting URL, not a location.");
  }
  if (mode === "OFFLINE" && joinUrl) {
    throw new InterviewFormError("An offline interview takes a location, not a meeting URL.");
  }

  const attendees = String(form.attendees || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);

  const req = {
    applicationId,
    subject: blankToNull(form.subject),
    startDate: blankToNull(form.startDate),
    startTime: blankToNull(form.startTime),
    endDate: blankToNull(form.endDate),
    endTime: blankToNull(form.endTime),
    attendees,
    round: blankToNull(form.round),
    mode,
    location: mode === "OFFLINE" ? location : null,
    joinUrl: mode === "ONLINE" ? joinUrl : null,
    instructions: blankToNull(form.instructions),
  };

  if (form.candidateEmail) req.candidateEmail = form.candidateEmail;
  if (form.candidateName) req.candidateName = form.candidateName;
  if (form.jobTitle) req.jobTitle = form.jobTitle;
  if (form.recruiterEmail) req.recruiterEmail = form.recruiterEmail;
  if (form.hiringManagerEmail) req.hiringManagerEmail = form.hiringManagerEmail;

  return req;
}

export const createInterview = (body) => api.post("/interviews", body).then(unwrap);

/** Reschedule an existing interview — updates time, mode, link/venue, and attendees. */
export function rescheduleInterview(id, body) {
  return api.put(`/interviews/${encodeURIComponent(id)}/reschedule`, body).then(unwrap);
}

/**
 * Builds the exact PUT /interviews/{id}/reschedule body.
 */
export function buildRescheduleInterviewRequest(form) {
  const startDate = blankToNull(form.startDate);
  if (!startDate) throw new InterviewFormError("Choose a start date.");

  const startTime = blankToNull(form.startTime);
  if (!startTime) throw new InterviewFormError("Choose a start time.");

  const endTime = blankToNull(form.endTime);
  if (!endTime) throw new InterviewFormError("Choose an end time.");

  const mode = form.mode ? String(form.mode).toUpperCase() : null;
  if (mode && !INTERVIEW_MODES.some(([value]) => value === mode)) {
    throw new InterviewFormError("Choose Online or Offline.");
  }
  const location = blankToNull(form.location);
  const joinUrl = blankToNull(form.joinUrl);
  if (mode === "ONLINE" && location) {
    throw new InterviewFormError("An online interview takes a meeting URL, not a location.");
  }
  if (mode === "OFFLINE" && joinUrl) {
    throw new InterviewFormError("An offline interview takes a location, not a meeting URL.");
  }

  const attendees = String(form.attendees || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);

  const req = {
    startDate,
    startTime,
    endDate: blankToNull(form.endDate) || startDate,
    endTime,
    mode: mode || undefined,
    location: mode === "OFFLINE" ? location : null,
    joinUrl: mode === "ONLINE" ? joinUrl : null,
    instructions: blankToNull(form.instructions),
    attendees: attendees.length > 0 ? attendees : undefined,
    reason: blankToNull(form.reason),
  };

  if (form.candidateEmail) req.candidateEmail = form.candidateEmail;
  if (form.candidateName) req.candidateName = form.candidateName;
  if (form.jobTitle) req.jobTitle = form.jobTitle;
  if (form.recruiterEmail) req.recruiterEmail = form.recruiterEmail;
  if (form.hiringManagerEmail) req.hiringManagerEmail = form.hiringManagerEmail;

  return req;
}

/** Soft cancel — Interview Service keeps the row with status CANCELLED. */
export function cancelInterview(id, reason) {
  const query = reason && reason.trim() ? `?reason=${encodeURIComponent(reason.trim())}` : "";
  return api.del(`/interviews/${encodeURIComponent(id)}${query}`).then(unwrap);
}

// --- Application picker -----------------------------------------------------

/**
 * The applications a candidate can be interviewed for, labelled for the
 * picker. Uses only existing endpoints: Application Service's
 * GET /applications/by-candidate/{id} and Job Service's GET /jobs/{id} for
 * titles (one call per distinct job of this candidate).
 */
export async function loadApplicationOptions(candidateId) {
  const r = await api.get(`/applications/by-candidate/${encodeURIComponent(candidateId)}`);
  const applications = (unwrap(r) || []).filter((a) => !a.duplicate);
  const jobIds = [...new Set(applications.map((a) => a.jobId).filter(Boolean))];
  const jobs = new Map(
    await Promise.all(
      jobIds.map((id) =>
        api.get(`/jobs/${encodeURIComponent(id)}`)
          .then((job) => [id, unwrap(job) || null])
          .catch(() => [id, null])
      )
    )
  );
  return applications.map((a) => {
    const job = jobs.get(a.jobId);
    return {
      id: a.id,
      jobId: a.jobId,
      status: a.status,
      recruiter: a.recruiter,
      recruiterUserId: a.recruiterUserId,
      jobTitle: job?.title || `Job ${String(a.jobId).slice(0, 8)}`,
      hiringManagerUserId: job?.hiringManagerUserId,
      employmentType: job?.employmentType || undefined,
      department: job?.department || undefined,
    };
  });
}

/**
 * Candidate Portal: fetch all scheduled interviews for an application.
 */
export async function getMyInterviewsForApplication(applicationId) {
  if (!applicationId) return [];
  try {
    const res = await api.get(`/interviews/my-interviews/by-application/${encodeURIComponent(applicationId)}`);
    const data = unwrap(res);
    return Array.isArray(data) ? data : [];
  } catch {
    return [];
  }
}

// --- Dashboard --------------------------------------------------------------

const DAY_MS = 86_400_000;

/**
 * Scheduled interviews starting within [now, now + days), mapped to the
 * Dashboard's { id, start_date, candidate, subject, start_time } shape.
 * Candidate names come from one batched Candidate Service search.
 */
export async function loadUpcomingInterviews({ now = Date.now(), days = 7 } = {}) {
  const until = now + days * DAY_MS;
  const upcoming = (await listInterviews({ status: "SCHEDULED" })).filter((iv) => {
    const t = new Date(iv.scheduledAt).getTime();
    return t >= now && t < until;
  });

  const ids = [...new Set(upcoming.map((iv) => iv.candidateId).filter((id) => id != null))];
  const names = new Map();
  if (ids.length) {
    const r = await api.get(`/candidates/search?ids=${ids.join(",")}&size=${ids.length}&page=1`);
    for (const c of unwrap(r)?.items || []) names.set(c.id, c.name);
  }
  return upcoming.map((iv) => toDashboardInterview(iv, names.get(iv.candidateId)));
}

export function toDashboardInterview(iv, candidateName) {
  const start = toProjectDateTime(iv.scheduledAt);
  return {
    id: iv.id,
    start_date: start.date,
    start_time: start.time,
    candidate: candidateName || `Candidate #${iv.candidateId}`,
    subject: iv.subject,
  };
}

// --- Errors -----------------------------------------------------------------

/** User-facing text for an Interview Service error (never a stack trace). */
export function describeInterviewError(err) {
  if (err instanceof InterviewFormError) return err.message;
  const details = Array.isArray(err?.details) ? err.details.filter(Boolean) : [];
  if (err?.code === "VALIDATION_FAILED" && details.length) return details.join("; ");
  if (err?.code === "STATUS_SYNC_FAILED") {
    return err?.message || "Feedback was saved, but pipeline status synchronization failed. Please retry.";
  }
  if (err?.status === 503 || err?.code === "SERVICE_UNAVAILABLE") {
    return "A dependent service is unavailable. Please try again shortly.";
  }
  if (err?.status === 403 || err?.code === "PERMISSION_DENIED") {
    return err?.message || "You do not have permission to perform this action.";
  }
  return err?.message || "Something went wrong.";
}

// --- Structured Interview Feedback (Scorecards) ---------------------------

export const HIRING_RECOMMENDATIONS = [
  ["STRONG_HIRE", "Strong Hire"],
  ["HIRE", "Hire"],
  ["NO_HIRE", "No Hire"],
];

/**
 * Retrieve saved feedback scorecard for an interview.
 * Returns null if not found (404), rethrows other errors.
 */
export async function getInterviewFeedback(interviewId) {
  if (!interviewId) return null;
  try {
    const res = await api.get(`/interviews/${encodeURIComponent(interviewId)}/feedback`);
    return unwrap(res);
  } catch (err) {
    if (err?.status === 404 || err?.code === "FEEDBACK_NOT_FOUND" || err?.error === "FEEDBACK_NOT_FOUND" || err?.error === "INTERVIEW_NOT_FOUND") {
      return null;
    }
    throw err;
  }
}

/**
 * Submit structured feedback scorecard for an interview.
 */
export function submitInterviewFeedback(interviewId, data) {
  return api.post(`/interviews/${encodeURIComponent(interviewId)}/feedback`, data).then(unwrap);
}

/**
 * Update existing structured feedback scorecard for an interview.
 */
export function updateInterviewFeedback(interviewId, data) {
  return api.put(`/interviews/${encodeURIComponent(interviewId)}/feedback`, data).then(unwrap);
}
