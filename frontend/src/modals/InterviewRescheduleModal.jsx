import React, { useEffect, useRef, useState } from "react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import {
  INTERVIEW_MODES,
  buildRescheduleInterviewRequest,
  rescheduleInterview,
  describeInterviewError,
} from "../lib/interviewApi.js";
import { Modal } from "../components/ui/Modal.jsx";
import { Field, SubmitButton } from "../components/ui/form.jsx";
import { Calendar, Clock, Video, MapPin, Users, AlertCircle, Sparkles } from "lucide-react";
import { fmtDate } from "../lib/format.js";

export default function InterviewRescheduleModal({ interview, candidate, job, onClose, onSuccess }) {
  const toast = useToast();

  const [startDate, setStartDate] = useState(interview?.start_date || "");
  const [startTime, setStartTime] = useState(interview?.start_time || "");
  const [endTime, setEndTime] = useState(interview?.end_time || "");
  const [mode, setMode] = useState(interview?.mode || "ONLINE");
  const [location, setLocation] = useState(interview?.location || "");
  const [joinUrl, setJoinUrl] = useState(interview?.join_url || "");
  const [instructions, setInstructions] = useState(interview?.instructions || "");
  const [reason, setReason] = useState("");
  const [loading, setLoading] = useState(false);

  // Attendees multi-select
  const [staffOptions, setStaffOptions] = useState([]);
  const [selectedAttendees, setSelectedAttendees] = useState(
    Array.isArray(interview?.attendee_emails) ? interview.attendee_emails : []
  );
  const [attendeeSearch, setAttendeeSearch] = useState("");
  const [attendeeOpen, setAttendeeOpen] = useState(false);
  const dropdownRef = useRef(null);

  useEffect(() => {
    const extractList = (res) => (res?.data?.options ?? res?.data ?? res?.options ?? []);
    api.get("/users/attendee-options")
      .then((res) => {
        const list = extractList(res);
        if (list.length > 0) {
          const seen = new Set();
          setStaffOptions(list.filter((u) => {
            if (!u.email || seen.has(u.email)) return false;
            seen.add(u.email);
            return true;
          }));
        } else {
          return Promise.reject();
        }
      })
      .catch(() => {
        Promise.all([
          api.get("/users/recruiter-options").catch(() => ({})),
          api.get("/users/hiring-manager-options").catch(() => ({})),
        ]).then(([recRes, hmRes]) => {
          const seen = new Set();
          const merged = [...extractList(recRes), ...extractList(hmRes)].filter((u) => {
            if (!u.email || seen.has(u.email)) return false;
            seen.add(u.email);
            return true;
          });
          setStaffOptions(merged);
        });
      });
  }, []);

  // Close dropdown on outside click
  useEffect(() => {
    if (!attendeeOpen) return undefined;
    const handler = (e) => {
      if (dropdownRef.current && !dropdownRef.current.contains(e.target)) {
        setAttendeeOpen(false);
      }
    };
    document.addEventListener("mousedown", handler);
    return () => document.removeEventListener("mousedown", handler);
  }, [attendeeOpen]);

  const toggleAttendee = (email) => {
    setSelectedAttendees((prev) =>
      prev.includes(email) ? prev.filter((e) => e !== email) : [...prev, email]
    );
  };

  const targetDepartment = candidate?.department || job?.department || null;
  const filteredOptions = staffOptions.filter((u) => {
    if (targetDepartment) {
      const uDept = (u.department || "").trim().toLowerCase();
      const tDept = targetDepartment.trim().toLowerCase();
      if (uDept && uDept !== tDept) {
        return false;
      }
    }
    const q = attendeeSearch.toLowerCase().trim();
    if (!q) return true;
    return (
      (u.name || "").toLowerCase().includes(q) ||
      (u.email || "").toLowerCase().includes(q) ||
      (u.department || "").toLowerCase().includes(q)
    );
  });

  async function onSubmit(e) {
    e.preventDefault();
    let body;
    try {
      body = buildRescheduleInterviewRequest({
        startDate,
        startTime,
        endTime,
        mode,
        location: mode === "OFFLINE" ? location : null,
        joinUrl: mode === "ONLINE" ? joinUrl : null,
        attendees: selectedAttendees.join(","),
        instructions,
        reason,
        candidateEmail: candidate?.email || null,
        candidateName: candidate?.name || null,
        jobTitle: job?.title || interview?.subject || null,
      });
    } catch (err) {
      toast(describeInterviewError(err), "err");
      return;
    }

    setLoading(true);
    try {
      await rescheduleInterview(interview.id, body);
      toast("Interview rescheduled successfully");
      emit(EVT.INTERVIEWS);
      emit(EVT.CANDIDATES);
      if (onSuccess) onSuccess();
      onClose();
    } catch (err) {
      toast(describeInterviewError(err), "err");
      setLoading(false);
    }
  }

  return (
    <Modal
      title="Reschedule Interview"
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>
            Cancel
          </button>
          <SubmitButton loading={loading}>Reschedule Interview</SubmitButton>
        </>
      }
    >
      {/* Current schedule banner */}
      <div className="p-3.5 rounded-xl bg-surface-2 border border-border space-y-2 mb-4">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <span className="text-xs font-bold text-text tracking-tight">
              {interview?.subject || "Interview Session"}
            </span>
            {interview?.round && (
              <span className="px-2 py-0.5 rounded text-[11px] font-semibold bg-indigo-50 text-indigo-700 border border-indigo-200">
                {interview.round}
              </span>
            )}
          </div>
          <span className="text-[11px] font-medium text-text-faint">
            {candidate?.name ? `${candidate.name}` : ""}
            {job?.title ? ` · ${job.title}` : ""}
          </span>
        </div>
        <div className="flex items-center gap-3 text-xs text-text-muted">
          <span className="inline-flex items-center gap-1">
            <Calendar className="w-3.5 h-3.5 text-text-faint" />
            Current: {interview?.start_date ? fmtDate(interview.start_date) : "Undated"}
          </span>
          <span className="inline-flex items-center gap-1">
            <Clock className="w-3.5 h-3.5 text-text-faint" />
            {interview?.start_time || "--:--"} – {interview?.end_time || "--:--"}
          </span>
        </div>
      </div>

      {/* New Date & Time */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
        <div className="field">
          <label htmlFor="resched-start-date">New Date *</label>
          <input
            id="resched-start-date"
            type="date"
            value={startDate}
            onChange={(e) => setStartDate(e.target.value)}
            required
            className="w-full"
          />
        </div>
        <div className="field">
          <label htmlFor="resched-start-time">Start Time *</label>
          <input
            id="resched-start-time"
            type="time"
            value={startTime}
            onChange={(e) => setStartTime(e.target.value)}
            required
            className="w-full"
          />
        </div>
        <div className="field">
          <label htmlFor="resched-end-time">End Time *</label>
          <input
            id="resched-end-time"
            type="time"
            value={endTime}
            onChange={(e) => setEndTime(e.target.value)}
            required
            className="w-full"
          />
        </div>
      </div>

      {/* Mode selection */}
      <div className="field">
        <label>Interview Mode *</label>
        <div className="flex items-center gap-3 mt-1">
          {INTERVIEW_MODES.map(([val, label]) => (
            <label
              key={val}
              className={`flex items-center gap-2 px-3 py-2 rounded-lg border text-xs font-semibold cursor-pointer transition-all ${
                mode === val
                  ? "border-indigo-600 bg-indigo-50/50 text-indigo-700"
                  : "border-border bg-surface text-text-muted hover:border-border-strong"
              }`}
            >
              <input
                type="radio"
                name="mode"
                value={val}
                checked={mode === val}
                onChange={() => setMode(val)}
                className="sr-only"
              />
              {val === "ONLINE" ? <Video className="w-3.5 h-3.5" /> : <MapPin className="w-3.5 h-3.5" />}
              <span>{label}</span>
            </label>
          ))}
        </div>
      </div>

      {/* Join URL or Location */}
      {mode === "ONLINE" ? (
        <div className="field">
          <label htmlFor="resched-join-url">Meeting URL (Google Meet, Teams, Zoom, etc.)</label>
          <input
            id="resched-join-url"
            type="url"
            placeholder="https://meet.google.com/xyz-abc"
            value={joinUrl}
            onChange={(e) => setJoinUrl(e.target.value)}
            className="w-full"
          />
        </div>
      ) : (
        <div className="field">
          <label htmlFor="resched-location">Venue / Location</label>
          <input
            id="resched-location"
            type="text"
            placeholder="e.g. Conference Room 3, 2nd Floor"
            value={location}
            onChange={(e) => setLocation(e.target.value)}
            className="w-full"
          />
        </div>
      )}

      {/* Attendees Picker */}
      <div className="field" ref={dropdownRef} style={{ position: "relative" }}>
        <label htmlFor="resched-attendee-btn">Attendees / Interviewers</label>
        <button
          id="resched-attendee-btn"
          type="button"
          onClick={() => setAttendeeOpen((v) => !v)}
          className="w-full flex items-center justify-between px-3 py-2 rounded-lg border border-border bg-surface text-xs font-medium text-text-muted hover:border-border-strong transition-all cursor-pointer text-left"
        >
          <span className="truncate">
            {selectedAttendees.length === 0
              ? "Select attendees..."
              : `${selectedAttendees.length} attendee${selectedAttendees.length > 1 ? "s" : ""} selected`}
          </span>
          <span className="text-[11px] text-indigo-600 font-semibold shrink-0 ml-2">
            {attendeeOpen ? "Close" : "Change"}
          </span>
        </button>

        {attendeeOpen && (
          <div
            className="absolute z-50 left-0 right-0 mt-1 rounded-xl bg-surface border border-border shadow-xl overflow-hidden"
            style={{ maxHeight: "240px", display: "flex", flexDirection: "column" }}
          >
            <div className="p-2 border-b border-border bg-surface-2/50">
              <input
                type="text"
                placeholder="Search staff by name or email..."
                value={attendeeSearch}
                onChange={(e) => setAttendeeSearch(e.target.value)}
                className="w-full px-2.5 py-1 text-xs rounded-md border border-border bg-surface"
                autoFocus
              />
            </div>
            <div className="overflow-y-auto flex-1 divide-y divide-border text-xs">
              {filteredOptions.length === 0 ? (
                <div className="p-3 text-center text-text-faint">No staff found</div>
              ) : (
                filteredOptions.map((u) => {
                  const isChecked = selectedAttendees.includes(u.email);
                  return (
                    <label
                      key={u.id || u.email}
                      className="flex items-center gap-2.5 px-3 py-2 hover:bg-surface-2 cursor-pointer"
                    >
                      <input
                        type="checkbox"
                        checked={isChecked}
                        onChange={() => toggleAttendee(u.email)}
                        className="rounded text-indigo-600"
                      />
                      <div className="min-w-0 flex-1">
                        <div className="font-semibold text-text truncate">
                          {u.name || u.username}
                        </div>
                        <div className="text-[11px] text-text-faint truncate">
                          {u.email} {u.department ? `· ${u.department}` : ""}
                        </div>
                      </div>
                    </label>
                  );
                })
              )}
            </div>
          </div>
        )}
      </div>

      {/* Reschedule Reason */}
      <div className="field">
        <label htmlFor="resched-reason">Reason for Rescheduling (Optional)</label>
        <input
          id="resched-reason"
          type="text"
          placeholder="e.g. Candidate requested different time, Panel conflict, etc."
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          className="w-full"
        />
      </div>

      {/* Instructions */}
      <div className="field">
        <label htmlFor="resched-instructions">Updated Instructions</label>
        <textarea
          id="resched-instructions"
          rows="2"
          placeholder="Updated notes or preparation instructions..."
          value={instructions}
          onChange={(e) => setInstructions(e.target.value)}
          className="w-full"
        />
      </div>
    </Modal>
  );
}
