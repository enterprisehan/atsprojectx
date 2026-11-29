import React, { useState, useEffect, useMemo } from "react";
import { useSearchParams } from "react-router-dom";
import {
  Calendar as CalendarIcon,
  Clock,
  MapPin,
  Video,
  X,
  ArrowUpRight,
  User,
  Briefcase,
  Users,
  Copy,
  Check,
  FileText,
  Search,
  ShieldCheck,
  Building2,
  CalendarDays,
  RotateCcw,
  CheckCheck,
  CalendarClock
} from "lucide-react";
import { cancelInterview, describeInterviewError, loadCalendarEvents } from "../lib/interviewApi.js";
import { useAsync } from "../hooks/useAsync.js";
import { useRefresh, EVT } from "../lib/events.js";
import { useAuth } from "../state/AuthContext.jsx";
import { PERM } from "../lib/constants.js";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { fmtDate } from "../lib/format.js";
import { api } from "../lib/api.js";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";
import { ErrorBox, EmptyBox } from "../components/ui/primitives.jsx";
import InterviewScorecardModal from "../modals/InterviewScorecardModal.jsx";
import InterviewRescheduleModal from "../modals/InterviewRescheduleModal.jsx";

function formatRecommendation(rec) {
  if (!rec) return "";
  switch (rec) {
    case "STRONG_HIRE": return "Strong Hire";
    case "HIRE": return "Hire";
    case "NO_HIRE": return "No Hire";
    default: return rec.replace(/_/g, " ");
  }
}

function calculateDuration(startStr, endStr) {
  if (!startStr || !endStr) return null;
  const [sh, sm] = startStr.split(":").map(Number);
  const [eh, em] = endStr.split(":").map(Number);
  if (isNaN(sh) || isNaN(sm) || isNaN(eh) || isNaN(em)) return null;
  const totalMins = eh * 60 + em - (sh * 60 + sm);
  return totalMins > 0 ? `${totalMins} mins` : null;
}

function getWeekdayName(dateStr) {
  if (!dateStr) return "";
  try {
    const d = new Date(dateStr + "T00:00:00");
    if (isNaN(d.getTime())) return "";
    return d.toLocaleDateString("en-US", { weekday: "long" });
  } catch {
    return "";
  }
}

function getMeetingPlatform(url) {
  if (!url) return { name: "Virtual Video Session", tag: "Virtual Call" };
  const lower = url.toLowerCase();
  if (lower.includes("meet.google.com")) {
    return { name: "Google Meet", tag: "Google Meet" };
  }
  if (lower.includes("teams.microsoft.com") || lower.includes("teams.live.com")) {
    return { name: "Microsoft Teams", tag: "MS Teams" };
  }
  if (lower.includes("zoom.us")) {
    return { name: "Zoom Meeting", tag: "Zoom" };
  }
  if (lower.includes("webex.com")) {
    return { name: "Cisco Webex", tag: "Webex" };
  }
  return { name: "Virtual Video Session", tag: "Online Video" };
}

export default function MyInterviews() {
  const [searchParams, setSearchParams] = useSearchParams();
  const auth = useAuth();
  // Rescheduling and cancelling need interview.schedule; a panelist (P1) only gives feedback.
  const canSchedule = auth?.has?.(PERM.IV_SCHED) ?? false;
  const currentUser = auth?.user;
  const currentUserId = currentUser?.id || currentUser?.user_id;
  const { openModal } = useModal();
  const toast = useToast();
  const { data, loading, error, reload } = useAsync(loadCalendarEvents, []);
  useRefresh(EVT.INTERVIEWS, reload);

  const [candidateMap, setCandidateMap] = useState({});
  const [jobMap, setJobMap] = useState({});
  const [searchQuery, setSearchQuery] = useState("");
  const [modeFilter, setModeFilter] = useState("ALL");
  const initialFeedback = (searchParams.get("feedback") || "").toUpperCase() === "PENDING"
    ? "PENDING"
    : (searchParams.get("feedback") || "").toUpperCase() === "DONE"
    ? "DONE"
    : "ALL";
  const [feedbackFilter, setFeedbackFilter] = useState(initialFeedback);
  const [selectedDate, setSelectedDate] = useState("");
  const [copiedId, setCopiedId] = useState(null);

  useEffect(() => {
    const fb = (searchParams.get("feedback") || "").toUpperCase();
    if (fb === "PENDING") {
      setFeedbackFilter("PENDING");
    } else if (fb === "DONE") {
      setFeedbackFilter("DONE");
    } else if (fb === "ALL") {
      setFeedbackFilter("ALL");
    }
  }, [searchParams]);

  // Concurrently fetch candidate names and job titles
  useEffect(() => {
    let live = true;
    Promise.resolve(api.get("/candidates/search?size=200"))
      .then((r) => {
        if (!live || !r) return;
        const list = r?.data?.items || (Array.isArray(r?.data) ? r.data : null) || r?.items || (Array.isArray(r) ? r : []);
        if (Array.isArray(list)) {
          const map = {};
          list.forEach((c) => { if (c?.id) map[c.id] = c; });
          setCandidateMap(map);
        }
      })
      .catch(() => {});

    Promise.resolve(api.get("/jobs?size=200"))
      .then((r) => {
        if (!live || !r) return;
        const list = r?.data?.items || (Array.isArray(r?.data) ? r.data : null) || r?.items || (Array.isArray(r) ? r : []);
        if (Array.isArray(list)) {
          const map = {};
          list.forEach((j) => { if (j?.id) map[j.id] = j; });
          setJobMap(map);
        }
      })
      .catch(() => {});

    return () => { live = false; };
  }, []);

  async function cancel(id) {
    try {
      await cancelInterview(id);
      toast("Interview cancelled");
    } catch (err) {
      toast(describeInterviewError(err), "err");
    }
    reload();
  }

  const handleCopy = (id, url) => {
    if (navigator?.clipboard?.writeText) {
      navigator.clipboard.writeText(url);
      setCopiedId(id);
      setTimeout(() => setCopiedId(null), 2000);
    }
  };

  const rawList = Array.isArray(data) ? data : [];

  // Filter list to only interviews where current user is attendee or assigned
  const myAssignedList = useMemo(() => {
    if (!currentUser) return rawList;
    const myEmail = (currentUser.email || "").toLowerCase();
    const myUsername = (currentUser.username || "").toLowerCase();
    const myName = (currentUser.name || "").toLowerCase();
    const myId = currentUser.id || currentUser.user_id;

    return rawList.filter((iv) => {
      const cand = candidateMap[iv.candidate_id];
      const job = jobMap[iv.job_id];

      const attendeesLower = (iv.attendees || "").toLowerCase();
      const attendeeEmailsLower = (iv.attendee_emails || []).map((e) => e.toLowerCase());

      const isAttendee = Boolean(
        (myEmail && (attendeesLower.includes(myEmail) || attendeeEmailsLower.includes(myEmail))) ||
        (myUsername && attendeesLower.includes(myUsername))
      );

      const candRecruiter = (cand?.recruiter || "").toLowerCase();
      const candManager = (cand?.management || "").toLowerCase();

      const isCandRecruiter = Boolean(
        (myUsername && candRecruiter === myUsername) ||
        (myEmail && candRecruiter === myEmail) ||
        (myName && candRecruiter === myName)
      );
      const isCandManager = Boolean(
        (myUsername && candManager === myUsername) ||
        (myEmail && candManager === myEmail) ||
        (myName && candManager === myName)
      );
      const isJobHm = Boolean(myId && job?.hiringManagerUserId === myId);
      const isJobRec = Boolean(
        myId &&
        Array.isArray(job?.recruiters) &&
        job.recruiters.some((r) => (r.recruiterUserId ?? r.id ?? r) === myId)
      );

      return isAttendee || isCandRecruiter || isCandManager || isJobHm || isJobRec;
    });
  }, [rawList, currentUser, candidateMap, jobMap]);

  // Filtered interviews list with search and filters applied
  const filteredList = useMemo(() => {
    return myAssignedList.filter((iv) => {
      if (modeFilter !== "ALL" && iv.mode !== modeFilter) return false;
      if (selectedDate && iv.start_date !== selectedDate) return false;
      if (feedbackFilter === "DONE" && !iv.has_feedback) return false;
      if (feedbackFilter === "PENDING" && iv.has_feedback) return false;

      if (!searchQuery.trim()) return true;

      const cand = candidateMap[iv.candidate_id];
      const job = jobMap[iv.job_id];
      const q = searchQuery.toLowerCase();

      const matchSubject = (iv.subject || "").toLowerCase().includes(q);
      const matchRound = (iv.round || "").toLowerCase().includes(q);
      const matchLocation = (iv.location || "").toLowerCase().includes(q);
      const matchAttendees = (iv.attendees || "").toLowerCase().includes(q);
      const matchCandId = iv.candidate_id ? String(iv.candidate_id).includes(q) : false;
      const matchCandName = (cand?.name || "").toLowerCase().includes(q);
      const matchCandEmail = (cand?.email || "").toLowerCase().includes(q);
      const matchJobTitle = (job?.title || "").toLowerCase().includes(q);
      const matchJobCode = (job?.code || "").toLowerCase().includes(q);

      return (
        matchSubject ||
        matchRound ||
        matchLocation ||
        matchAttendees ||
        matchCandId ||
        matchCandName ||
        matchCandEmail ||
        matchJobTitle ||
        matchJobCode
      );
    });
  }, [myAssignedList, modeFilter, feedbackFilter, selectedDate, searchQuery, candidateMap, jobMap]);

  // Aggregate stats
  const totalCount = myAssignedList.length;
  const onlineCount = myAssignedList.filter((iv) => iv.mode === "ONLINE").length;
  const offlineCount = myAssignedList.filter((iv) => iv.mode === "OFFLINE").length;
  const feedbackDoneCount = myAssignedList.filter((iv) => iv.has_feedback).length;
  const feedbackPendingCount = myAssignedList.filter((iv) => !iv.has_feedback).length;

  const isInterviewExpired = (iv) =>
    Boolean(iv.has_feedback || iv.status === "COMPLETED" || iv.status === "CANCELLED");

  // Separate active and expired interviews, grouped by date
  const { activeGroups, expiredGroups, activeCount, expiredCount } = useMemo(() => {
    const activeMap = {};
    const expiredMap = {};
    let aCount = 0;
    let eCount = 0;

    filteredList.forEach((r) => {
      const dateKey = r.start_date || "Undated";
      if (isInterviewExpired(r)) {
        (expiredMap[dateKey] = expiredMap[dateKey] || []).push(r);
        eCount++;
      } else {
        (activeMap[dateKey] = activeMap[dateKey] || []).push(r);
        aCount++;
      }
    });

    Object.keys(activeMap).forEach((d) => {
      activeMap[d].sort((a, b) => (a.start_time || "").localeCompare(b.start_time || ""));
    });
    Object.keys(expiredMap).forEach((d) => {
      expiredMap[d].sort((a, b) => (a.start_time || "").localeCompare(b.start_time || ""));
    });

    return {
      activeGroups: activeMap,
      expiredGroups: expiredMap,
      activeCount: aCount,
      expiredCount: eCount,
    };
  }, [filteredList]);

  const activeDates = useMemo(() => Object.keys(activeGroups).sort(), [activeGroups]);
  const expiredDates = useMemo(() => Object.keys(expiredGroups).sort(), [expiredGroups]);

  if (loading) {
    return (
      <div className="space-y-6">
        <div className="flex items-center justify-between">
          <div className="space-y-1">
            <h1 className="text-xl font-bold text-text tracking-tight">My Interviews</h1>
            <p className="text-xs text-text-faint">Loading your scheduled sessions...</p>
          </div>
        </div>
        <CardSkeleton n={3} />
      </div>
    );
  }

  if (error) {
    return (
      <div className="space-y-6">
        <h1 className="text-xl font-bold text-text tracking-tight">My Interviews</h1>
        <ErrorBox msg={describeInterviewError(error)} />
      </div>
    );
  }

  return (
    <div className="space-y-6">
      {/* Header Banner */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 pb-2 border-b border-border">
        <div className="space-y-1">
          <div className="flex items-center gap-2.5">
            <h1 className="text-xl font-bold text-text tracking-tight">My Interviews</h1>
            <span className="inline-flex items-center px-2 py-0.5 rounded-full text-xs font-semibold bg-primary/10 text-indigo-700 border border-primary/20">
              {totalCount} {totalCount === 1 ? "Session" : "Sessions"}
            </span>
          </div>
          <p className="text-xs text-text-faint">
            Interview sessions where you are assigned as an interviewer panelist or attendee.
          </p>
        </div>
      </div>

      {/* Metrics Row */}
      {totalCount > 0 && (
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <div className="rounded-xl border border-border bg-surface p-4 shadow-xs">
            <div className="flex items-center justify-between">
              <div>
                <p className="text-xs font-medium text-text-faint">Assigned Interviews</p>
                <p className="text-2xl font-bold text-text tracking-tight mt-0.5">{totalCount}</p>
              </div>
              <div className="w-10 h-10 rounded-xl bg-primary/10 text-indigo-600 flex items-center justify-center">
                <CalendarDays className="w-5 h-5" />
              </div>
            </div>
          </div>

          <div className="rounded-xl border border-border bg-surface p-4 shadow-xs">
            <div className="flex items-center justify-between">
              <div>
                <p className="text-xs font-medium text-text-faint">Online Calls</p>
                <p className="text-2xl font-bold text-text tracking-tight mt-0.5">{onlineCount}</p>
              </div>
              <div className="w-10 h-10 rounded-xl bg-emerald-50 text-emerald-600 flex items-center justify-center">
                <Video className="w-5 h-5" />
              </div>
            </div>
          </div>

          <div className="rounded-xl border border-border bg-surface p-4 shadow-xs">
            <div className="flex items-center justify-between">
              <div>
                <p className="text-xs font-medium text-text-faint">In-Person Meetings</p>
                <p className="text-2xl font-bold text-text tracking-tight mt-0.5">{offlineCount}</p>
              </div>
              <div className="w-10 h-10 rounded-xl bg-surface-2 text-text-muted flex items-center justify-center">
                <Building2 className="w-5 h-5" />
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Search & Filter Toolbar */}
      {totalCount > 0 && (
        <div className="flex flex-col md:flex-row items-stretch md:items-center justify-between gap-3 p-2.5 rounded-xl border border-border bg-surface-2/60">
          {/* Search */}
          <div className="relative flex-1 min-w-[280px]">
            <div className="absolute inset-y-0 left-0 pl-3 flex items-center pointer-events-none">
              <Search className="w-4 h-4 text-text-faint" />
            </div>
            <input
              type="text"
              placeholder="Search candidate, job title, subject, round..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full h-9 pl-9 pr-8 rounded-lg text-xs bg-surface border border-border text-text placeholder:text-text-faint hover:border-border-strong focus:outline-none focus:ring-1.5 focus:ring-indigo-500 focus:border-indigo-500 shadow-2xs transition-all"
            />
            {searchQuery && (
              <button
                type="button"
                onClick={() => setSearchQuery("")}
                className="absolute inset-y-0 right-0 pr-2.5 flex items-center text-text-faint hover:text-text-muted cursor-pointer"
                title="Clear search"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            )}
          </div>

          {/* Filters */}
          <div className="flex flex-wrap items-center gap-2.5 shrink-0">
            {/* Date Filter */}
            <div className="flex items-center gap-1.5">
              <input
                type="date"
                value={selectedDate}
                onChange={(e) => setSelectedDate(e.target.value)}
                className="h-9 px-3 rounded-lg bg-surface border border-border text-xs text-text-muted font-medium hover:border-border-strong focus:outline-none focus:ring-1.5 focus:ring-indigo-500 focus:border-indigo-500 shadow-2xs transition-all cursor-pointer"
                title="Filter by date"
                aria-label="Filter by date"
              />
              {selectedDate && (
                <button
                  type="button"
                  onClick={() => setSelectedDate("")}
                  className="h-9 px-2 rounded-lg bg-surface border border-border text-xs font-medium text-text-muted hover:text-text hover:bg-surface-2 flex items-center gap-1 shadow-2xs transition-colors cursor-pointer"
                  title="Clear date filter"
                >
                  <X className="w-3.5 h-3.5" />
                  <span className="text-[11px]">Clear</span>
                </button>
              )}
            </div>

            {/* Mode Selector */}
            <div className="inline-flex items-center h-9 p-1 rounded-lg border border-border bg-surface-2/50 shadow-2xs">
              <button
                type="button"
                onClick={() => setModeFilter("ALL")}
                className={`h-7 px-3 rounded-md text-xs font-medium transition-all cursor-pointer flex items-center ${
                  modeFilter === "ALL"
                    ? "bg-surface text-text shadow-xs font-semibold"
                    : "text-text-muted hover:text-text"
                }`}
              >
                All Modes
              </button>
              <button
                type="button"
                onClick={() => setModeFilter("ONLINE")}
                className={`h-7 px-3 rounded-md text-xs font-medium transition-all cursor-pointer flex items-center ${
                  modeFilter === "ONLINE"
                    ? "bg-surface text-text shadow-xs font-semibold"
                    : "text-text-muted hover:text-text"
                }`}
              >
                Online
              </button>
              <button
                type="button"
                onClick={() => setModeFilter("OFFLINE")}
                className={`h-7 px-3 rounded-md text-xs font-medium transition-all cursor-pointer flex items-center ${
                  modeFilter === "OFFLINE"
                    ? "bg-surface text-text shadow-xs font-semibold"
                    : "text-text-muted hover:text-text"
                }`}
              >
                In-Person
              </button>
            </div>

            {/* Feedback Done / Pending Filter */}
            <div className="inline-flex items-center h-9 p-1 rounded-lg border border-border bg-surface-2/50 shadow-2xs">
              <button
                type="button"
                onClick={() => {
                  setFeedbackFilter("ALL");
                  if (searchParams.get("feedback")) {
                    const next = new URLSearchParams(searchParams);
                    next.delete("feedback");
                    setSearchParams(next);
                  }
                }}
                className={`h-7 px-2.5 rounded-md text-xs font-medium transition-all cursor-pointer flex items-center ${
                  feedbackFilter === "ALL"
                    ? "bg-surface text-text shadow-xs font-semibold"
                    : "text-text-muted hover:text-text"
                }`}
              >
                All Feedback
              </button>
              <button
                type="button"
                onClick={() => {
                  setFeedbackFilter("DONE");
                  const next = new URLSearchParams(searchParams);
                  next.set("feedback", "done");
                  setSearchParams(next);
                }}
                className={`h-7 px-2.5 rounded-md text-xs font-medium transition-all cursor-pointer flex items-center gap-1.5 ${
                  feedbackFilter === "DONE"
                    ? "bg-emerald-600 text-white shadow-xs font-semibold"
                    : "text-text-muted hover:text-emerald-700 hover:bg-emerald-50/50"
                }`}
                title="Show interviews where scorecard feedback is completed (sent or received)"
              >
                <Check className={`w-3.5 h-3.5 ${feedbackFilter === "DONE" ? "text-white" : "text-emerald-600"}`} />
                <span>Feedback Done</span>
              </button>
              <button
                type="button"
                onClick={() => {
                  setFeedbackFilter("PENDING");
                  const next = new URLSearchParams(searchParams);
                  next.set("feedback", "pending");
                  setSearchParams(next);
                }}
                className={`h-7 px-2.5 rounded-md text-xs font-medium transition-all cursor-pointer flex items-center gap-1.5 ${
                  feedbackFilter === "PENDING"
                    ? "bg-amber-500 text-white shadow-xs font-semibold"
                    : "text-text-muted hover:text-amber-700 hover:bg-amber-50/50"
                }`}
                title="Show interviews awaiting scorecard submission"
              >
                <Clock className={`w-3.5 h-3.5 ${feedbackFilter === "PENDING" ? "text-white" : "text-amber-500"}`} />
                <span>Pending</span>
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Main Content Area */}
      {!totalCount ? (
        <EmptyBox ico="◷" msg="You do not have any interviews assigned to you yet." />
      ) : !filteredList.length ? (
        <div className="p-8 text-center rounded-2xl border border-dashed border-border bg-surface space-y-3">
          <CalendarIcon className="w-8 h-8 text-text-faint mx-auto" />
          <p className="text-sm font-semibold text-text">No interviews match the selected filters.</p>
          <p className="text-xs text-text-faint">
            {selectedDate
              ? `No sessions scheduled for ${fmtDate(selectedDate)}.`
              : "Try adjusting your search query, mode, or feedback filter."}
          </p>
          {(selectedDate || searchQuery || modeFilter !== "ALL" || feedbackFilter !== "ALL") && (
            <button
              type="button"
              onClick={() => {
                setSelectedDate("");
                setSearchQuery("");
                setModeFilter("ALL");
                setFeedbackFilter("ALL");
                if (searchParams.get("feedback")) {
                  const next = new URLSearchParams(searchParams);
                  next.delete("feedback");
                  setSearchParams(next);
                }
              }}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold bg-surface-2 hover:bg-surface-2 text-text transition-all cursor-pointer"
            >
              <RotateCcw className="w-3.5 h-3.5" />
              <span>Reset Filters</span>
            </button>
          )}
        </div>
      ) : (
        <div className="space-y-6">
          {(() => {
            const renderDayGroup = (date, dayItems = [], keyPrefix = "") => {
              const weekday = getWeekdayName(date);

              return (
                <div key={`${keyPrefix}${date}`} className="space-y-3">
                  {/* Timeline Date Header */}
                  <div className="flex items-center justify-between pb-2 border-b border-border">
                    <div className="flex items-center gap-2">
                      <CalendarIcon className="w-4 h-4 text-text-faint" />
                      <span className="text-sm font-bold text-text tracking-tight">
                        {fmtDate(date)}
                      </span>
                      {weekday && (
                        <span className="text-xs font-medium text-text-faint">
                          · {weekday}
                        </span>
                      )}
                    </div>
                    <span className="text-xs font-medium text-text-faint">
                      {dayItems.length} {dayItems.length === 1 ? "Session" : "Sessions"}
                    </span>
                  </div>

                  {/* Interview Cards */}
                  <div className="space-y-3">
                    {dayItems.map((iv) => {
                      const duration = calculateDuration(iv.start_time, iv.end_time);
                      const cand = candidateMap[iv.candidate_id];
                      const job = jobMap[iv.job_id];
                      const provider = getMeetingPlatform(iv.join_url);
                      const isCopied = copiedId === iv.id;
                      const isFeedbackDone = !!iv.has_feedback;
                      const isSender = isFeedbackDone && currentUserId && String(iv.feedback_submitted_by_user_id) === String(currentUserId);

                      return (
                        <div
                          key={iv.id}
                          className={`rounded-xl border transition-all p-4 sm:p-5 space-y-3.5 ${
                            isFeedbackDone
                              ? "border-border bg-surface-2/40 border-l-4 border-l-border-strong hover:border-border-strong hover:shadow-xs"
                              : "border-border bg-surface hover:border-border-strong hover:shadow-sm"
                          }`}
                        >
                          {/* Card Header: Subject, Badges & Time */}
                          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
                            <div className="space-y-1">
                              <div className="flex flex-wrap items-center gap-2">
                                <h3 className="text-sm font-bold text-text tracking-tight">
                                  {iv.subject}
                                </h3>
                                {iv.round && (
                                  <span className="inline-flex items-center px-2 py-0.5 rounded-md text-xs font-medium bg-surface-2 text-text-muted border border-border">
                                    {iv.round}
                                  </span>
                                )}
                                {isFeedbackDone ? (
                                  <>
                                    {isSender ? (
                                      <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-semibold bg-emerald-100/80 text-emerald-800 border border-emerald-300">
                                        <Check className="w-3.5 h-3.5 text-emerald-600" />
                                        <span>Feedback Sent</span>
                                        {iv.feedback_recommendation && (
                                          <span className="font-medium text-emerald-700">· {formatRecommendation(iv.feedback_recommendation)}</span>
                                        )}
                                      </span>
                                    ) : (
                                      <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-semibold bg-blue-100/80 text-blue-800 border border-blue-300">
                                        <CheckCheck className="w-3.5 h-3.5 text-blue-600" />
                                        <span>Feedback Received</span>
                                        {iv.feedback_recommendation && (
                                          <span className="font-medium text-blue-700">· {formatRecommendation(iv.feedback_recommendation)}</span>
                                        )}
                                      </span>
                                    )}
                                    <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-xs font-semibold bg-surface-2 text-text-muted border border-border-strong">
                                      <Clock className="w-3 h-3 text-text-faint" />
                                      <span>Expired</span>
                                    </span>
                                  </>
                                ) : (
                                  <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-medium bg-amber-50 text-amber-700 border border-amber-200">
                                    <Clock className="w-3 h-3 text-amber-500" />
                                    <span>Pending Feedback</span>
                                  </span>
                                )}
                                <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-xs font-medium bg-surface-2 text-text-muted border border-border">
                                  {iv.mode === "ONLINE" ? (
                                    <>
                                      <Video className="w-3 h-3 text-text-faint" />
                                      {provider.tag}
                                    </>
                                  ) : (
                                    <>
                                      <MapPin className="w-3 h-3 text-text-faint" />
                                      In-Person
                                    </>
                                  )}
                                </span>
                              </div>
                            </div>

                            {/* Time Pill */}
                            <div className="flex items-center gap-2 px-3 py-1.5 rounded-lg bg-surface-2 border border-border text-xs font-medium text-text shrink-0 self-start sm:self-center">
                              <Clock className="w-3.5 h-3.5 text-text-faint" />
                              <span className="font-semibold">
                                {(iv.start_time || "").slice(0, 5)}–{(iv.end_time || "").slice(0, 5)}
                              </span>
                              {duration && (
                                <span className="text-text-faint text-[11px]">({duration})</span>
                              )}
                            </div>
                          </div>

                          {/* Inline Metadata Row with Candidate Name & Job Title */}
                          <div className="flex flex-wrap items-center gap-x-5 gap-y-1.5 text-xs text-text-muted pt-0.5">
                            {(cand || iv.candidate_id) && (
                              <div className="inline-flex items-center gap-1.5 font-medium text-text">
                                <User className="w-3.5 h-3.5 text-indigo-600 shrink-0" />
                                <span>
                                  {cand?.name ? (
                                    <span className="font-bold text-text">{cand.name}</span>
                                  ) : (
                                    `Candidate #${iv.candidate_id}`
                                  )}
                                </span>
                              </div>
                            )}

                            {(job || iv.job_id) && (
                              <div className="inline-flex items-center gap-1.5 text-text-muted">
                                <Briefcase className="w-3.5 h-3.5 text-text-faint shrink-0" />
                                <span>
                                  {job?.title ? (
                                    <>
                                      <span className="font-medium text-text">{job.title}</span>
                                      {job.code && (
                                        <span className="text-text-faint font-normal ml-1">
                                          ({job.code})
                                        </span>
                                      )}
                                    </>
                                  ) : (
                                    `Req #${String(iv.job_id).slice(0, 8)}`
                                  )}
                                </span>
                              </div>
                            )}

                            {iv.attendees && (
                              <div className="inline-flex items-center gap-1.5 text-text-muted">
                                <Users className="w-3.5 h-3.5 text-text-faint shrink-0" />
                                <span>{iv.attendees}</span>
                              </div>
                            )}

                            {iv.mode === "OFFLINE" && iv.location && (
                              <div className="inline-flex items-center gap-1.5 text-text-muted font-medium">
                                <MapPin className="w-3.5 h-3.5 text-text-faint shrink-0" />
                                <span>{iv.location}</span>
                              </div>
                            )}
                          </div>

                          {/* Preparation Notes */}
                          {iv.instructions && (
                            <div className="flex items-start gap-2 p-2.5 rounded-lg bg-surface-2 border border-border text-xs text-text-muted">
                              <FileText className="w-3.5 h-3.5 text-text-faint shrink-0 mt-0.5" />
                              <span className="leading-relaxed">{iv.instructions}</span>
                            </div>
                          )}

                          {/* Card Footer: Actions */}
                          <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-border">
                            {iv.join_url ? (
                              <div className="flex items-center gap-2 min-w-0 max-w-md">
                                <div
                                  className={`flex items-center gap-1.5 px-2.5 py-1 rounded-md text-[11px] font-mono truncate border ${
                                    isFeedbackDone
                                      ? "bg-surface-2/70 text-text-faint border-border line-through select-none"
                                      : "bg-surface-2 text-text-muted border-border"
                                  }`}
                                  title={isFeedbackDone ? "Meeting link expired after feedback completion" : iv.join_url}
                                >
                                  <ShieldCheck className="w-3.5 h-3.5 text-text-faint shrink-0" />
                                  <span className="truncate">{iv.join_url}</span>
                                </div>
                                {isFeedbackDone ? (
                                  <span className="inline-flex items-center px-2 py-0.5 rounded text-[11px] font-medium text-text-faint bg-surface-2 border border-border shrink-0 select-none">
                                    Expired
                                  </span>
                                ) : (
                                  <button
                                    type="button"
                                    onClick={() => handleCopy(iv.id, iv.join_url)}
                                    className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-md text-xs font-medium border transition-all cursor-pointer shrink-0 ${
                                      isCopied
                                        ? "bg-primary text-white border-primary"
                                        : "bg-surface text-text-muted border-border hover:bg-surface-2"
                                    }`}
                                  >
                                    {isCopied ? (
                                      <>
                                        <Check className="w-3 h-3 text-emerald-400" />
                                        <span>Copied</span>
                                      </>
                                    ) : (
                                      <>
                                        <Copy className="w-3 h-3 text-text-faint" />
                                        <span>Copy</span>
                                      </>
                                    )}
                                  </button>
                                )}
                              </div>
                            ) : (
                              <div />
                            )}

                            <div className="flex items-center gap-2 shrink-0">
                              <button
                                type="button"
                                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold border transition-all shrink-0 cursor-pointer ${
                                  isFeedbackDone
                                    ? isSender
                                      ? "text-emerald-700 bg-emerald-50 hover:bg-emerald-100 border-emerald-200 shadow-xs"
                                      : "text-blue-700 bg-blue-50 hover:bg-blue-100 border-blue-200 shadow-xs"
                                    : "text-text-muted bg-surface-2 hover:bg-surface-2 border-border"
                                }`}
                                title={
                                  isFeedbackDone
                                    ? isSender
                                      ? "Edit submitted scorecard"
                                      : "View submitted scorecard"
                                    : "Submit scorecard & feedback"
                                }
                                onClick={() => openModal((close) => <InterviewScorecardModal interview={iv} onClose={close} />)}
                              >
                                <FileText className={`w-3.5 h-3.5 ${isFeedbackDone ? (isSender ? "text-emerald-600" : "text-blue-600") : "text-text-faint"}`} />
                                <span>
                                  {isFeedbackDone
                                    ? isSender
                                      ? "Edit Scorecard"
                                      : "View Scorecard"
                                    : "Scorecard"}
                                </span>
                              </button>

                              {!isFeedbackDone && iv.join_url && (
                                <a
                                  style={{ color: "#ffffff" }}
                                  className="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg text-xs font-semibold !text-white text-white bg-indigo-600 hover:bg-indigo-700 shadow-xs transition-all cursor-pointer"
                                  href={iv.join_url}
                                  target="_blank"
                                  rel="noreferrer"
                                >
                                  <Video className="w-3.5 h-3.5 !text-white text-white shrink-0" style={{ color: "#ffffff" }} />
                                  <span className="!text-white text-white font-semibold" style={{ color: "#ffffff" }}>Join Call</span>
                                  <ArrowUpRight className="w-3 h-3 !text-white text-white opacity-80 shrink-0" style={{ color: "#ffffff" }} />
                                </a>
                              )}

                              {isFeedbackDone && (
                                <span
                                  className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium text-text-faint bg-surface-2 border border-border select-none cursor-not-allowed"
                                  title="Interview completed and call link expired"
                                >
                                  <Video className="w-3.5 h-3.5 text-text-faint shrink-0" />
                                  <span>Call Expired</span>
                                </span>
                              )}

                              {!isFeedbackDone && canSchedule && (
                                <button
                                  className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg text-xs font-medium text-text-muted hover:text-indigo-600 hover:bg-primary/10 border border-border transition-all shrink-0 cursor-pointer"
                                  title="Reschedule interview"
                                  onClick={() =>
                                    openModal((close) => (
                                      <InterviewRescheduleModal
                                        interview={iv}
                                        candidate={cand}
                                        job={job}
                                        onClose={close}
                                        onSuccess={reload}
                                      />
                                    ))
                                  }
                                >
                                  <CalendarClock className="w-3.5 h-3.5 text-text-faint" />
                                  <span>Reschedule</span>
                                </button>
                              )}

                              {!isFeedbackDone && canSchedule && (
                                <button
                                  className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg text-xs font-medium text-text-faint hover:text-red-600 hover:bg-red-50 border border-border transition-all shrink-0 cursor-pointer"
                                  title="Cancel interview"
                                  onClick={() => cancel(iv.id)}
                                >
                                  <X className="w-3.5 h-3.5" />
                                  <span>Cancel</span>
                                </button>
                              )}
                            </div>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                </div>
              );
            };

            return (
              <>
                {activeDates.map((date) => renderDayGroup(date, activeGroups[date], "active-"))}
                {expiredDates.length > 0 && (
                  <div className="space-y-6 pt-2">
                    {activeDates.length > 0 && (
                      <div className="flex items-center gap-3 pt-4 border-t border-border">
                        <div className="flex items-center gap-2">
                          <Clock className="w-4 h-4 text-text-faint" />
                          <h2 className="text-xs font-bold uppercase tracking-wider text-text-faint">
                            Past &amp; Expired Interviews
                          </h2>
                        </div>
                        <span className="px-2 py-0.5 rounded-full text-[11px] font-semibold bg-surface-2 text-text-muted border border-border">
                          {expiredCount} {expiredCount === 1 ? "Session" : "Sessions"}
                        </span>
                      </div>
                    )}
                    {expiredDates.map((date) => renderDayGroup(date, expiredGroups[date], "expired-"))}
                  </div>
                )}
              </>
            );
          })()}
        </div>
      )}
    </div>
  );
}
