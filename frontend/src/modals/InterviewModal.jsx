import React, { useEffect, useRef, useState } from "react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { applicationStatusLabel } from "../lib/constants.js";
import {
  INTERVIEW_MODES,
  INTERVIEW_ROUNDS,
  buildCreateInterviewRequest,
  createInterview,
  describeInterviewError,
  loadApplicationOptions,
} from "../lib/interviewApi.js";
import { Modal } from "../components/ui/Modal.jsx";
import { Field, SubmitButton } from "../components/ui/form.jsx";

// Interviews are scheduled for an APPLICATION (candidate x job). The user
// picks the candidate, then one of that candidate's applications; Interview
// Service resolves candidateId/jobId from the applicationId itself.
export default function InterviewModal({ onClose, initialCandidateId = "", initialApplicationId = "" }) {
  const toast = useToast();
  const [cands, setCands] = useState([]);
  const [candidateId, setCandidateId] = useState(initialCandidateId ? String(initialCandidateId) : "");
  const [apps, setApps] = useState({ loading: false, items: [], error: null });
  const [applicationId, setApplicationId] = useState(initialApplicationId ? String(initialApplicationId) : "");
  const [mode, setMode] = useState("ONLINE");
  const [location, setLocation] = useState("");
  const [joinUrl, setJoinUrl] = useState("");
  const [loading, setLoading] = useState(false);
  const [appStaff, setAppStaff] = useState(null);

  // Candidate searchable dropdown state
  const [candidateOpen, setCandidateOpen] = useState(false);
  const [candSearch, setCandSearch] = useState("");
  const [activeCandIdx, setActiveCandIdx] = useState(-1);
  const candDropdownRef = useRef(null);
  const candSearchInputRef = useRef(null);
  const candListRef = useRef(null);

  // Attendee multi-select state
  const [staffOptions, setStaffOptions] = useState([]);
  const [selectedAttendees, setSelectedAttendees] = useState([]);
  const [attendeeSearch, setAttendeeSearch] = useState("");
  const [attendeeOpen, setAttendeeOpen] = useState(false);
  const dropdownRef = useRef(null);

  useEffect(() => {
    api.get("/candidates/search?size=100")
      .then((r) => {
        const items = r.data?.items || [];
        setCands(items);
        const total = r.data?.total || r.data?.totalElements;
        if (total && total > 100) {
          api.get(`/candidates/search?size=${Math.min(total, 500)}`)
            .then((res2) => {
              const more = res2.data?.items || [];
              if (more.length) setCands(more);
            })
            .catch(() => {});
        }
      })
      .catch((err) => toast(describeInterviewError(err), "err"));

    // Load all platform users except candidate names.
    // Try /users/attendee-options first, falling back to recruiter + hiring-manager options.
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
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Close candidate dropdown on outside click
  useEffect(() => {
    if (!candidateOpen) return undefined;
    const handler = (e) => {
      if (candDropdownRef.current && !candDropdownRef.current.contains(e.target)) {
        setCandidateOpen(false);
      }
    };
    document.addEventListener("mousedown", handler);
    return () => document.removeEventListener("mousedown", handler);
  }, [candidateOpen]);

  // Focus search input when candidate dropdown opens
  useEffect(() => {
    if (candidateOpen) {
      setActiveCandIdx(-1);
      setTimeout(() => candSearchInputRef.current?.focus(), 30);
    }
  }, [candidateOpen]);

  // Debounced server search for candidates when search query length >= 2
  useEffect(() => {
    const q = candSearch.trim();
    if (!q || q.length < 2) return;
    const timer = setTimeout(() => {
      api.get(`/candidates/search?q=${encodeURIComponent(q)}&size=50`)
        .then((r) => {
          const newItems = r.data?.items || [];
          if (newItems.length > 0) {
            setCands((prev) => {
              const existingIds = new Set(prev.map((c) => String(c.id)));
              const toAdd = newItems.filter((c) => !existingIds.has(String(c.id)));
              return toAdd.length > 0 ? [...prev, ...toAdd] : prev;
            });
          }
        })
        .catch(() => {});
    }, 300);
    return () => clearTimeout(timer);
  }, [candSearch]);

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

  useEffect(() => {
    setApplicationId("");
    setAppStaff(null);
    setSelectedAttendees([]);
    if (!candidateId) {
      setApps({ loading: false, items: [], error: null });
      return undefined;
    }
    let live = true;
    setApps({ loading: true, items: [], error: null });
    loadApplicationOptions(candidateId)
      .then((items) => {
        if (!live) return;
        setApps({ loading: false, items, error: null });
        if (items.length === 1) setApplicationId(items[0].id);
      })
      .catch((err) => live && setApps({ loading: false, items: [], error: describeInterviewError(err) }));
    return () => { live = false; };
  }, [candidateId]);

  // When an application is selected, resolve the recruiter and hiring manager related to THAT application
  useEffect(() => {
    if (!applicationId || !apps.items.length) {
      setAppStaff(null);
      return;
    }
    const chosenApp = apps.items.find((a) => String(a.id) === String(applicationId));
    if (!chosenApp) {
      setAppStaff(null);
      return;
    }

    const cand = cands.find((c) => String(c.id) === String(candidateId));

    const applyStaff = (job) => {
      // 1. Recruiter for this application
      let recMatch = null;
      if (chosenApp.recruiterUserId != null) {
        recMatch = staffOptions.find((s) => (s.id ?? s.user_id) === chosenApp.recruiterUserId);
      }
      if (!recMatch && chosenApp.recruiter) {
        const recLower = String(chosenApp.recruiter).toLowerCase();
        recMatch = staffOptions.find(
          (s) =>
            (s.username && s.username.toLowerCase() === recLower) ||
            (s.name && s.name.toLowerCase() === recLower) ||
            (s.email && s.email.toLowerCase() === recLower)
        );
      }
      if (!recMatch && cand?.recruiter) {
        const recLower = String(cand.recruiter).toLowerCase();
        recMatch = staffOptions.find(
          (s) =>
            (s.username && s.username.toLowerCase() === recLower) ||
            (s.name && s.name.toLowerCase() === recLower) ||
            (s.email && s.email.toLowerCase() === recLower)
        );
      }

      // 2. Hiring Manager for this application's job
      let hmMatch = null;
      const hmId = chosenApp.hiringManagerUserId ?? job?.hiringManagerUserId;
      if (hmId != null) {
        hmMatch = staffOptions.find((s) => (s.id ?? s.user_id) === hmId);
      }
      if (!hmMatch && cand?.management) {
        const mgmtLower = String(cand.management).toLowerCase();
        hmMatch = staffOptions.find(
          (s) =>
            (s.username && s.username.toLowerCase() === mgmtLower) ||
            (s.name && s.name.toLowerCase() === mgmtLower) ||
            (s.email && s.email.toLowerCase() === mgmtLower)
        );
      }

      const recruiterName = recMatch?.name || recMatch?.username || chosenApp.recruiter || cand?.recruiter || null;
      const hmName = hmMatch?.name || hmMatch?.username || (job?.hiringManagerUserId ? `User #${job.hiringManagerUserId}` : null);
      const department = chosenApp.department || job?.department || cand?.department || null;
      const jobTitle = chosenApp.jobTitle || job?.title || null;

      setAppStaff({
        recruiterName,
        hmName,
        recruiterEmail: recMatch?.email || null,
        hmEmail: hmMatch?.email || null,
        recruiterUserId: recMatch?.id ?? recMatch?.user_id ?? chosenApp.recruiterUserId ?? null,
        hmUserId: hmMatch?.id ?? hmMatch?.user_id ?? hmId ?? null,
        department,
        jobTitle,
      });

      // Pre-select attendees for this application: the recruiter and hiring manager
      const autoEmails = [recMatch?.email, hmMatch?.email].filter(Boolean);
      setSelectedAttendees(autoEmails);
    };

    if (chosenApp.department != null && (chosenApp.hiringManagerUserId != null || !chosenApp.jobId)) {
      applyStaff(chosenApp.job || null);
    } else if (chosenApp.jobId) {
      api.get(`/jobs/${chosenApp.jobId}`)
        .then((r) => r?.data || r)
        .catch(() => null)
        .then((job) => applyStaff(job));
    } else {
      applyStaff(null);
    }
  }, [applicationId, apps.items, staffOptions, candidateId, cands]);

  const toggleAttendee = (email) =>
    setSelectedAttendees((prev) =>
      prev.includes(email) ? prev.filter((e) => e !== email) : [...prev, email]
    );

  const targetDepartment =
    appStaff?.department ||
    apps.items.find((a) => String(a.id) === String(applicationId))?.department ||
    null;

  const recruiterEmail = appStaff?.recruiterEmail?.toLowerCase() || null;
  const hmEmail = appStaff?.hmEmail?.toLowerCase() || null;

  const selectedCandidate = cands.find((c) => String(c.id) === String(candidateId));

  const filteredCands = cands.filter((c) => {
    const q = candSearch.trim().toLowerCase();
    if (!q) return true;
    const name = (c.name || "").toLowerCase();
    const pos = (c.position || c.title || "").toLowerCase();
    const email = (c.email || "").toLowerCase();
    const dept = (c.department || "").toLowerCase();
    const skills = Array.isArray(c.skills)
      ? c.skills.join(" ").toLowerCase()
      : (c.skills || c.keySkills || "").toLowerCase();
    return (
      name.includes(q) ||
      pos.includes(q) ||
      email.includes(q) ||
      dept.includes(q) ||
      skills.includes(q) ||
      String(c.id).includes(q)
    );
  });

  const filteredOptions = staffOptions.filter((u) => {
    const emailLower = (u.email || "").toLowerCase();
    const isAssignedStaff =
      (recruiterEmail && emailLower === recruiterEmail) ||
      (hmEmail && emailLower === hmEmail);

    // If candidate's application belongs to a department, attendees must be from
    // that department, while keeping the assigned recruiter & hiring manager selectable.
    if (targetDepartment && !isAssignedStaff) {
      const uDept = (u.department || "").trim().toLowerCase();
      const tDept = targetDepartment.trim().toLowerCase();
      if (!uDept || uDept !== tDept) {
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
    const f = Object.fromEntries(new FormData(e.target));
    const cand = cands.find((c) => String(c.id) === String(candidateId));
    let body;
    try {
      body = buildCreateInterviewRequest({
        ...f,
        applicationId,
        candidateEmail: cand?.email || null,
        candidateName: cand?.name || null,
        jobTitle: appStaff?.jobTitle || null,
        recruiterEmail: appStaff?.recruiterEmail || null,
        hiringManagerEmail: appStaff?.hmEmail || null,
        mode,
        location: mode === "OFFLINE" ? location : null,
        joinUrl: mode === "ONLINE" ? joinUrl : null,
        // Join selected attendee emails. buildCreateInterviewRequest splits on comma.
        attendees: selectedAttendees.join(","),
      });
    } catch (err) {
      toast(describeInterviewError(err), "err");
      return;
    }
    setLoading(true);
    try {
      await createInterview(body);
      toast("Interview scheduled");
      emit(EVT.INTERVIEWS);
      emit(EVT.CANDIDATES);
      onClose();
    } catch (err) {
      toast(describeInterviewError(err), "err");
      setLoading(false);
    }
  }

  return (
    <Modal
      title="Schedule Interview"
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>Schedule</SubmitButton>
        </>
      }
    >
      <Field name="subject" label="Subject / title" required />
      <div className="grid-2">
        <div className="field" ref={candDropdownRef} style={{ position: "relative" }}>
          <label
            htmlFor="iv-candidate"
            onClick={(e) => {
              e.preventDefault();
              setCandidateOpen((o) => !o);
            }}
            style={{ cursor: "pointer", display: "flex", justifyContent: "space-between", alignItems: "center" }}
          >
            <span>Candidate *</span>
            {selectedCandidate && (
              <span style={{ fontSize: "0.72rem", color: "var(--primary, #818cf8)", fontWeight: 500 }}>
                ID #{selectedCandidate.id}
              </span>
            )}
          </label>

          {/* Hidden native select for accessibility, form validation, and test runners */}
          <select
            id="iv-candidate"
            name="candidateId"
            value={candidateId}
            onChange={(e) => setCandidateId(e.target.value)}
            required
            tabIndex={-1}
            style={{
              position: "absolute",
              width: "1px",
              height: "1px",
              padding: 0,
              margin: -1,
              overflow: "hidden",
              clip: "rect(0, 0, 0, 0)",
              border: 0,
              opacity: 0,
              pointerEvents: "none",
            }}
          >
            <option value="">&mdash;</option>
            {cands.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}{c.position ? " \u2014 " + c.position : ""}
              </option>
            ))}
          </select>

          {/* Searchable Combobox Trigger */}
          <div
            id="iv-candidate-trigger"
            role="combobox"
            aria-expanded={candidateOpen}
            aria-haspopup="listbox"
            tabIndex={0}
            onClick={() => setCandidateOpen((o) => !o)}
            onKeyDown={(e) => {
              if (e.key === "Enter" || e.key === " " || e.key === "ArrowDown") {
                e.preventDefault();
                setCandidateOpen(true);
              } else if (e.key === "Escape") {
                setCandidateOpen(false);
              }
            }}
            style={{
              display: "flex",
              alignItems: "center",
              justifyContent: "space-between",
              minHeight: "44px",
              padding: "9px 12px",
              border: candidateOpen
                ? "1px solid var(--primary, #6366f1)"
                : "1px solid var(--border-strong, #333c50)",
              borderRadius: "8px",
              background: "var(--surface, #151a26)",
              color: "var(--text, #e8ebf3)",
              cursor: "pointer",
              userSelect: "none",
              boxShadow: candidateOpen
                ? "0 0 0 3px var(--primary-soft, rgba(99,102,241,0.2))"
                : "var(--shadow-xs, none)",
              transition: "all 0.15s ease",
            }}
          >
            <div style={{ display: "flex", alignItems: "center", gap: "8px", minWidth: 0, flex: 1 }}>
              <svg
                width="15"
                height="15"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                style={{ color: selectedCandidate ? "var(--primary, #818cf8)" : "var(--text-faint, #6b7490)", flexShrink: 0 }}
              >
                <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
                <circle cx="12" cy="7" r="4" />
              </svg>

              {selectedCandidate ? (
                <div style={{ display: "flex", alignItems: "center", gap: "6px", minWidth: 0, overflow: "hidden" }}>
                  <span style={{ fontWeight: 600, color: "var(--text, #e8ebf3)", whiteSpace: "nowrap" }}>
                    {selectedCandidate.name}
                  </span>
                  {selectedCandidate.position && (
                    <span
                      style={{
                        fontSize: "0.78rem",
                        color: "var(--text-muted, #9aa4bd)",
                        whiteSpace: "nowrap",
                        overflow: "hidden",
                        textOverflow: "ellipsis",
                      }}
                    >
                      &mdash; {selectedCandidate.position}
                    </span>
                  )}
                </div>
              ) : (
                <span style={{ color: "var(--text-faint, #6b7490)", fontSize: "0.875rem" }}>
                  Select or search candidate&hellip;
                </span>
              )}
            </div>

            <div style={{ display: "flex", alignItems: "center", gap: "6px", flexShrink: 0 }}>
              {selectedCandidate && (
                <button
                  type="button"
                  title="Clear selected candidate"
                  onClick={(e) => {
                    e.stopPropagation();
                    setCandidateId("");
                    setCandSearch("");
                  }}
                  style={{
                    background: "none",
                    border: "none",
                    cursor: "pointer",
                    color: "var(--text-muted, #9aa4bd)",
                    padding: "2px 4px",
                    borderRadius: "4px",
                    display: "flex",
                    alignItems: "center",
                    justifyContent: "center",
                    fontSize: "0.85rem",
                  }}
                  onMouseEnter={(e) => (e.currentTarget.style.color = "var(--danger, #f87171)")}
                  onMouseLeave={(e) => (e.currentTarget.style.color = "var(--text-muted, #9aa4bd)")}
                >
                  &#x2715;
                </button>
              )}
              <span style={{ color: "var(--text-faint, #6b7490)", fontSize: "0.7rem", lineHeight: 1 }}>
                {candidateOpen ? "\u25b2" : "\u25bc"}
              </span>
            </div>
          </div>

          {/* Searchable Dropdown Popup */}
          {candidateOpen && (
            <div
              style={{
                position: "absolute",
                zIndex: 1000,
                top: "calc(100% + 4px)",
                left: 0,
                right: 0,
                background: "var(--surface, #151a26)",
                border: "1px solid var(--border-strong, #333c50)",
                borderRadius: "8px",
                boxShadow: "0 10px 25px -5px rgba(0,0,0,0.4), 0 8px 10px -6px rgba(0,0,0,0.3)",
                maxHeight: "320px",
                display: "flex",
                flexDirection: "column",
                overflow: "hidden",
              }}
            >
              {/* Search Input Box */}
              <div
                style={{
                  padding: "8px 10px",
                  borderBottom: "1px solid var(--border, #262d3d)",
                  background: "var(--surface-2, #1b2130)",
                  display: "flex",
                  alignItems: "center",
                  gap: "8px",
                }}
              >
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  style={{ color: "var(--text-faint, #6b7490)", flexShrink: 0 }}
                >
                  <circle cx="11" cy="11" r="8" />
                  <line x1="21" y1="21" x2="16.65" y2="16.65" />
                </svg>
                <input
                  ref={candSearchInputRef}
                  type="text"
                  placeholder="Type candidate name, role, email, skill&hellip;"
                  value={candSearch}
                  onChange={(e) => {
                    setCandSearch(e.target.value);
                    setActiveCandIdx(0);
                  }}
                  onClick={(e) => e.stopPropagation()}
                  onKeyDown={(e) => {
                    if (e.key === "Escape") {
                      setCandidateOpen(false);
                    } else if (e.key === "ArrowDown") {
                      e.preventDefault();
                      setActiveCandIdx((i) => Math.min(i + 1, filteredCands.length - 1));
                    } else if (e.key === "ArrowUp") {
                      e.preventDefault();
                      setActiveCandIdx((i) => Math.max(i - 1, 0));
                    } else if (e.key === "Enter") {
                      e.preventDefault();
                      const target = activeCandIdx >= 0 && filteredCands[activeCandIdx]
                        ? filteredCands[activeCandIdx]
                        : filteredCands[0];
                      if (target) {
                        setCandidateId(String(target.id));
                        setCandidateOpen(false);
                        setCandSearch("");
                      }
                    }
                  }}
                  style={{
                    flex: 1,
                    border: "none",
                    outline: "none",
                    background: "transparent",
                    color: "var(--text, #e8ebf3)",
                    fontSize: "0.85rem",
                    padding: "3px 0",
                  }}
                />
                {candSearch && (
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      setCandSearch("");
                      candSearchInputRef.current?.focus();
                    }}
                    style={{
                      background: "none",
                      border: "none",
                      cursor: "pointer",
                      color: "var(--text-faint, #6b7490)",
                      fontSize: "0.8rem",
                      padding: "0 2px",
                    }}
                  >
                    &#x2715;
                  </button>
                )}
              </div>

              {/* Candidates Scroll List */}
              <div ref={candListRef} style={{ overflowY: "auto", flex: 1, maxHeight: "230px" }}>
                {filteredCands.length === 0 ? (
                  <div
                    style={{
                      padding: "16px 14px",
                      textAlign: "center",
                      color: "var(--text-muted, #9aa4bd)",
                      fontSize: "0.85rem",
                    }}
                  >
                    {cands.length === 0
                      ? "Loading candidates\u2026"
                      : `No candidates match "${candSearch}"`}
                  </div>
                ) : (
                  filteredCands.map((c, idx) => {
                    const isSelected = String(c.id) === String(candidateId);
                    const isActive = idx === activeCandIdx;
                    return (
                      <div
                        key={c.id}
                        onClick={(e) => {
                          e.stopPropagation();
                          setCandidateId(String(c.id));
                          setCandidateOpen(false);
                          setCandSearch("");
                        }}
                        style={{
                          display: "flex",
                          alignItems: "center",
                          justifyContent: "space-between",
                          padding: "8px 12px",
                          cursor: "pointer",
                          background: isSelected
                            ? "var(--primary-soft, rgba(99,102,241,0.18))"
                            : isActive
                            ? "var(--surface-2, #1b2130)"
                            : "transparent",
                          borderLeft: isSelected
                            ? "3px solid var(--primary, #818cf8)"
                            : "3px solid transparent",
                          transition: "background 0.1s ease",
                        }}
                        onMouseEnter={() => {
                          setActiveCandIdx(idx);
                        }}
                        onMouseLeave={(e) => {
                          if (!isSelected && !isActive) {
                            e.currentTarget.style.background = "transparent";
                          }
                        }}
                      >
                        <div style={{ minWidth: 0, flex: 1, paddingRight: "8px" }}>
                          <div style={{ display: "flex", alignItems: "center", gap: "6px", flexWrap: "wrap" }}>
                            <span
                              style={{
                                fontSize: "0.875rem",
                                fontWeight: 600,
                                color: isSelected ? "var(--primary, #818cf8)" : "var(--text, #e8ebf3)",
                              }}
                            >
                              {c.name}
                            </span>
                            {c.position && (
                              <span
                                style={{
                                  fontSize: "0.72rem",
                                  padding: "1px 6px",
                                  borderRadius: "4px",
                                  background: "var(--surface-2, #1b2130)",
                                  border: "1px solid var(--border, #262d3d)",
                                  color: "var(--text-muted, #9aa4bd)",
                                  fontWeight: 500,
                                }}
                              >
                                {c.position}
                              </span>
                            )}
                          </div>
                          {(c.email || c.department || c.skills || c.keySkills) && (
                            <div
                              style={{
                                fontSize: "0.75rem",
                                color: "var(--text-faint, #6b7490)",
                                marginTop: "2px",
                                whiteSpace: "nowrap",
                                overflow: "hidden",
                                textOverflow: "ellipsis",
                              }}
                            >
                              {c.email || ""}
                              {c.department ? (c.email ? " \u00b7 " : "") + c.department : ""}
                              {c.skills || c.keySkills
                                ? " \u00b7 " + (Array.isArray(c.skills || c.keySkills) ? (c.skills || c.keySkills).join(", ") : (c.skills || c.keySkills))
                                : ""}
                            </div>
                          )}
                        </div>

                        {isSelected && (
                          <span
                            style={{
                              color: "var(--primary, #818cf8)",
                              fontWeight: 700,
                              fontSize: "0.9rem",
                              flexShrink: 0,
                            }}
                          >
                            &#x2713;
                          </span>
                        )}
                      </div>
                    );
                  })
                )}
              </div>

              {/* Footer status */}
              <div
                style={{
                  padding: "6px 12px",
                  borderTop: "1px solid var(--border, #262d3d)",
                  background: "var(--surface-2, #1b2130)",
                  fontSize: "0.72rem",
                  color: "var(--text-muted, #9aa4bd)",
                  display: "flex",
                  justifyContent: "space-between",
                  alignItems: "center",
                }}
              >
                <span>
                  Showing {filteredCands.length} of {cands.length} candidates
                </span>
                <span style={{ fontSize: "0.68rem", color: "var(--text-faint, #6b7490)" }}>
                  Press Enter to select &bull; Esc to close
                </span>
              </div>
            </div>
          )}
        </div>
        <div className="field">
          <label htmlFor="iv-application">Application *</label>
          <select
            id="iv-application"
            value={applicationId}
            onChange={(e) => setApplicationId(e.target.value)}
            disabled={!candidateId || apps.loading || apps.items.length === 0}
            required
          >
            <option value="">
              {!candidateId ? "Select a candidate first"
                : apps.loading ? "Loading applications\u2026"
                : apps.items.length === 0 ? "No applications for this candidate"
                : "\u2014"}
            </option>
            {apps.items.map((a) => (
              <option key={a.id} value={a.id}>{a.jobTitle} — {applicationStatusLabel(a.status)}</option>
            ))}
          </select>
          {apps.error && <small style={{ color: "#ef4444", fontSize: "0.75rem" }}>{apps.error}</small>}
        </div>
      </div>
      {applicationId && appStaff && (
        <div
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            background: "var(--surface-2, #1b2130)",
            border: "1px solid var(--border, #262d3d)",
            borderRadius: "8px",
            padding: "8px 14px",
            marginTop: "-0.25rem",
            marginBottom: "0.85rem",
            fontSize: "0.85rem",
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: "6px" }}>
            <span style={{ color: "var(--text-muted, #9aa4bd)", fontWeight: 500 }}>Recruiter:</span>
            <span style={{ fontWeight: 600, color: "var(--text, #e8ebf3)" }}>
              {appStaff.recruiterName || "Not assigned"}
            </span>
          </div>
          <div style={{ width: "1px", height: "16px", background: "var(--border, #262d3d)" }} />
          <div style={{ display: "flex", alignItems: "center", gap: "6px" }}>
            <span style={{ color: "var(--text-muted, #9aa4bd)", fontWeight: 500 }}>Hiring Manager:</span>
            <span style={{ fontWeight: 600, color: "var(--text, #e8ebf3)" }}>
              {appStaff.hmName || "Not assigned"}
            </span>
          </div>
        </div>
      )}

      <div className="grid-2">
        <div className="field">
          <label htmlFor="iv-round">Interview Round</label>
          <select id="iv-round" name="round" defaultValue="L1 Interview">
            {INTERVIEW_ROUNDS.map((r) => <option key={r} value={r}>{r}</option>)}
          </select>
        </div>
        <div className="field">
          <label htmlFor="iv-mode">Mode</label>
          <select id="iv-mode" value={mode} onChange={(e) => setMode(e.target.value)}>
            {INTERVIEW_MODES.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </div>
      </div>
      <div className="grid-2">
        <Field name="startDate" label="Date" required type="date" />
        {mode === "ONLINE" ? (
          <div className="field">
            <label htmlFor="iv-join-url">Meeting URL</label>
            <input
              id="iv-join-url"
              name="joinUrl"
              type="url"
              value={joinUrl}
              onChange={(e) => setJoinUrl(e.target.value)}
              placeholder="https://meet.example.com/\u2026"
            />
          </div>
        ) : (
          <div className="field">
            <label htmlFor="iv-location">Location</label>
            <input
              id="iv-location"
              name="location"
              value={location}
              onChange={(e) => setLocation(e.target.value)}
              placeholder="Conference Room A / Office Address"
            />
          </div>
        )}
      </div>
      <div className="grid-2">
        <Field name="startTime" label="Start time" required type="time" />
        <Field name="endTime" label="End time" required type="time" />
      </div>
      <Field name="endDate" label="End date (only if it ends after midnight)" type="date" />

      {/* Attendee multi-select dropdown */}
      <div className="field" ref={dropdownRef} style={{ position: "relative" }}>
        <label>Attendees</label>

        {/* Trigger / chip area */}
        <div
          id="iv-attendees-trigger"
          role="button"
          tabIndex={0}
          aria-haspopup="listbox"
          aria-expanded={attendeeOpen}
          onClick={() => setAttendeeOpen((o) => !o)}
          onKeyDown={(e) => e.key === "Enter" && setAttendeeOpen((o) => !o)}
          style={{
            display: "flex", flexWrap: "wrap", gap: "5px",
            minHeight: "44px", padding: "8px 12px",
            border: attendeeOpen ? "1px solid var(--primary, #6366f1)" : "1px solid var(--border-strong, #333c50)",
            borderRadius: "8px",
            cursor: "pointer", background: "var(--surface, #151a26)",
            alignItems: "center", userSelect: "none",
            boxShadow: attendeeOpen ? "0 0 0 3px var(--primary-soft, rgba(99,102,241,0.2))" : "var(--shadow-xs, none)",
            transition: "all 0.15s ease",
          }}
        >
          {selectedAttendees.length === 0 && (
            <span style={{ color: "var(--text-faint, #6b7490)", fontSize: "0.875rem" }}>
              {staffOptions.length === 0 ? "Loading staff\u2026" : "Select attendees\u2026"}
            </span>
          )}
          {selectedAttendees.map((email) => {
            const u = staffOptions.find((o) => o.email === email);
            return (
              <span
                key={email}
                title={email}
                style={{
                  display: "inline-flex", alignItems: "center", gap: "4px",
                  background: "var(--primary, #6366f1)", color: "#fff",
                  borderRadius: "4px", padding: "2px 8px",
                  fontSize: "0.78rem", fontWeight: 500,
                }}
              >
                {u?.name || email}
                <button
                  type="button"
                  onClick={(ev) => { ev.stopPropagation(); setSelectedAttendees((p) => p.filter((e) => e !== email)); }}
                  aria-label={"Remove " + (u?.name || email)}
                  style={{
                    background: "none", border: "none",
                    color: "rgba(255,255,255,0.8)", cursor: "pointer",
                    padding: "0 1px", fontSize: "1rem", lineHeight: 1,
                  }}
                >&#x2715;</button>
              </span>
            );
          })}
          <span style={{ marginLeft: "auto", color: "var(--text-faint, #6b7490)", fontSize: "0.7rem", flexShrink: 0 }}>
            {attendeeOpen ? "\u25b2" : "\u25bc"}
          </span>
        </div>

        {/* Dropdown panel */}
        {attendeeOpen && (
          <div
            role="listbox"
            aria-multiselectable="true"
            style={{
              position: "absolute", zIndex: 999,
              top: "calc(100% + 4px)", left: 0, right: 0,
              background: "var(--surface, #151a26)",
              border: "1px solid var(--border-strong, #333c50)",
              borderRadius: "8px",
              boxShadow: "0 10px 25px -5px rgba(0,0,0,0.4), 0 8px 10px -6px rgba(0,0,0,0.3)",
              maxHeight: "260px", display: "flex",
              flexDirection: "column", overflow: "hidden",
            }}
          >
            {/* Search */}
            <div style={{ padding: "8px 10px", borderBottom: "1px solid var(--border, #262d3d)", background: "var(--surface-2, #1b2130)" }}>
              <input
                autoFocus
                type="text"
                placeholder="Search name, email or department…"
                value={attendeeSearch}
                onChange={(e) => setAttendeeSearch(e.target.value)}
                onClick={(e) => e.stopPropagation()}
                style={{
                  width: "100%",
                  border: "none",
                  borderRadius: "5px", padding: "5px 9px",
                  fontSize: "0.85rem", outline: "none",
                  boxSizing: "border-box",
                  background: "var(--surface, #151a26)",
                  color: "var(--text, #e8ebf3)",
                }}
              />
            </div>

            {/* Department filter banner if active */}
            {targetDepartment && (
              <div
                style={{
                  padding: "5px 12px",
                  fontSize: "0.72rem",
                  background: "var(--surface-2, #1b2130)",
                  color: "var(--success, #4ade80)",
                  borderBottom: "1px solid var(--border, #262d3d)",
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "space-between",
                }}
              >
                <span>Department: <strong>{targetDepartment}</strong></span>
                <span style={{ fontSize: "0.68rem", opacity: 0.85 }}>+ Recruiter &amp; Hiring Manager</span>
              </div>
            )}

            {/* Options list */}
            <div style={{ overflowY: "auto", flex: 1 }}>
              {filteredOptions.length === 0 && (
                <div style={{ padding: "12px 14px", color: "var(--text-muted, #9aa4bd)", fontSize: "0.85rem" }}>
                  {staffOptions.length === 0 ? "Loading staff…" : "No matches"}
                </div>
              )}
              {filteredOptions.map((u) => {
                const checked = selectedAttendees.includes(u.email);
                const emailLower = (u.email || "").toLowerCase();
                const isRecruiter = recruiterEmail && emailLower === recruiterEmail;
                const isHm = hmEmail && emailLower === hmEmail;
                return (
                  <div
                    key={u.email}
                    role="option"
                    aria-selected={checked}
                    onClick={(e) => { e.stopPropagation(); toggleAttendee(u.email); }}
                    style={{
                      display: "flex", alignItems: "center", gap: "10px",
                      padding: "8px 14px", cursor: "pointer",
                      background: checked ? "var(--primary-soft, rgba(99,102,241,0.18))" : "transparent",
                      transition: "background 0.1s",
                    }}
                    onMouseEnter={(e) => { if (!checked) e.currentTarget.style.background = "var(--surface-2, #1b2130)"; }}
                    onMouseLeave={(e) => { e.currentTarget.style.background = checked ? "var(--primary-soft, rgba(99,102,241,0.18))" : "transparent"; }}
                  >
                    {/* Custom checkbox */}
                    <span
                      aria-hidden="true"
                      style={{
                        width: "16px", height: "16px",
                        border: checked ? "2px solid var(--primary, #6366f1)" : "2px solid var(--border-strong, #333c50)",
                        borderRadius: "4px",
                        background: checked ? "var(--primary, #6366f1)" : "transparent",
                        display: "inline-flex", alignItems: "center",
                        justifyContent: "center", flexShrink: 0,
                        transition: "all 0.1s",
                      }}
                    >
                      {checked && (
                        <svg width="10" height="8" viewBox="0 0 10 8" fill="none">
                          <path d="M1 4l3 3 5-6" stroke="white" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" />
                        </svg>
                      )}
                    </span>
                    <span style={{ flex: 1, minWidth: 0 }}>
                      <span style={{ fontSize: "0.875rem", fontWeight: 500, color: "var(--text, #e8ebf3)", display: "flex", alignItems: "center", gap: "6px" }}>
                        <span>{u.name || u.username}</span>
                        {isRecruiter && (
                          <span style={{ fontSize: "0.68rem", padding: "1px 6px", borderRadius: "4px", background: "rgba(99,102,241,0.2)", color: "var(--primary, #818cf8)", fontWeight: 600 }}>
                            Recruiter
                          </span>
                        )}
                        {isHm && (
                          <span style={{ fontSize: "0.68rem", padding: "1px 6px", borderRadius: "4px", background: "rgba(245,158,11,0.2)", color: "var(--warning, #fbbf24)", fontWeight: 600 }}>
                            Hiring Manager
                          </span>
                        )}
                      </span>
                      <span style={{ fontSize: "0.75rem", color: "var(--text-muted, #9aa4bd)", display: "block", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                        {u.email}{u.department ? " \u00b7 " + u.department : ""}
                      </span>
                    </span>
                  </div>
                );
              })}
            </div>

            {/* Footer */}
            <div style={{
              padding: "6px 14px",
              borderTop: "1px solid var(--border, #262d3d)",
              background: "var(--surface-2, #1b2130)",
              fontSize: "0.75rem", color: "var(--text-muted, #9aa4bd)",
              display: "flex", justifyContent: "space-between", alignItems: "center",
            }}>
              <span>
                {selectedAttendees.length ? selectedAttendees.length + " selected" : "None selected"}
              </span>
              <div style={{ display: "flex", gap: "10px" }}>
                {selectedAttendees.length > 0 && (
                  <button
                    type="button"
                    onClick={(e) => { e.stopPropagation(); setSelectedAttendees([]); }}
                    style={{ background: "none", border: "none", cursor: "pointer", color: "var(--danger, #f87171)", fontWeight: 600, fontSize: "0.75rem" }}
                  >
                    Clear all
                  </button>
                )}
                <button
                  type="button"
                  onClick={(e) => { e.stopPropagation(); setAttendeeOpen(false); }}
                  style={{ background: "none", border: "none", cursor: "pointer", color: "var(--primary, #818cf8)", fontWeight: 600, fontSize: "0.75rem" }}
                >
                  Done
                </button>
              </div>
            </div>
          </div>
        )}
      </div>

      <div className="field">
        <label htmlFor="iv-instructions">Instructions</label>
        <textarea
          id="iv-instructions"
          name="instructions"
          rows="3"
          placeholder="Candidate instructions, preparation link, etc."
        />
      </div>
    </Modal>
  );
}
